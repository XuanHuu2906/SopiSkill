-- Phase 12A: Inspectable Multi-Layer Learner Memory (L2/L3) & Tutor Visuals / Capabilities
-- Purely additive migration in `core` schema owned exclusively by `core-api`.

CREATE TABLE IF NOT EXISTS core.learner_memory_notes (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL REFERENCES core.users(id) ON DELETE CASCADE,
    course_id UUID NULL REFERENCES core.courses(id) ON DELETE SET NULL,
    layer VARCHAR(24) NOT NULL,
    origin VARCHAR(24) NOT NULL,
    content VARCHAR(280) NOT NULL,
    confidence DOUBLE PRECISION NOT NULL DEFAULT 0.80,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    user_locked BOOLEAN NOT NULL DEFAULT FALSE,
    evidence_ref JSONB NOT NULL DEFAULT '{}'::jsonb,
    dedupe_key VARCHAR(128) NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS idx_learner_memory_user_enabled
    ON core.learner_memory_notes (user_id, enabled, updated_at DESC);

CREATE UNIQUE INDEX IF NOT EXISTS uq_learner_memory_user_dedupe
    ON core.learner_memory_notes (user_id, dedupe_key)
    WHERE dedupe_key IS NOT NULL;

ALTER TABLE core.tutor_messages
    ADD COLUMN IF NOT EXISTS visuals_json JSONB NOT NULL DEFAULT '[]'::jsonb,
    ADD COLUMN IF NOT EXISTS capabilities_json JSONB NOT NULL DEFAULT '[]'::jsonb;
