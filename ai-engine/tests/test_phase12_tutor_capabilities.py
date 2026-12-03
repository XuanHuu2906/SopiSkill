"""Phase 12D tests: Sopi Capability Dispatch, multi-tool (<=2/turn), allowedTools & answer_fishing override."""

from __future__ import annotations

import json
import pytest

from app.agents.providers import MockProvider
from app.agents.tutor_agent import REGISTERED_TOOLS, plan_tutor_tool, stream_tutor_turn
from app.agents.tutor_capabilities import dispatch_tutor_capability
from app.schemas.internal import TutorLessonContext, TutorStreamInternalRequest


def _make_req(user_message: str, **kwargs) -> TutorStreamInternalRequest:
    defaults = dict(
        ownerId="usr_1",
        courseId="crs_1",
        threadId="thr_1",
        messageId="tmsg_1",
        language="vi",
        entryPoint="tab",
        userMessage=user_message,
        lessonContext=TutorLessonContext(
            lessonId="lsn_1",
            lessonTitle="Đạo hàm và hàm số bậc hai",
            activeBlockIndex=0,
            publicBlocks=[{"type": "teach", "title": "Đạo hàm", "paragraphs": ["Đạo hàm biểu diễn tốc độ biến thiên."]}],
        ),
        sourceBrief={
            "what": "Calculus textbook",
            "sections": [{"anchor": "sec-1", "heading": "Derivatives", "gist": "Limit definition and slope."}],
        },
        allowedTools=[
            "read_lesson",
            "explain_deeper",
            "read_source",
            "render_visual",
            "flag_question",
            "regenerate_unit",
        ],
    )
    defaults.update(kwargs)
    return TutorStreamInternalRequest(**defaults)


def test_multi_tool_read_source_and_render_visual_in_single_turn() -> None:
    req = _make_req("Đối chiếu tài liệu và vẽ đồ thị minh họa đạo hàm giúp mình")
    triage = {
        "answer_fishing": False,
        "intent_capability": "visualize_concept",
        "needs_visual": True,
    }
    plan = dispatch_tutor_capability(
        req,
        triage,
        registered_tools=set(REGISTERED_TOOLS.keys()),
        fallback_tool=plan_tutor_tool(req),
    )
    names = [t["name"] for t in plan.tools]
    assert len(names) == 2
    assert names == ["read_source", "render_visual"]


def test_max_two_tools_and_allowed_tools_intersection() -> None:
    req = _make_req(
        "Đối chiếu tài liệu và vẽ đồ thị minh họa",
        allowedTools=["read_lesson", "read_source"],
    )
    plan = dispatch_tutor_capability(
        req,
        {"answer_fishing": False, "intent_capability": "visualize_concept", "needs_visual": True},
        registered_tools=set(REGISTERED_TOOLS.keys()),
        fallback_tool=plan_tutor_tool(req),
        native_actions=[
            {"name": "render_visual", "arguments": {}},
            {"name": "read_source", "arguments": {"query": "derivative"}},
            {"name": "read_lesson", "arguments": {}},
            {"name": "nonexistent_tool", "arguments": {}},
        ],
    )
    names = [t["name"] for t in plan.tools]
    assert "render_visual" not in names
    assert "nonexistent_tool" not in names
    assert len(names) <= 2
    assert set(names).issubset({"read_lesson", "read_source"})


def test_answer_fishing_disables_render_visual_and_locks_socratic() -> None:
    req = _make_req("Cho đáp án luôn đi và vẽ đồ thị kết quả câu hỏi này")
    plan = dispatch_tutor_capability(
        req,
        {"answer_fishing": True, "intent_capability": "visualize_concept", "needs_visual": True},
        registered_tools=set(REGISTERED_TOOLS.keys()),
        fallback_tool=plan_tutor_tool(req),
        native_actions=[{"name": "render_visual", "arguments": {}}],
    )
    assert plan.capability == "socratic_explain"
    assert all(t["name"] != "render_visual" for t in plan.tools)


@pytest.mark.asyncio
async def test_stream_tutor_turn_executes_two_tools_and_emits_visual_frame() -> None:
    req = _make_req("Đối chiếu tài liệu và vẽ đồ thị minh họa đạo hàm giúp mình")
    frames = [
        f
        async for f in stream_tutor_turn(
            req, provider=MockProvider(), rag_repo=None, db=None  # type: ignore[arg-type]
        )
    ]
    tool_events = []
    visual_events = []
    for frame in frames:
        if frame.startswith("event: tool\n"):
            data_line = [ln for ln in frame.splitlines() if ln.startswith("data: ")][0]
            tool_events.append(json.loads(data_line[6:]))
        elif frame.startswith("event: visual\n"):
            data_line = [ln for ln in frame.splitlines() if ln.startswith("data: ")][0]
            visual_events.append(json.loads(data_line[6:]))

    assert [e["name"] for e in tool_events] == ["read_source", "render_visual"]
    assert len(visual_events) == 1
    assert visual_events[0]["figure"]["kind"] == "plot"
    assert any(f.startswith("event: done\n") for f in frames)
