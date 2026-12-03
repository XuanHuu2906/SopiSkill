"""Strict Pydantic v2 schemas matching `contracts/internal-ai.yaml`."""

from __future__ import annotations

from typing import Any, Literal

from pydantic import BaseModel, ConfigDict, Field, field_validator

FORBIDDEN_ANSWER_KEY_FIELDS = frozenset(
    {"answerIndex", "acceptedAnswers", "answer_key", "solution", "answer", "pairs"}
)


class LlmUsageOut(BaseModel):
    provider: str = "mock"
    model: str = "mock-v1"
    promptTokens: int = Field(default=0, ge=0)
    completionTokens: int = Field(default=0, ge=0)
    totalTokens: int = Field(default=0, ge=0)
    latencyMs: int = Field(default=0, ge=0)


class InterviewQuestionsRequest(BaseModel):
    model_config = ConfigDict(extra="forbid")

    courseId: str = Field(min_length=1, max_length=128)
    topic: str = Field(min_length=1, max_length=300)
    language: Literal["vi", "en"] = "vi"
    sourceBrief: dict[str, Any] | None = None
    onboardingProfile: dict[str, Any] | None = None


class InterviewQuestionItem(BaseModel):
    index: int = Field(ge=0)
    prompt: str
    kind: Literal["freeform", "single", "multi"] = "freeform"
    choices: list[str] = Field(default_factory=list)


class InterviewQuestionsResponse(BaseModel):
    questions: list[InterviewQuestionItem]
    usage: LlmUsageOut = Field(default_factory=LlmUsageOut)


class InterviewAnswerItem(BaseModel):
    question: str = Field(min_length=1, max_length=600)
    answer: str = Field(default="", max_length=2000)


class InterviewEvaluateRequest(BaseModel):
    model_config = ConfigDict(extra="forbid")

    courseId: str = Field(min_length=1, max_length=128)
    topic: str = Field(min_length=1, max_length=300)
    language: Literal["vi", "en"] = "vi"
    answers: list[InterviewAnswerItem] = Field(min_length=1, max_length=20)
    onboardingProfile: dict[str, Any] | None = None


class LearnerProfileOut(BaseModel):
    currentLevel: Literal["beginner", "intermediate", "advanced"]
    depth: Literal["overview", "practical", "deep"]
    preferredStyles: list[str] = Field(default_factory=list)
    weeklyMinutes: int | None = None
    goal: str | None = None


class InterviewEvaluateResponse(BaseModel):
    learnerProfile: LearnerProfileOut


class GradeShortRequest(BaseModel):
    model_config = ConfigDict(extra="forbid")

    lessonId: str = Field(min_length=1, max_length=128)
    blockIndex: int = Field(ge=0)
    language: Literal["vi", "en"] = "vi"
    blockType: Literal["short", "blank"] = "short"
    prompt: str = Field(min_length=1, max_length=2000)
    learnerAnswer: str = Field(default="", max_length=4000)
    acceptedAnswers: list[str] = Field(default_factory=list)
    keyPoints: list[str] = Field(default_factory=list)
    distractorDiagnostics: list[dict[str, Any]] = Field(default_factory=list)
    modelAnswer: str | None = None
    rubric: str | None = None
    dispute: bool = False
    strictMode: bool = False


class KeyPointCheckOut(BaseModel):
    index: int = Field(ge=0)
    text: str
    probability: float = Field(ge=0.0, le=1.0)
    passed: bool


class GradeShortResponse(BaseModel):
    correct: bool
    verdict: Literal["got_it", "almost", "not_yet"]
    keyPoints: list[str] = Field(default_factory=list)
    feedback: str
    method: Literal["exact", "jev_system1", "jev_llm_cascade", "llm_dispute", "semantic_rubric", "fallback"]
    calibratedScore: float | None = None
    sensorConfidence: float | None = None
    contradictionProb: float | None = None
    misconceptionCode: str | None = None
    diagnosticHint: str | None = None
    keyPointChecks: list[KeyPointCheckOut] = Field(default_factory=list)
    escalatedToLlm: bool = False
    usage: LlmUsageOut = Field(default_factory=LlmUsageOut)


class TutorLessonContext(BaseModel):
    model_config = ConfigDict(extra="forbid")

    lessonId: str = Field(min_length=1, max_length=128)
    lessonTitle: str = Field(min_length=1, max_length=300)
    activeBlockIndex: int = Field(ge=0)
    publicBlocks: list[dict[str, Any]] = Field(default_factory=list)

    @field_validator("publicBlocks")
    @classmethod
    def _reject_answer_keys(cls, blocks: list[dict[str, Any]]) -> list[dict[str, Any]]:
        for idx, block in enumerate(blocks):
            if not isinstance(block, dict):
                raise ValueError(f"publicBlocks[{idx}] must be an object.")
            leaked = FORBIDDEN_ANSWER_KEY_FIELDS.intersection(block.keys())
            if leaked:
                raise ValueError(
                    f"Answer-key privacy violation: forbidden fields {sorted(leaked)} in publicBlocks[{idx}]."
                )
        return blocks


class TutorHistoryItem(BaseModel):
    model_config = ConfigDict(extra="forbid")

    role: Literal["user", "assistant"]
    content: str = Field(max_length=4000)


class TutorStreamInternalRequest(BaseModel):
    model_config = ConfigDict(extra="forbid")

    ownerId: str = Field(min_length=1, max_length=128)
    courseId: str = Field(min_length=1, max_length=128)
    threadId: str = Field(min_length=1, max_length=128)
    messageId: str = Field(min_length=1, max_length=128)
    language: Literal["vi", "en"] = "vi"
    entryPoint: Literal[
        "tab", "wrong_answer", "teach_block", "term", "path_harder", "proposal"
    ] = "tab"
    userMessage: str = Field(min_length=1, max_length=2000)
    lessonContext: TutorLessonContext | None = None
    unitContext: dict[str, Any] | None = None
    proposalContext: dict[str, Any] | None = None
    diagnosticContext: dict[str, Any] | None = None
    sourceBrief: dict[str, Any] | None = None
    sourceIds: list[str] | None = None
    delayMs: int = Field(default=0, ge=0, le=2000)
    history: list[TutorHistoryItem] = Field(default_factory=list, max_length=40)
    ragEnabled: bool = False
    learnerMemory: dict[str, Any] | None = None
    allowedTools: list[
        Literal[
            "read_lesson",
            "explain_deeper",
            "read_source",
            "render_visual",
            "flag_question",
            "revise_proposal",
            "regenerate_unit",
        ]
    ] = Field(
        default_factory=lambda: [
            "read_lesson",
            "explain_deeper",
            "read_source",
            "render_visual",
            "flag_question",
            "revise_proposal",
            "regenerate_unit",
        ]
    )


class RagSearchRequest(BaseModel):
    model_config = ConfigDict(extra="forbid")

    ownerId: str = Field(min_length=1, max_length=128)
    courseId: str = Field(min_length=1, max_length=128)
    sourceIds: list[str] | None = None
    query: str = Field(min_length=1, max_length=1000)
    topK: int = Field(default=5, ge=1, le=20)


class RagChunkHitOut(BaseModel):
    chunkId: str
    sourceId: str
    documentId: str | None = None
    sourceTitle: str | None = None
    pageNumber: int | None = None
    sectionAnchor: str | None = None
    content: str
    score: float


class RagSearchResponse(BaseModel):
    retrievalMode: Literal["hybrid_rrf", "fts_only", "hashing_baseline"]
    chunks: list[RagChunkHitOut] = Field(default_factory=list)


class RagDeleteResponse(BaseModel):
    deletedChunks: int = Field(ge=0)


class SourceResearchRequest(BaseModel):
    model_config = ConfigDict(extra="forbid")

    topic: str = Field(min_length=1, max_length=300)
    language: Literal["vi", "en"] = "vi"
    maxTurns: int = Field(default=6, ge=1, le=10)


class ResearchedSourceOut(BaseModel):
    url: str
    title: str
    sourceKind: Literal["arxiv_url", "web_url"]
    domain: str
    rationale: str = ""
    excerpt: str = ""


class SourceResearchResponse(BaseModel):
    sources: list[ResearchedSourceOut] = Field(default_factory=list)
    toolsCalled: list[str] = Field(default_factory=list)
    rejectedUrls: list[str] = Field(default_factory=list)
    turnsUsed: int = Field(default=0, ge=0)
    usage: LlmUsageOut = Field(default_factory=LlmUsageOut)


class ProposalGenerateRequest(BaseModel):
    model_config = ConfigDict(extra="forbid")

    courseId: str = Field(min_length=1, max_length=128)
    topic: str = Field(min_length=1, max_length=300)
    language: Literal["vi", "en"] = "vi"
    learnerProfile: dict[str, Any] = Field(default_factory=dict)
    sourceBrief: dict[str, Any] | None = None


class ProposalGenerateResponse(BaseModel):
    proposal: dict[str, Any]
    toolsCalled: list[str] = Field(default_factory=list)
    turnsUsed: int = Field(default=0, ge=0)
    usage: LlmUsageOut = Field(default_factory=LlmUsageOut)


class ReelCompileRequest(BaseModel):
    model_config = ConfigDict(extra="forbid")

    courseId: str = Field(min_length=1, max_length=128)
    lessonId: str = Field(min_length=1, max_length=128)
    contentVersion: int = Field(default=1, ge=1)
    topic: str = Field(min_length=1, max_length=300)
    lessonTitle: str = Field(min_length=1, max_length=300)
    language: Literal["vi", "en"] = "vi"
    lesson: dict[str, Any] = Field(default_factory=dict)
    availableFigures: list[dict[str, Any]] = Field(default_factory=list)
    prebuiltScript: dict[str, Any] | None = None


class ReelCompileResponse(BaseModel):
    reelId: str
    manifest: dict[str, Any]
    mediaCalls: list[dict[str, Any]] = Field(default_factory=list)
    usage: LlmUsageOut = Field(default_factory=LlmUsageOut)


class ReelAudioDeleteResponse(BaseModel):
    deletedObjects: int = Field(ge=0)


class ConceptIndexItem(BaseModel):
    model_config = ConfigDict(extra="forbid")

    skillId: str = Field(min_length=1, max_length=64)
    skillKey: str = Field(min_length=1, max_length=120)
    title: str = Field(min_length=1, max_length=240)
    description: str = Field(default="", max_length=600)
    bloomLevel: str = Field(default="understand", max_length=24)
    proficiency: float = Field(default=0.4, ge=0.0, le=1.0)
    stability: float = Field(default=1.0, ge=0.1, le=365.0)


class ConceptIndexMatchRequest(BaseModel):
    model_config = ConfigDict(extra="forbid")

    userId: str = Field(min_length=1, max_length=64)
    courseId: str = Field(min_length=1, max_length=64)
    courseTitle: str = Field(default="", max_length=240)
    minSimilarity: float = Field(default=0.82, ge=0.5, le=0.99)
    concepts: list[ConceptIndexItem] = Field(default_factory=list, max_length=100)


class ConceptTransferMatch(BaseModel):
    skillKey: str
    matchedSkillId: str
    matchedCourseId: str
    matchedCourseTitle: str = ""
    similarity: float
    transferredProficiency: float
    transferredStability: float


class ConceptIndexMatchResponse(BaseModel):
    indexedCount: int = Field(ge=0)
    matches: list[ConceptTransferMatch] = Field(default_factory=list)


class MemoryConsolidateRequest(BaseModel):
    model_config = ConfigDict(extra="forbid")

    userId: str = Field(min_length=1, max_length=128)
    courseId: str | None = Field(default=None, max_length=128)
    language: Literal["vi", "en"] = "vi"
    recentTurns: list[dict[str, Any]] = Field(default_factory=list, max_length=24)
    recentMistakes: list[dict[str, Any]] = Field(default_factory=list, max_length=20)
    existingNotes: list[dict[str, Any]] = Field(default_factory=list, max_length=50)


class MemoryCandidateOut(BaseModel):
    layer: Literal["l2_preference", "l2_misconception", "l2_fact"] = "l2_preference"
    content: str
    confidence: float = Field(default=0.80, ge=0.0, le=1.0)
    dedupeKey: str = ""
    courseScoped: bool = False


class MemoryConsolidateResponse(BaseModel):
    newNotes: list[MemoryCandidateOut] = Field(default_factory=list)
    l3Summary: str = ""
