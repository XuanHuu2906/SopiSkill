"""Phase 11B: Cross-course learner concept vector registry (`rag.learner_concept_vectors`).

Revision ID: 0004_learner_concept_vectors
Revises: 0003_source_figures_registry
Create Date: 2026-11-29
"""

from __future__ import annotations

import os

from alembic import op

revision = "0004_learner_concept_vectors"
down_revision = "0003_source_figures_registry"
branch_labels = None
depends_on = None

EMBED_DIM = int(os.environ.get("EMBEDDING_DIMENSION", "256"))


def upgrade() -> None:
    bind = op.get_bind()
    if bind.dialect.name == "postgresql":
        op.execute(
            f"""
            CREATE TABLE IF NOT EXISTS rag.learner_concept_vectors (
                id VARCHAR(128) PRIMARY KEY,
                user_id VARCHAR(64) NOT NULL,
                course_id VARCHAR(64) NOT NULL,
                course_title TEXT,
                skill_id VARCHAR(64) NOT NULL,
                skill_key VARCHAR(120) NOT NULL,
                concept_title TEXT NOT NULL,
                concept_summary TEXT NOT NULL DEFAULT '',
                bloom_level VARCHAR(24) NOT NULL DEFAULT 'understand',
                proficiency DOUBLE PRECISION NOT NULL DEFAULT 0.4,
                stability DOUBLE PRECISION NOT NULL DEFAULT 1.0,
                embedding vector({EMBED_DIM}) NOT NULL,
                updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
                CONSTRAINT uq_rag_learner_concept_slot UNIQUE (user_id, skill_id)
            )
            """
        )
        op.execute(
            "CREATE INDEX IF NOT EXISTS ix_rag_lcv_user ON rag.learner_concept_vectors (user_id, course_id)"
        )
        op.execute(
            "CREATE INDEX IF NOT EXISTS ix_rag_lcv_embedding_hnsw "
            "ON rag.learner_concept_vectors USING hnsw (embedding vector_cosine_ops)"
        )
    else:
        op.execute(
            """
            CREATE TABLE IF NOT EXISTS learner_concept_vectors (
                id TEXT PRIMARY KEY,
                user_id TEXT NOT NULL,
                course_id TEXT NOT NULL,
                course_title TEXT,
                skill_id TEXT NOT NULL,
                skill_key TEXT NOT NULL,
                concept_title TEXT NOT NULL,
                concept_summary TEXT NOT NULL DEFAULT '',
                bloom_level TEXT NOT NULL DEFAULT 'understand',
                proficiency DOUBLE PRECISION NOT NULL DEFAULT 0.4,
                stability DOUBLE PRECISION NOT NULL DEFAULT 1.0,
                embedding_json TEXT NOT NULL,
                updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
                UNIQUE (user_id, skill_id)
            )
            """
        )


def downgrade() -> None:
    bind = op.get_bind()
    if bind.dialect.name == "postgresql":
        op.execute("DROP TABLE IF EXISTS rag.learner_concept_vectors")
    else:
        op.execute("DROP TABLE IF EXISTS learner_concept_vectors")
