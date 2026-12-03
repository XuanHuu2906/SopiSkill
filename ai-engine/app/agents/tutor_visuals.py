"""Phase 12E: Safe, zero-eval interactive visual builder & validator for Sopi Tutor (`render_visual`).

Supports all 6 canonical SopiSkill figure kinds (`plot`, `diagram`, `table`, `formula`, `code`, `visual`),
strictly validated through `figure_validator.validate_figure()` (Python AST whitelist, zero `eval`).
"""

from __future__ import annotations

import copy
from typing import Any

from app.agents.figure_validator import ALLOWED_FIGURE_KINDS, validate_figure
from app.schemas.internal import TutorStreamInternalRequest


def _infer_visual_kind(req: TutorStreamInternalRequest, tool_args: dict[str, Any]) -> str:
    explicit = str(tool_args.get("kind") or "").strip().lower()
    if explicit in ALLOWED_FIGURE_KINDS:
        return explicit

    low = req.userMessage.casefold()
    if any(kw in low for kw in ("đồ thị", "hàm số", "đạo hàm", "parabol", "tích phân", "plot", "graph", "curve", "sin", "cos", "slope")):
        return "plot"
    if any(kw in low for kw in ("bảng", "so sánh", "khác nhau", "table", "compare", "comparison", "vs")):
        return "table"
    if any(kw in low for kw in ("code", "python", "javascript", "sql", "mã nguồn", "snippet", "lập trình")):
        return "code"
    if any(kw in low for kw in ("công thức", "phương trình", "formula", "equation", "latex", "bayes")):
        return "formula"
    if any(kw in low for kw in ("quy trình", "sơ đồ", "luồng", "thuật toán", "diagram", "flow", "pipeline", "cycle", "timeline")):
        return "diagram"
    # Default to interactive plot for math/quantitative lessons, else diagram flow
    title = (req.lessonContext.lessonTitle if req.lessonContext else "").casefold()
    if any(kw in title for kw in ("hàm", "đạo hàm", "tích phân", "math", "calculus", "linear", "gradient", "loss")):
        return "plot"
    return "diagram"


def _build_mock_figure(req: TutorStreamInternalRequest, kind: str, title_override: str = "") -> dict[str, Any]:
    is_en = req.language == "en"
    lesson_title = req.lessonContext.lessonTitle if req.lessonContext else ("Concept Overview" if is_en else "Minh họa khái niệm")
    caption = title_override.strip()[:140] or (
        f"Interactive illustration — {lesson_title}" if is_en else f"Minh họa trực quan — {lesson_title}"
    )

    if kind == "plot":
        return {
            "kind": "plot",
            "title": caption,
            "xRange": [-5, 5],
            "yRange": [-4, 12],
            "xLabel": "x",
            "yLabel": "f(x)",
            "params": [
                {
                    "name": "a",
                    "label": "Hệ số a" if not is_en else "Coefficient a",
                    "min": -2,
                    "max": 3,
                    "step": 0.5,
                    "value": 1,
                }
            ],
            "functions": [
                {
                    "expr": "a * x^2",
                    "label": "f(x) = a·x²",
                    "color": "#2563eb",
                },
                {
                    "expr": "2 * a * x",
                    "label": "f'(x) = 2a·x",
                    "color": "#d97706",
                },
            ],
            "points": [{"x": 0, "y": 0, "label": "Đỉnh (0, 0)" if not is_en else "Vertex (0, 0)"}],
        }

    if kind == "table":
        return {
            "kind": "table",
            "title": caption,
            "headers": (
                ["Aspect", "Intuition", "Formal Rule"]
                if is_en
                else ["Khía cạnh", "Trực giác", "Quy tắc chuẩn"]
            ),
            "rows": (
                [
                    ["Core idea", "Visual mental model first", "Precise definition & boundary conditions"],
                    ["Common pitfall", "Relying on surface keywords", "Verify assumptions step by step"],
                ]
                if is_en
                else [
                    ["Ý cốt lõi", "Hiểu bản chất trực quan trước", "Định nghĩa chặt chẽ & điều kiện biên"],
                    ["Lỗi hay gặp", "Chỉ nhìn từ khóa bề mặt", "Kiểm tra từng giả thiết và bước suy luận"],
                ]
            ),
        }

    if kind == "code":
        return {
            "kind": "code",
            "title": caption,
            "language": "python",
            "highlightLines": [2, 3],
            "code": (
                "def step_example(values):\n"
                "    # Trace one analogous example step by step\n"
                "    return [v * 2 for v in values if v > 0]\n"
            ),
        }

    if kind == "formula":
        return {
            "kind": "formula",
            "title": caption,
            "latex": r"f'(x) = \lim_{h \to 0} \frac{f(x + h) - f(x)}{h}",
        }

    if kind == "visual":
        return {
            "kind": "visual",
            "title": caption,
            "items": (
                [
                    {"label": "1. Input", "detail": "Identify given conditions"},
                    {"label": "2. Mechanism", "detail": "Apply core concept rule"},
                    {"label": "3. Check", "detail": "Verify units & edge cases"},
                ]
                if is_en
                else [
                    {"label": "1. Đầu vào", "detail": "Xác định rõ dữ kiện và giả thiết"},
                    {"label": "2. Cơ chế", "detail": "Áp dụng quy tắc cốt lõi từng bước"},
                    {"label": "3. Kiểm chứng", "detail": "Đối chiếu điều kiện biên và kết quả"},
                ]
            ),
        }

    # Default: diagram (`flow`)
    return {
        "kind": "diagram",
        "layout": "flow",
        "title": caption,
        "nodes": (
            [
                {"id": "n1", "label": "Identify Assumptions"},
                {"id": "n2", "label": "Apply Core Rule"},
                {"id": "n3", "label": "Verify Edge Cases"},
            ]
            if is_en
            else [
                {"id": "n1", "label": "Xác định giả thiết"},
                {"id": "n2", "label": "Áp dụng cơ chế lõi"},
                {"id": "n3", "label": "Kiểm chứng kết quả"},
            ]
        ),
        "edges": [
            {"from": "n1", "to": "n2"},
            {"from": "n2", "to": "n3"},
        ],
    }


def build_and_validate_tutor_visual(
    req: TutorStreamInternalRequest,
    tool_args: dict[str, Any] | None = None,
    *,
    triage: dict[str, Any] | None = None,
) -> tuple[dict[str, Any] | None, list[str]]:
    """Build or validate a single Tutor visual figure.

    Returns `(validated_figure, [])` on success, or `(None, errors)` on guardrail/AST rejection.
    Never raises, so an invalid figure gracefully drops without breaking SSE.
    """
    if triage and triage.get("answer_fishing"):
        return None, ["ANSWER_FISHING_VISUAL_BLOCKED"]

    args = tool_args if isinstance(tool_args, dict) else {}
    raw_fig = args.get("figure")
    if isinstance(raw_fig, dict) and raw_fig:
        candidate = copy.deepcopy(raw_fig)
        if not candidate.get("kind") and args.get("kind"):
            candidate["kind"] = args["kind"]
        if not candidate.get("title") and args.get("title"):
            candidate["title"] = str(args["title"])[:140]
        errors = validate_figure(candidate)
        if errors:
            return None, errors
        return candidate, []

    kind = _infer_visual_kind(req, args)
    title_override = str(args.get("title") or "")
    candidate = _build_mock_figure(req, kind, title_override=title_override)
    errors = validate_figure(candidate)
    if errors:
        return None, errors
    return candidate, []
