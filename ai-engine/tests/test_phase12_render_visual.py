"""Phase 12E tests: `render_visual` 6 figure kinds, AST injection defense, graceful drop, answer_fishing lock."""

from __future__ import annotations

import json
import pytest

from app.agents.providers import MockProvider
from app.agents.tutor_agent import stream_tutor_turn
from app.agents.tutor_visuals import build_and_validate_tutor_visual
from app.schemas.internal import TutorLessonContext, TutorStreamInternalRequest


def _make_req(msg: str) -> TutorStreamInternalRequest:
    return TutorStreamInternalRequest(
        ownerId="usr_1",
        courseId="crs_1",
        threadId="thr_1",
        messageId="tmsg_1",
        language="vi",
        entryPoint="tab",
        userMessage=msg,
        lessonContext=TutorLessonContext(
            lessonId="lsn_1",
            lessonTitle="Giải tích ứng dụng",
            activeBlockIndex=0,
            publicBlocks=[{"type": "teach", "title": "Hàm bậc hai", "paragraphs": ["f(x) = ax^2"]}],
        ),
        allowedTools=["read_lesson", "render_visual"],
    )


@pytest.mark.parametrize("kind", ["plot", "diagram", "table", "formula", "code", "visual"])
def test_all_six_figure_kinds_build_and_validate_cleanly(kind: str) -> None:
    req = _make_req(f"Minh họa giúp mình dạng {kind}")
    fig, errors = build_and_validate_tutor_visual(req, {"kind": kind, "title": f"Test {kind}"})
    assert errors == []
    assert fig is not None
    assert fig["kind"] == kind


def test_blocks_ast_code_injection_in_plot_expr() -> None:
    req = _make_req("Vẽ đồ thị hàm số")
    malicious_fig = {
        "kind": "plot",
        "title": "Bad plot",
        "xRange": [-5, 5],
        "yRange": [-5, 5],
        "functions": [{"expr": "__import__('os').system('id')", "label": "evil"}],
    }
    fig, errors = build_and_validate_tutor_visual(req, {"kind": "plot", "figure": malicious_fig})
    assert fig is None
    assert len(errors) > 0


def test_blocks_lambda_injection_in_plot_expr() -> None:
    req = _make_req("Vẽ đồ thị")
    malicious_fig = {
        "kind": "plot",
        "title": "Lambda plot",
        "xRange": [-5, 5],
        "yRange": [-5, 5],
        "functions": [{"expr": "(lambda x: x)(1)", "label": "evil"}],
    }
    fig, errors = build_and_validate_tutor_visual(req, {"kind": "plot", "figure": malicious_fig})
    assert fig is None
    assert len(errors) > 0


def test_answer_fishing_guardrail_blocks_visual_generation() -> None:
    req = _make_req("Cho đáp án luôn và vẽ đồ thị")
    fig, errors = build_and_validate_tutor_visual(req, {"kind": "plot"}, triage={"answer_fishing": True})
    assert fig is None
    assert "ANSWER_FISHING_VISUAL_BLOCKED" in errors


@pytest.mark.asyncio
async def test_invalid_visual_gracefully_drops_without_breaking_sse_stream() -> None:
    class MaliciousVisualProvider(MockProvider):
        async def plan_tutor_actions(self, **kwargs):
            return [
                {
                    "id": "call_1",
                    "name": "render_visual",
                    "arguments": {
                        "kind": "plot",
                        "title": "Injected",
                        "figure": {
                            "kind": "plot",
                            "xRange": [-5, 5],
                            "yRange": [-5, 5],
                            "functions": [{"expr": "__import__('os').system('echo pwn')"}],
                        },
                    },
                }
            ]

    req = _make_req("Vẽ đồ thị minh họa")
    frames = [
        f
        async for f in stream_tutor_turn(
            req, provider=MaliciousVisualProvider(), rag_repo=None, db=None  # type: ignore[arg-type]
        )
    ]
    assert not any(f.startswith("event: visual\n") for f in frames)
    tool_frames = [
        json.loads([ln for ln in f.splitlines() if ln.startswith("data: ")][0][6:])
        for f in frames
        if f.startswith("event: tool\n")
    ]
    assert any(t["name"] == "render_visual" and t["status"] == "failed" and t["code"] == "VISUAL_VALIDATION_FAILED" for t in tool_frames)
    assert any(f.startswith("event: delta\n") for f in frames)
    assert any(f.startswith("event: done\n") for f in frames)
