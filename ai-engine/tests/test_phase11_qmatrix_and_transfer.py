from __future__ import annotations

from app.agents.planner_agent import _normalize_proposal, validate_prerequisite_dag
from app.agents.providers import MockProvider
from app.db.session import ensure_sqlite_tables, get_session_factory
from app.rag.repository import RagRepository


def test_kahn_dag_validator_strips_cycle_back_edges():
    concepts = ["c1", "c2", "c3"]
    prereqs = [
        {"fromSkillKey": "c1", "toSkillKey": "c2", "minMastery": 0.6},
        {"fromSkillKey": "c2", "toSkillKey": "c3", "minMastery": 0.6},
        {"fromSkillKey": "c3", "toSkillKey": "c1", "minMastery": 0.6},  # cycle!
        {"fromSkillKey": "c1", "toSkillKey": "c1"},  # self-loop!
        {"fromSkillKey": "c1", "toSkillKey": "missing"},  # unknown node!
    ]
    cleaned = validate_prerequisite_dag(concepts, prereqs)
    pairs = [(e["fromSkillKey"], e["toSkillKey"]) for e in cleaned]
    assert pairs == [("c1", "c2"), ("c2", "c3")]


def test_normalize_proposal_synthesizes_fine_grained_qmatrix_when_omitted():
    normalized = _normalize_proposal(
        {
            "title": "Linear Algebra",
            "summary": "Core vectors and matrices",
            "units": [
                {
                    "title": "Unit 1",
                    "lessonTitles": ["Vectors and Dot Product", "Matrix Multiplication"],
                }
            ],
        },
        topic="Linear Algebra",
        language="en",
    )
    assert len(normalized["concepts"]) >= 4  # at least 2 concepts per lesson
    assert all(len(lsn["conceptKeys"]) >= 2 for lsn in normalized["units"][0]["lessons"])
    assert len(normalized["prerequisites"]) >= 1


async def test_mock_provider_emits_qmatrix_and_distractor_diagnostics():
    provider = MockProvider()
    proposal, _ = await provider.generate_proposal(
        topic="FastAPI", language="en", learner_profile={"currentLevel": "beginner"}
    )
    assert len(proposal["concepts"]) >= 8
    assert len(proposal["prerequisites"]) >= 4
    lesson, _ = await provider.generate_lesson(
        topic="FastAPI",
        unit_title="Foundations",
        lesson_title="What is FastAPI?",
        language="en",
        learner_profile={"currentLevel": "beginner"},
    )
    mc = lesson["blocks"][1]
    assert mc["conceptKey"] == "c1_def"
    assert mc["cognitiveLevel"] == "understand"
    assert len(mc["distractorDiagnostics"]) == 2


async def test_cross_course_concept_vector_transfer_above_threshold():
    await ensure_sqlite_tables()
    repo = RagRepository()
    factory = get_session_factory()

    async with factory() as db:
        await repo.delete_by_user(db, "usr_transfer_1")
        # Course 1 indexes high proficiency in "Gradient Descent Optimization"
        m1 = await repo.upsert_and_match_concepts(
            db,
            user_id="usr_transfer_1",
            course_id="crs_ml_1",
            course_title="Machine Learning Foundations",
            concepts=[
                {
                    "skill_id": "skl_ml_gd",
                    "skill_key": "gd_opt",
                    "title": "Gradient Descent Optimization",
                    "description": "Iteratively updating parameters against the negative loss gradient.",
                    "bloom_level": "apply",
                    "proficiency": 0.91,
                    "stability": 14.5,
                }
            ],
            min_similarity=0.82,
        )
        assert m1 == []

        # Course 2 introduces nearly identical concept -> should match Course 1 >= 0.82
        m2 = await repo.upsert_and_match_concepts(
            db,
            user_id="usr_transfer_1",
            course_id="crs_dl_2",
            course_title="Deep Learning Optimization",
            concepts=[
                {
                    "skill_id": "skl_dl_gd",
                    "skill_key": "dl_gd_opt",
                    "title": "Gradient Descent Optimization",
                    "description": "Iteratively updating parameters against the negative loss gradient.",
                    "bloom_level": "apply",
                    "proficiency": 0.40,
                    "stability": 1.0,
                }
            ],
            min_similarity=0.82,
        )
        assert len(m2) == 1
        assert m2[0]["skillKey"] == "dl_gd_opt"
        assert m2[0]["matchedSkillId"] == "skl_ml_gd"
        assert m2[0]["similarity"] >= 0.99
        assert m2[0]["transferredProficiency"] == 0.91
        assert m2[0]["transferredStability"] == 14.5
        await repo.delete_by_user(db, "usr_transfer_1")
