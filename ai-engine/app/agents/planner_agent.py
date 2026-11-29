"""Agent #3 — Interview & Planner Agent (`itn_`): bounded `read_source_brief` + `save_proposal` loop.

Keeps latency low (1..2 turns in normal execution, strictly capped by `max_turns`).
  - Turn 1 (optional, when `source_brief` is attached): `read_source_brief`
  - Final turn: `save_proposal`
  - Fallback for `MockProvider` (or providers without `next_planner_turn`): invokes `provider.generate_proposal(...)`.
"""

from __future__ import annotations

import logging
from collections import deque
from dataclasses import dataclass, field
from typing import Any

from app.agents.providers import LLMProvider
from app.schemas.internal import LlmUsageOut

logger = logging.getLogger(__name__)

_VALID_BLOOM_LEVELS = {"remember", "understand", "apply", "analyze"}


class PlannerMaxTurnsError(RuntimeError):
    """Raised if Planner Agent hits `max_turns` without committing `save_proposal`."""

    error_code = "max_turns"


@dataclass
class PlannerResult:
    proposal: dict[str, Any]
    tools_called: list[str] = field(default_factory=list)
    turns_used: int = 0
    usage: LlmUsageOut = field(default_factory=LlmUsageOut)


def _normalize_bloom(raw_bloom: Any, fallback: str = "understand") -> str:
    b = str(raw_bloom or "").strip().lower()
    if b in _VALID_BLOOM_LEVELS:
        return b
    if b in {"evaluate", "create"}:
        return "analyze"
    return fallback


def validate_prerequisite_dag(
    concept_keys: list[str],
    raw_prerequisites: list[dict[str, Any]] | None,
) -> list[dict[str, Any]]:
    """Strip unknown or cycle-closing edges and verify the prerequisite graph is a DAG via Kahn's sort."""
    valid_set = set(concept_keys)
    adj: dict[str, set[str]] = {k: set() for k in concept_keys}
    clean_edges: list[dict[str, Any]] = []
    seen_pairs: set[tuple[str, str]] = set()

    def _reachable(start: str, target: str) -> bool:
        visited: set[str] = set()
        queue = deque([start])
        while queue:
            cur = queue.popleft()
            if cur == target:
                return True
            if cur in visited:
                continue
            visited.add(cur)
            for nxt in adj.get(cur, ()):
                if nxt not in visited:
                    queue.append(nxt)
        return False

    for edge in raw_prerequisites or []:
        if not isinstance(edge, dict):
            continue
        src = str(edge.get("fromSkillKey") or edge.get("from") or "").strip()[:120]
        dst = str(edge.get("toSkillKey") or edge.get("to") or "").strip()[:120]
        if not src or not dst or src == dst or src not in valid_set or dst not in valid_set:
            continue
        if (src, dst) in seen_pairs:
            continue
        # Adding src -> dst closes a cycle iff src is already reachable from dst
        if _reachable(dst, src):
            logger.warning("Stripped cyclic prerequisite edge %s -> %s", src, dst)
            continue
        adj[src].add(dst)
        seen_pairs.add((src, dst))
        min_mastery = edge.get("minMastery")
        try:
            threshold = max(0.3, min(0.95, float(min_mastery))) if min_mastery is not None else 0.65
        except (TypeError, ValueError):
            threshold = 0.65
        clean_edges.append({"fromSkillKey": src, "toSkillKey": dst, "minMastery": threshold})

    # Kahn topological sort invariant verification
    indeg = {k: 0 for k in concept_keys}
    for e in clean_edges:
        indeg[e["toSkillKey"]] += 1
    q = deque([k for k, deg in indeg.items() if deg == 0])
    visited_count = 0
    while q:
        cur = q.popleft()
        visited_count += 1
        for nxt in adj[cur]:
            indeg[nxt] -= 1
            if indeg[nxt] == 0:
                q.append(nxt)
    if visited_count != len(concept_keys):
        return []
    return clean_edges


def _normalize_proposal(raw: dict[str, Any], *, topic: str, language: str) -> dict[str, Any]:
    """Ensure saved proposal satisfies core-api's expected keys (`title`/`name`, `summary`/`objective`, `units`, `concepts`, `prerequisites`)."""
    title = str(raw.get("title") or raw.get("name") or topic).strip()[:240]
    summary = str(raw.get("summary") or raw.get("objective") or f"Structured study plan for {topic}.").strip()[:600]
    raw_units = raw.get("units") if isinstance(raw.get("units"), list) else []
    units: list[dict[str, Any]] = []
    lesson_idx_global = 0
    for u_idx, unit in enumerate(raw_units[:8], start=1):
        if not isinstance(unit, dict):
            continue
        u_title = str(unit.get("title") or f"Unit {u_idx}").strip()[:180]
        raw_lessons = (
            unit.get("lessons")
            if isinstance(unit.get("lessons"), list)
            else (unit.get("lessonTitles") if isinstance(unit.get("lessonTitles"), list) else [])
        )
        lessons: list[dict[str, Any]] = []
        for l_idx, lsn in enumerate(raw_lessons[:8], start=1):
            lesson_idx_global += 1
            if isinstance(lsn, dict):
                l_title = str(lsn.get("title") or f"Lesson {l_idx}").strip()[:180]
                ckeys = [
                    str(c).strip()[:120]
                    for c in (lsn.get("conceptKeys") or [])
                    if isinstance(c, str) and c.strip()
                ][:4]
                lesson_obj: dict[str, Any] = {
                    "title": l_title,
                    "focus": str(lsn.get("focus") or l_title)[:240],
                }
                if ckeys:
                    lesson_obj["conceptKeys"] = ckeys
                lessons.append(lesson_obj)
            elif isinstance(lsn, str) and lsn.strip():
                lessons.append({"title": lsn.strip()[:180], "focus": lsn.strip()[:240]})
        if lessons:
            units.append(
                {
                    "title": u_title,
                    "objective": str(unit.get("objective") or unit.get("blurb") or u_title)[:300],
                    "lessons": lessons,
                }
            )
    if not units:
        units = [
            {
                "title": f"{topic} Foundations" if language == "en" else f"Nền tảng {topic}",
                "objective": summary,
                "lessons": [
                    {
                        "title": f"Core Concepts of {topic}" if language == "en" else f"Khái niệm cốt lõi của {topic}",
                        "focus": topic,
                    }
                ],
            }
        ]

    # Normalize fine-grained Q-Matrix concepts (2-3 concepts per lesson) & attach missing conceptKeys
    concepts_by_key: dict[str, dict[str, Any]] = {}
    ordered_keys: list[str] = []
    for c in raw.get("concepts") if isinstance(raw.get("concepts"), list) else []:
        if not isinstance(c, dict):
            continue
        skey = str(c.get("skillKey") or c.get("key") or "").strip()[:120]
        ctitle = str(c.get("title") or skey).strip()[:200]
        if not skey or not ctitle or skey in concepts_by_key:
            continue
        concepts_by_key[skey] = {
            "skillKey": skey,
            "title": ctitle,
            "description": str(c.get("description") or ctitle)[:400],
            "bloomLevel": _normalize_bloom(c.get("bloomLevel")),
        }
        ordered_keys.append(skey)

    l_counter = 0
    for u in units:
        for lsn in u["lessons"]:
            l_counter += 1
            existing_keys = [k for k in (lsn.get("conceptKeys") or []) if k in concepts_by_key]
            if len(existing_keys) < 2:
                # Synthesize deterministic 2 concepts (understand + apply) when LLM omitted fine-grained concepts
                l_title = lsn["title"]
                k1 = f"c{l_counter}_core"
                k2 = f"c{l_counter}_apply"
                if k1 not in concepts_by_key:
                    concepts_by_key[k1] = {
                        "skillKey": k1,
                        "title": f"{l_title} — Core Concept" if language == "en" else f"{l_title} — Khái niệm trọng tâm",
                        "description": lsn.get("focus") or l_title,
                        "bloomLevel": "understand",
                    }
                    ordered_keys.append(k1)
                if k2 not in concepts_by_key:
                    concepts_by_key[k2] = {
                        "skillKey": k2,
                        "title": f"{l_title} — Practical Application" if language == "en" else f"{l_title} — Vận dụng thực tế",
                        "description": lsn.get("focus") or l_title,
                        "bloomLevel": "apply",
                    }
                    ordered_keys.append(k2)
                for synth_k in (k1, k2):
                    if synth_k not in existing_keys:
                        existing_keys.append(synth_k)
            lsn["conceptKeys"] = existing_keys[:3]

    concepts_out = [concepts_by_key[k] for k in ordered_keys]
    raw_prereqs = raw.get("prerequisites") if isinstance(raw.get("prerequisites"), list) else []
    if not raw_prereqs and len(ordered_keys) >= 2:
        # Sequential soft edges between consecutive lessons' primary concepts when not explicitly specified
        lesson_primaries = [
            lsn["conceptKeys"][0]
            for u in units
            for lsn in u["lessons"]
            if lsn.get("conceptKeys")
        ]
        raw_prereqs = [
            {"fromSkillKey": lesson_primaries[i], "toSkillKey": lesson_primaries[i + 1], "minMastery": 0.65}
            for i in range(len(lesson_primaries) - 1)
            if lesson_primaries[i] != lesson_primaries[i + 1]
        ]
    prerequisites_out = validate_prerequisite_dag(ordered_keys, raw_prereqs)

    raw_outcomes = raw.get("outcomes") if isinstance(raw.get("outcomes"), list) else []
    outcomes = [str(o).strip()[:240] for o in raw_outcomes[:6] if str(o).strip()]
    out = dict(raw)
    out["title"] = title
    out["name"] = title
    out["summary"] = summary
    out["objective"] = summary
    if outcomes:
        out["outcomes"] = outcomes
    out["estimatedHours"] = float(raw.get("estimatedHours") or max(1.0, round(len(units) * 1.5, 1)))
    out["units"] = units
    out["concepts"] = concepts_out
    out["prerequisites"] = prerequisites_out
    return out


async def generate_proposal_with_tools(
    *,
    topic: str,
    language: str,
    learner_profile: dict[str, Any],
    provider: LLMProvider,
    source_brief: dict[str, Any] | None = None,
    max_turns: int = 4,
) -> PlannerResult:
    """Runs bounded Interview & Planner tool loop (`read_source_brief` -> `save_proposal`)."""
    safe_max_turns = max(1, min(max_turns, 6))
    has_brief = isinstance(source_brief, dict) and bool(source_brief)

    tools_called: list[str] = []
    tool_history: list[dict[str, Any]] = []
    saved_proposal: dict[str, Any] | None = None
    turns_used = 0
    total_prompt = 0
    total_completion = 0
    last_usage = LlmUsageOut(provider=provider.name, model=provider.model)

    turn_planner = getattr(provider, "next_planner_turn", None)
    if not callable(turn_planner):
        # Deterministic path for MockProvider: track `read_source_brief` if brief exists, then `save_proposal`
        if has_brief:
            tools_called.append("read_source_brief")
            turns_used += 1
        proposal, usage = await provider.generate_proposal(topic, language, learner_profile)
        tools_called.append("save_proposal")
        turns_used += 1
        return PlannerResult(
            proposal=_normalize_proposal(proposal, topic=topic, language=language),
            tools_called=tools_called,
            turns_used=turns_used,
            usage=usage,
        )

    for turn in range(1, safe_max_turns + 1):
        turns_used = turn
        action = await turn_planner(
            turn=turn,
            topic=topic,
            language=language,
            learner_profile=learner_profile,
            has_source_brief=has_brief,
            tool_history=tool_history,
        )
        call_id = str(action.get("id") or f"call_plan_{turn}")
        tool_name = str(action.get("tool") or "")
        tool_args = action.get("arguments") if isinstance(action.get("arguments"), dict) else {}
        u = action.get("usage")
        if isinstance(u, LlmUsageOut):
            total_prompt += u.promptTokens
            total_completion += u.completionTokens
            last_usage = u

        if tool_name == "read_source_brief":
            tools_called.append("read_source_brief")
            tool_history.append(
                {
                    "id": call_id,
                    "tool": "read_source_brief",
                    "arguments": tool_args,
                    "result": {"sourceBrief": source_brief or {}},
                }
            )
        elif tool_name == "save_proposal":
            tools_called.append("save_proposal")
            candidate = tool_args.get("proposal") if isinstance(tool_args.get("proposal"), dict) else None
            if candidate is None and isinstance(tool_args.get("units"), list):
                candidate = tool_args
            if isinstance(candidate, dict):
                saved_proposal = _normalize_proposal(candidate, topic=topic, language=language)
                tool_history.append(
                    {
                        "id": call_id,
                        "tool": "save_proposal",
                        "arguments": {"title": saved_proposal["title"]},
                        "result": {"saved": True},
                    }
                )
                break
        else:
            logger.warning("planner_unknown_tool turn=%d tool=%s", turn, tool_name)
            tool_history.append(
                {
                    "id": call_id,
                    "tool": tool_name,
                    "arguments": tool_args,
                    "result": {"error": f"Unknown tool: {tool_name}"},
                }
            )

    if saved_proposal is None:
        raise PlannerMaxTurnsError(
            f"Planner Agent reached max_turns={safe_max_turns} without committing save_proposal."
        )

    return PlannerResult(
        proposal=saved_proposal,
        tools_called=tools_called,
        turns_used=turns_used,
        usage=LlmUsageOut(
            provider=last_usage.provider,
            model=last_usage.model,
            promptTokens=total_prompt,
            completionTokens=total_completion,
            totalTokens=total_prompt + total_completion,
            latencyMs=last_usage.latencyMs,
        ),
    )
