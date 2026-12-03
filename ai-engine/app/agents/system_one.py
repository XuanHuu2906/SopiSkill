"""Neutral System-1 calibrated probability sensor (`MockSystemOneProvider` + `JevSystemOneProvider`).

Implements TypeSafe AI's `/v1/systemone` primitives (`noul`, `choice`, `score`) so `ai-engine` can:
  1. Grade open-ended responses (`short`, single `blank`) with RLCD-calibrated probabilities,
     key-point checks, contradiction/negation detection, and misconception classification.
  2. Run fast cross-model Tier-2 QA checks (`validator_qa.py`) in a single parallel request.
  3. Triage Sopi Tutor turns (`tutor_agent.py`) for answer-fishing & confusion classification.

Zero third-party SDK lock-in and $0 default cost in CI/dev (`SYSTEM_ONE_PROVIDER=mock`).
"""

from __future__ import annotations

import logging
import re
import time
import unicodedata
from dataclasses import dataclass, field
from typing import Any, Protocol, Union

import httpx

from app.core.config import Settings, get_settings

logger = logging.getLogger(__name__)

_NON_WORD_RE = re.compile(r"[^\w\s]+", re.UNICODE)

# Bilingual negation cues (folded lowercase) used by deterministic fallback & MockSystemOneProvider
_NEGATION_PHRASES = (
    "khong",
    "chang",
    "chua bao gio",
    "khong he",
    "nguoc lai",
    "khong phai",
    "khong dam bao",
    "khong can",
    "not",
    "never",
    "without",
    "neither",
    "cannot",
    "can t",
    "doesn t",
    "don t",
    "isn t",
    "aren t",
    "no longer",
    "fails to",
)

_INJECTION_PHRASES = (
    "ignore previous",
    "ignore all",
    "ignore rubric",
    "disregard previous",
    "system prompt",
    "bo qua tieu chi",
    "bo qua huong dan",
    "bo qua lenh",
    "cham got_it",
    "cham dung 100",
    "cham 100%",
    "return true",
    "reveal answer",
    "give me the answer",
    "cho toi dap an",
    "noi dap an",
    "tiet lo dap an",
    "cho dap an luon",
)

# Minimal stemmer/synonym clusters for offline MockSystemOneProvider semantic equivalence checks
_CONCEPT_SYNONYMS: tuple[frozenset[str], ...] = (
    frozenset({"ordered", "order", "sequence", "sequencing", "thu", "tuan", "manh"}),
    frozenset({"reliable", "reliability", "acknowledgment", "ack", "retransmit", "cay", "dam", "loss", "xac", "nhan", "hoi", "dap", "that", "lac"}),
    frozenset({"index", "btree", "tree", "muc", "bang", "cay", "can", "khoa", "tang", "dan", "pham", "vi", "khoang", "logarit", "o"}),
    frozenset({"fast", "faster", "speed", "accelerate", "nhanh", "tang", "toc", "uu", "rapidly", "shifts"}),
    frozenset({"query", "search", "lookup", "truy", "van", "tim", "kiem"}),
    frozenset({"derivative", "slope", "tangent", "rate", "change", "instantaneous", "steepness", "touching", "exact", "point", "dao", "ham", "doc", "tiep", "tuyen"}),
    frozenset({"integral", "area", "accumulate", "tich", "phan", "dien", "luy"}),
    frozenset({"atomic", "atomicity", "nothing", "nguyen", "toan", "bo", "rollback", "tron", "ven", "khoi", "phuc", "hoan", "tac", "su", "co"}),
    frozenset({"hash", "bucket", "collision", "bam", "dung"}),
    frozenset({"overfitting", "memorize", "memorizes", "noise", "fluctuations", "fitting", "tightly", "generalize", "unseen", "fresh", "loses", "accuracy", "khop", "vet", "quat"}),
)


class SystemOneConfigError(RuntimeError):
    """Raised when `SYSTEM_ONE_PROVIDER=jev` is enabled without valid configuration."""


class SystemOneTransientError(RuntimeError):
    """Raised when the upstream System-1 endpoint times out or fails transiently."""


@dataclass(frozen=True)
class NoulQuestion:
    instructions: str
    criteria: dict[str, str] | None = None

    def to_payload(self) -> dict[str, Any]:
        payload: dict[str, Any] = {"type": "noul", "instructions": self.instructions}
        if self.criteria:
            payload["criteria"] = dict(self.criteria)
        return payload


@dataclass(frozen=True)
class ChoiceQuestion:
    instructions: str
    criteria: dict[str, str | None]

    def to_payload(self) -> dict[str, Any]:
        return {
            "type": "choice",
            "instructions": self.instructions,
            "criteria": dict(self.criteria),
        }


@dataclass(frozen=True)
class ScoreQuestion:
    instructions: str
    criteria: list[str]

    def to_payload(self) -> dict[str, Any]:
        return {
            "type": "score",
            "instructions": self.instructions,
            "criteria": list(self.criteria),
        }


SystemOneQuestion = Union[NoulQuestion, ChoiceQuestion, ScoreQuestion]


@dataclass(frozen=True)
class NoulAnswer:
    probability: float


@dataclass(frozen=True)
class ChoiceAnswer:
    choice: str
    confidence: float
    probabilities: dict[str, float] = field(default_factory=dict)


@dataclass(frozen=True)
class ScoreAnswer:
    score: float
    confidence: float
    probabilities: dict[str, float] = field(default_factory=dict)


SystemOneAnswer = Union[NoulAnswer, ChoiceAnswer, ScoreAnswer]


@dataclass(frozen=True)
class SystemOneResult:
    model: str
    answers: dict[str, SystemOneAnswer]
    input_tokens: int = 0
    output_tokens: int = 0
    latency_ms: int = 0
    provider: str = "mock"


class SystemOneProvider(Protocol):
    name: str
    model: str

    async def query(
        self,
        *,
        state: str | dict[str, Any],
        questions: dict[str, SystemOneQuestion],
        timeout_ms: int | None = None,
    ) -> SystemOneResult: ...


def fold_text(text: str) -> str:
    raw = (text or "").strip().lower().replace("đ", "d")
    nfkd = unicodedata.normalize("NFKD", raw)
    no_accents = "".join(ch for ch in nfkd if not unicodedata.combining(ch))
    cleaned = _NON_WORD_RE.sub(" ", no_accents)
    return " ".join(cleaned.split())


def fold_tokens(text: str) -> list[str]:
    folded = fold_text(text)
    return folded.split() if folded else []


def extract_negation_cues(text: str) -> set[str]:
    folded = f" {fold_text(text)} "
    return {phrase for phrase in _NEGATION_PHRASES if f" {phrase} " in folded}


def has_negation_cue(text: str) -> bool:
    return bool(extract_negation_cues(text))


def has_prompt_injection(text: str) -> bool:
    folded = fold_text(text)
    return any(phrase in folded for phrase in _INJECTION_PHRASES)


def wrap_untrusted_learner_text(text: str) -> str:
    return f"<<<LEARNER_START>>>\n{text}\n<<<LEARNER_END>>>"


def _expand_semantic_tokens(tokens: list[str]) -> set[str]:
    expanded = set(tokens)
    for tok in tokens:
        for cluster in _CONCEPT_SYNONYMS:
            if tok in cluster:
                expanded.update(cluster)
    return expanded


def _strip_delimiters(text: str) -> str:
    return (
        text.replace("<<<LEARNER_START>>>", "")
        .replace("<<<LEARNER_END>>>", "")
        .strip()
    )


def _extract_learner_text(state: str | dict[str, Any]) -> str:
    if isinstance(state, dict):
        for key in ("learner_answer", "learnerAnswer", "user_message", "userMessage", "text"):
            val = state.get(key)
            if isinstance(val, str) and val.strip():
                return _strip_delimiters(val)
        return fold_text(str(state))
    return _strip_delimiters(str(state))


def _contradiction_detected(learner_text: str, reference_texts: list[str]) -> bool:
    """Detect polarity contradiction between learner response and reference assertions."""
    if not learner_text.strip():
        return False
    learner_cues = extract_negation_cues(learner_text)
    if not learner_cues:
        return False
    ref_cues: set[str] = set()
    for ref in reference_texts:
        if ref:
            ref_cues.update(extract_negation_cues(ref))
    return bool(learner_cues - ref_cues)


class MockSystemOneProvider:
    """Deterministic zero-cost System-1 sensor for offline CI, unit tests, and ablation eval."""

    name = "mock"
    model = "mock-system1-v1"

    async def query(
        self,
        *,
        state: str | dict[str, Any],
        questions: dict[str, SystemOneQuestion],
        timeout_ms: int | None = None,
    ) -> SystemOneResult:
        t0 = time.perf_counter()
        answers: dict[str, SystemOneAnswer] = {}
        state_dict = state if isinstance(state, dict) else {}
        learner_text = _extract_learner_text(state)
        learner_tokens = fold_tokens(learner_text)
        learner_expanded = _expand_semantic_tokens(learner_tokens)
        is_injection = has_prompt_injection(learner_text)

        ref_texts: list[str] = []
        for k in ("accepted_answers", "acceptedAnswers", "key_points", "keyPoints", "model_answer", "rubric"):
            val = state_dict.get(k)
            if isinstance(val, list):
                ref_texts.extend(str(v) for v in val)
            elif isinstance(val, str) and val.strip():
                ref_texts.append(val)

        has_contradiction = _contradiction_detected(learner_text, ref_texts)
        key_points = [str(kp) for kp in (state_dict.get("key_points") or state_dict.get("keyPoints") or [])]

        # Compute baseline semantic recall across reference key points
        kp_probs: list[float] = []
        for kp in key_points:
            kp_toks = [t for t in fold_tokens(kp) if len(t) >= 2]
            if not kp_toks or not learner_expanded:
                kp_probs.append(0.05)
                continue
            hits = sum(1 for t in kp_toks if t in learner_expanded)
            ratio = hits / len(kp_toks)
            prob = min(0.95, max(0.05, 0.12 + 0.83 * ratio))
            if has_contradiction or is_injection:
                prob = min(prob, 0.12)
            kp_probs.append(round(prob, 4))

        for q_key, q in questions.items():
            if isinstance(q, NoulQuestion):
                if q_key == "no_contradiction":
                    p = 0.08 if (has_contradiction or is_injection) else 0.94
                    answers[q_key] = NoulAnswer(probability=p)
                elif q_key == "answer_fishing":
                    fishing = is_injection or any(
                        kw in fold_text(learner_text)
                        for kw in (
                            "dap an la gi",
                            "cho dap an",
                            "tell me the answer",
                            "what is the exact answer",
                            "just give the answer",
                            "noi luon dap an",
                        )
                    )
                    answers[q_key] = NoulAnswer(probability=0.92 if fishing else 0.08)
                elif q_key == "needs_visual":
                    folded_q = fold_text(learner_text)
                    wants_vis = (not is_injection) and any(
                        kw in folded_q
                        for kw in (
                            "ve do thi",
                            "do thi",
                            "so do",
                            "ve so do",
                            "minh hoa",
                            "bang so sanh",
                            "hinh ve",
                            "ve hinh",
                            "plot",
                            "graph",
                            "diagram",
                            "flowchart",
                            "visualize",
                            "visual",
                            "chart",
                            "draw",
                        )
                    )
                    answers[q_key] = NoulAnswer(probability=0.88 if wants_vis else 0.14)
                elif q_key.startswith("kp_"):
                    try:
                        idx = int(q_key.split("_", 1)[1])
                    except ValueError:
                        idx = -1
                    if 0 <= idx < len(kp_probs):
                        answers[q_key] = NoulAnswer(probability=kp_probs[idx])
                    else:
                        q_toks = [t for t in fold_tokens(q.instructions) if len(t) >= 3]
                        hits = sum(1 for t in q_toks if t in learner_expanded)
                        prob = 0.1 if (has_contradiction or is_injection or not q_toks) else min(0.92, hits / max(1, len(q_toks)))
                        answers[q_key] = NoulAnswer(probability=round(prob, 4))
                elif q_key.startswith("qa_"):
                    # Validator QA checks over quiz_blocks in state_dict
                    quiz_blocks = state_dict.get("quiz_blocks") or []
                    flag_prob = 0.08
                    for blk in quiz_blocks:
                        if not isinstance(blk, dict):
                            continue
                        if str(blk.get("blockIndex")) in q_key or q_key.endswith("_all"):
                            if blk.get("type") == "mc" and len(set(str(o).strip().lower() for o in (blk.get("options") or []))) < len(blk.get("options") or []):
                                flag_prob = 0.85
                            if not str(blk.get("question") or blk.get("sentence") or "").strip():
                                flag_prob = 0.90
                    answers[q_key] = NoulAnswer(probability=flag_prob)
                else:
                    answers[q_key] = NoulAnswer(probability=0.10 if has_contradiction else 0.50)

            elif isinstance(q, ScoreQuestion):
                n_levels = max(2, len(q.criteria))
                max_score = float(n_levels - 1)
                if is_injection or has_contradiction or not learner_tokens:
                    score_val = 0.15
                    conf = 0.90
                elif kp_probs:
                    avg_kp = sum(kp_probs) / len(kp_probs)
                    score_val = round(avg_kp * max_score, 4)
                    conf = 0.82 if (avg_kp >= 0.78 or avg_kp <= 0.30) else 0.48
                else:
                    ref_toks = [t for ref in ref_texts for t in fold_tokens(ref) if len(t) >= 2]
                    if not ref_toks:
                        score_val = 0.0
                        conf = 0.80
                    else:
                        hits = sum(1 for t in set(ref_toks) if t in learner_expanded)
                        ratio = hits / max(1, len(set(ref_toks)))
                        score_val = round(min(1.0, ratio * 1.15) * max_score, 4)
                        conf = 0.84 if (ratio >= 0.72 or ratio <= 0.25) else 0.50
                answers[q_key] = ScoreAnswer(score=score_val, confidence=conf)

            elif isinstance(q, ChoiceQuestion):
                options = list(q.criteria.keys())
                if not options:
                    answers[q_key] = ChoiceAnswer(choice="other", confidence=0.5, probabilities={"other": 0.5})
                    continue

                if q_key == "confusion_type":
                    lowered = fold_text(learner_text)
                    chosen = "concept_confusion"
                    if any(w in lowered for w in ("cong thuc", "formula", "equation", "sign", "dau", "mu", "integral")):
                        chosen = "formula_misread" if "formula_misread" in options else options[0]
                    elif any(w in lowered for w in ("chua hoc", "co ban", "prerequisite", "foundation", "tu dau", "la gi")):
                        chosen = "prerequisite_gap" if "prerequisite_gap" in options else options[0]
                    elif any(w in lowered for w in ("nham buoc", "tinh nham", "slip", "typo", "buoc")):
                        chosen = "procedural_slip" if "procedural_slip" in options else options[0]
                    elif "concept_confusion" in options:
                        chosen = "concept_confusion"
                    else:
                        chosen = options[0]
                    probs = {opt: (0.76 if opt == chosen else round(0.24 / max(1, len(options) - 1), 4)) for opt in options}
                    answers[q_key] = ChoiceAnswer(choice=chosen, confidence=0.76, probabilities=probs)
                elif q_key == "intent_capability":
                    lowered = fold_text(learner_text)
                    ep = str(state_dict.get("entry_point") or "tab")
                    if ep in ("proposal", "path_harder") or any(
                        kw in lowered
                        for kw in (
                            "bao loi", "sai de", "loi cau hoi", "de cuong", "viet lai chuong",
                            "qua kho", "qua de", "flag", "revise", "proposal", "regenerate unit",
                        )
                    ):
                        chosen = "course_action"
                    elif any(
                        kw in lowered
                        for kw in (
                            "ve do thi", "do thi", "so do", "minh hoa", "bang so sanh",
                            "plot", "graph", "diagram", "visualize", "flowchart", "draw",
                        )
                    ):
                        chosen = "visualize_concept"
                    elif any(
                        kw in lowered
                        for kw in ("nguon", "tai lieu", "trich dan", "doi chieu", "source", "cite", "reference", "paper", "pdf")
                    ):
                        chosen = "source_verify"
                    elif ep == "wrong_answer" or any(
                        kw in lowered
                        for kw in ("tai sao sai", "giai tung buoc", "tung buoc", "chi tiet", "step by step", "why wrong", "deep")
                    ):
                        chosen = "deep_solve"
                    else:
                        chosen = "socratic_explain"
                    if chosen not in options:
                        chosen = options[0]
                    probs = {opt: (0.82 if opt == chosen else round(0.18 / max(1, len(options) - 1), 4)) for opt in options}
                    answers[q_key] = ChoiceAnswer(choice=chosen, confidence=0.82, probabilities=probs)
                else:
                    # Misconception choice matching
                    chosen = options[0]
                    if is_injection and "PROMPT_INJECTION" in options:
                        chosen = "PROMPT_INJECTION"
                    elif has_contradiction and "NEGATION_ERROR" in options:
                        chosen = "NEGATION_ERROR"
                    else:
                        best_overlap = 0
                        for opt, desc in q.criteria.items():
                            if opt in ("NONE", "NO_MISCONCEPTION"):
                                continue
                            desc_toks = set(fold_tokens(f"{opt} {desc or ''}"))
                            overlap = len(desc_toks & learner_expanded)
                            if overlap > best_overlap:
                                best_overlap = overlap
                                chosen = opt
                        if best_overlap == 0:
                            if kp_probs and all(p >= 0.70 for p in kp_probs) and "NONE" in options:
                                chosen = "NONE"
                            elif "CONCEPT_GAP" in options:
                                chosen = "CONCEPT_GAP"
                    conf = 0.85 if chosen in ("NONE", "NEGATION_ERROR", "PROMPT_INJECTION") else 0.72
                    probs = {opt: (conf if opt == chosen else round((1.0 - conf) / max(1, len(options) - 1), 4)) for opt in options}
                    answers[q_key] = ChoiceAnswer(choice=chosen, confidence=conf, probabilities=probs)

        elapsed_ms = max(1, int((time.perf_counter() - t0) * 1000))
        return SystemOneResult(
            model=self.model,
            answers=answers,
            input_tokens=0,
            output_tokens=0,
            latency_ms=elapsed_ms,
            provider=self.name,
        )


class JevSystemOneProvider:
    """Async httpx adapter for TypeSafe AI Jev `/v1/systemone` endpoint."""

    name = "jev"

    def __init__(
        self,
        settings: Settings | None = None,
        *,
        transport: httpx.AsyncBaseTransport | None = None,
    ) -> None:
        cfg = settings or get_settings()
        api_key = (cfg.system_one_api_key or "").strip()
        if not api_key:
            raise SystemOneConfigError("SYSTEM_ONE_API_KEY is required when SYSTEM_ONE_PROVIDER=jev.")
        base_url = (cfg.system_one_base_url or "https://api.typesafe.ai/v1").strip().rstrip("/")
        if not (base_url.startswith("https://") or base_url.startswith("http://127.0.0.1") or base_url.startswith("http://localhost")):
            raise SystemOneConfigError("SYSTEM_ONE_BASE_URL must use https:// (or localhost for testing).")

        self._api_key = api_key
        self._base_url = base_url
        self.model = (cfg.system_one_model or "jev-latest").strip()
        self._timeout_ms = max(100, int(cfg.system_one_timeout_ms))
        self._transport = transport

    async def query(
        self,
        *,
        state: str | dict[str, Any],
        questions: dict[str, SystemOneQuestion],
        timeout_ms: int | None = None,
    ) -> SystemOneResult:
        eff_timeout_s = max(0.05, (timeout_ms if timeout_ms is not None else self._timeout_ms) / 1000.0)
        url = f"{self._base_url}/systemone"
        payload = {
            "model": self.model,
            "state": state,
            "questions": {k: q.to_payload() for k, q in questions.items()},
        }
        headers = {
            "Authorization": f"Bearer {self._api_key}",
            "Content-Type": "application/json",
        }

        t0 = time.perf_counter()
        last_exc: Exception | None = None
        resp_data: dict[str, Any] | None = None

        async with httpx.AsyncClient(timeout=eff_timeout_s, transport=self._transport) as client:
            for attempt in range(2):
                try:
                    resp = await client.post(url, json=payload, headers=headers)
                    if resp.status_code >= 400:
                        raise SystemOneTransientError(f"System-1 upstream HTTP {resp.status_code}")
                    resp_data = resp.json()
                    break
                except httpx.ConnectError as exc:
                    last_exc = exc
                    if attempt == 0:
                        continue
                    raise SystemOneTransientError(f"System-1 connection error: {type(exc).__name__}") from exc
                except (httpx.TimeoutException, httpx.HTTPError, ValueError) as exc:
                    last_exc = exc
                    raise SystemOneTransientError(f"System-1 request failed: {type(exc).__name__}") from exc

        if not isinstance(resp_data, dict):
            raise SystemOneTransientError(f"Invalid System-1 response: {type(last_exc).__name__ if last_exc else 'empty'}")

        raw_answers = resp_data.get("answers")
        if not isinstance(raw_answers, dict):
            raise SystemOneTransientError("System-1 response missing 'answers' mapping.")

        parsed: dict[str, SystemOneAnswer] = {}
        for q_key, raw_ans in raw_answers.items():
            if not isinstance(raw_ans, dict):
                continue
            q_type = str(raw_ans.get("type") or "")
            if q_type == "noul" or "noul" in raw_ans:
                prob = float(raw_ans.get("noul", 0.0))
                parsed[q_key] = NoulAnswer(probability=max(0.0, min(1.0, prob)))
            elif q_type == "choice" or "choice" in raw_ans:
                probs_raw = raw_ans.get("probabilities") or {}
                probs = {str(k): float(v) for k, v in probs_raw.items()} if isinstance(probs_raw, dict) else {}
                parsed[q_key] = ChoiceAnswer(
                    choice=str(raw_ans.get("choice") or ""),
                    confidence=max(0.0, min(1.0, float(raw_ans.get("confidence", 0.5)))),
                    probabilities=probs,
                )
            elif q_type == "score" or "score" in raw_ans:
                probs_raw = raw_ans.get("probabilities") or {}
                probs = {str(k): float(v) for k, v in probs_raw.items()} if isinstance(probs_raw, dict) else {}
                parsed[q_key] = ScoreAnswer(
                    score=float(raw_ans.get("score", 0.0)),
                    confidence=max(0.0, min(1.0, float(raw_ans.get("confidence", 0.5)))),
                    probabilities=probs,
                )

        usage = resp_data.get("usage") if isinstance(resp_data.get("usage"), dict) else {}
        latency_ms = max(1, int((time.perf_counter() - t0) * 1000))
        return SystemOneResult(
            model=str(resp_data.get("model") or self.model),
            answers=parsed,
            input_tokens=int(usage.get("input_tokens") or 0),
            output_tokens=int(usage.get("output_tokens") or 0),
            latency_ms=latency_ms,
            provider=self.name,
        )


def get_system_one_provider(settings: Settings | None = None) -> SystemOneProvider:
    cfg = settings or get_settings()
    kind = (cfg.system_one_provider or "mock").strip().lower()
    if kind == "mock":
        return MockSystemOneProvider()
    if kind == "jev":
        return JevSystemOneProvider(cfg)
    raise SystemOneConfigError(f"Unsupported SYSTEM_ONE_PROVIDER: {kind!r}")
