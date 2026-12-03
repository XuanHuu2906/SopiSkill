"""Phase 12D: Sopi Tutor Capability Dispatch (5 capabilities, bounded <=2 tools/turn).

Separates pedagogical Capability (turn-level strategy) from atomic Tools:
  1. `socratic_explain`  — default conceptual tutoring (`read_lesson`, optional `read_source`)
  2. `deep_solve`        — step-by-step Socratic debugging (`read_lesson` + `read_source` or `render_visual`)
  3. `visualize_concept` — interactive visual illustration (`render_visual` + optional `read_source`)
  4. `source_verify`     — grounded textbook/source verification (`read_source` + optional `render_visual`)
  5. `course_action`     — `flag_question` | `revise_proposal` | `regenerate_unit`

Safety invariants:
  - Strictly intersects with `req.allowedTools` and `registered_tools`.
  - Max 2 tools per turn, no duplicate tool names, max 1 `render_visual` per turn.
  - When `answer_fishing >= 0.80` (System-1 Guardrail): `render_visual` is completely disabled
    to prevent leaking quiz answers through plots/tables/diagrams (Decision #5).
"""

from __future__ import annotations

from dataclasses import dataclass, field
from typing import Any

from app.schemas.internal import TutorStreamInternalRequest

CAPABILITIES = frozenset(
    {"socratic_explain", "deep_solve", "visualize_concept", "source_verify", "course_action"}
)

CAPABILITY_INSTRUCTIONS: dict[str, str] = {
    "socratic_explain": (
        "CAPABILITY = socratic_explain: Explain the intuition clearly, keep it concise, "
        "and end with 1 gentle Socratic check-in question."
    ),
    "deep_solve": (
        "CAPABILITY = deep_solve: Break the reasoning into numbered steps, pinpoint where the "
        "learner's assumption diverged, and guide them to fix the step without giving away locked quiz keys."
    ),
    "visualize_concept": (
        "CAPABILITY = visualize_concept: Tie your explanation directly to the rendered visual "
        "(parameters, sliders, nodes, or rows) so the learner can explore the concept interactively."
    ),
    "source_verify": (
        "CAPABILITY = source_verify: Ground every factual claim in the retrieved source excerpts "
        "and cite exact [chk_...] tags; state clearly if the attached source does not cover the point."
    ),
    "course_action": (
        "CAPABILITY = course_action: Confirm clearly what course action was recorded or proposed "
        "(e.g., flagged question, revised proposal, or ChangeCard preview awaiting confirmation)."
    ),
}

_VISUAL_CUES = (
    "vẽ đồ thị",
    "đồ thị",
    "sơ đồ",
    "vẽ sơ đồ",
    "minh họa",
    "bảng so sánh",
    "hình vẽ",
    "vẽ hình",
    "plot",
    "graph",
    "diagram",
    "flowchart",
    "visualize",
    "visual",
    "chart",
    "draw",
)

_SOURCE_CUES = (
    "nguồn",
    "tài liệu",
    "giáo trình",
    "trích dẫn",
    "đối chiếu",
    "source",
    "paper",
    "pdf",
    "cite",
    "reference",
    "section",
)


@dataclass
class TutorActionPlan:
    capability: str
    tools: list[dict[str, Any]] = field(default_factory=list)


def dispatch_tutor_capability(
    req: TutorStreamInternalRequest,
    triage: dict[str, Any] | None,
    *,
    registered_tools: set[str],
    fallback_tool: str,
    native_actions: list[dict[str, Any]] | None = None,
    max_tools: int = 2,
) -> TutorActionPlan:
    """Resolve turn-level capability and bounded 1..2 tool execution list."""
    triage = triage or {}
    allowed = set(req.allowedTools).intersection(registered_tools)
    answer_fishing = bool(triage.get("answer_fishing"))
    if answer_fishing:
        # Decision #5: Disable render_visual completely under answer_fishing guardrail
        allowed.discard("render_visual")

    lowered = req.userMessage.casefold()
    wants_visual = (not answer_fishing) and (
        bool(triage.get("needs_visual")) or any(kw in lowered for kw in _VISUAL_CUES)
    )
    wants_source = (req.ragEnabled or bool(req.sourceBrief)) and any(
        kw in lowered for kw in _SOURCE_CUES
    )

    # 1. Determine capability
    intent_cap = str(triage.get("intent_capability") or "")
    if fallback_tool in {"flag_question", "revise_proposal", "regenerate_unit"}:
        capability = "course_action"
    elif answer_fishing:
        capability = "socratic_explain"
    elif intent_cap in CAPABILITIES:
        capability = intent_cap
    elif wants_visual:
        capability = "visualize_concept"
    elif wants_source:
        capability = "source_verify"
    elif req.entryPoint == "wrong_answer" or triage.get("confusion_type") in {
        "procedural_slip",
        "formula_misread",
    }:
        capability = "deep_solve"
    else:
        capability = "socratic_explain"

    # 2. Collect candidate tool calls (native first if valid, then capability-driven deterministic plan)
    planned: list[dict[str, Any]] = []
    seen: set[str] = set()

    def _add(name: str, args: dict[str, Any] | None = None) -> None:
        if len(planned) >= max(1, min(2, max_tools)):
            return
        if name not in allowed or name in seen:
            return
        seen.add(name)
        planned.append({"name": name, "arguments": dict(args or {})})

    for act in native_actions or []:
        if not isinstance(act, dict):
            continue
        cname = str(act.get("name") or "")
        cargs = act.get("arguments") if isinstance(act.get("arguments"), dict) else {}
        _add(cname, cargs)

    if capability == "course_action":
        _add(fallback_tool)
    elif capability == "visualize_concept":
        if wants_source:
            _add("read_source")
        _add("render_visual")
        if not planned:
            _add("read_lesson")
    elif capability == "source_verify":
        _add("read_source")
        if wants_visual:
            _add("render_visual")
    elif capability == "deep_solve":
        if fallback_tool == "explain_deeper":
            _add("explain_deeper")
        else:
            _add("read_lesson")
        if wants_visual:
            _add("render_visual")
        elif wants_source:
            _add("read_source")
    else:
        # socratic_explain
        if wants_source:
            _add("read_source")
        if wants_visual:
            _add("render_visual")
        if not planned:
            _add(fallback_tool)

    # Guarantee at least 1 allowed tool if any tool is allowed
    if not planned:
        if fallback_tool in allowed:
            _add(fallback_tool)
        elif "read_lesson" in allowed:
            _add("read_lesson")
        elif allowed:
            _add(next(iter(allowed)))

    # If render_visual was included alongside another tool, reflect visualize_concept unless source_verify/deep_solve
    if any(t["name"] == "render_visual" for t in planned) and capability == "socratic_explain":
        capability = "visualize_concept"

    return TutorActionPlan(capability=capability, tools=planned[: max(1, min(2, max_tools))])
