-- Phase 11A: Neuro-Symbolic ITS — Block Telemetry, Learner Mistakes, Beta-Binomial Proficiency & FSRS-6 DSR
-- Purely additive migration in `core` schema owned exclusively by `core-api`.

CREATE TABLE IF NOT EXISTS core.block_check_events (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL REFERENCES core.users(id) ON DELETE CASCADE,
    course_id UUID NOT NULL REFERENCES core.courses(id) ON DELETE CASCADE,
    lesson_id UUID NOT NULL REFERENCES core.lessons(id) ON DELETE CASCADE,
    content_version INTEGER NOT NULL DEFAULT 1,
    block_index INTEGER NOT NULL,
    block_type VARCHAR(24) NOT NULL,
    attempt_no INTEGER NOT NULL DEFAULT 1,
    correct BOOLEAN NOT NULL DEFAULT FALSE,
    solution_revealed BOOLEAN NOT NULL DEFAULT FALSE,
    duration_ms INTEGER,
    misconception_code VARCHAR(64),
    answer_json JSONB,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS ix_core_block_checks_lookup
    ON core.block_check_events (user_id, lesson_id, content_version, block_index, created_at ASC);

CREATE TABLE IF NOT EXISTS core.learner_mistakes (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL REFERENCES core.users(id) ON DELETE CASCADE,
    course_id UUID NOT NULL REFERENCES core.courses(id) ON DELETE CASCADE,
    lesson_id UUID NOT NULL REFERENCES core.lessons(id) ON DELETE CASCADE,
    skill_id UUID REFERENCES core.skills(id) ON DELETE SET NULL,
    block_index INTEGER NOT NULL,
    content_version INTEGER NOT NULL DEFAULT 1,
    block_type VARCHAR(24) NOT NULL,
    misconception_code VARCHAR(64),
    misconception_note TEXT,
    wrong_answer_json JSONB,
    error_count INTEGER NOT NULL DEFAULT 1,
    consecutive_correct INTEGER NOT NULL DEFAULT 0,
    status VARCHAR(24) NOT NULL DEFAULT 'open',
    last_seen_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    resolved_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_core_learner_mistakes_slot UNIQUE (user_id, lesson_id, content_version, block_index)
);

CREATE INDEX IF NOT EXISTS ix_core_learner_mistakes_user_status
    ON core.learner_mistakes (user_id, status, last_seen_at DESC);

CREATE INDEX IF NOT EXISTS ix_core_learner_mistakes_course
    ON core.learner_mistakes (user_id, course_id, status);

ALTER TABLE core.lesson_attempts
    ADD COLUMN IF NOT EXISTS duration_ms INTEGER,
    ADD COLUMN IF NOT EXISTS effective_score DOUBLE PRECISION,
    ADD COLUMN IF NOT EXISTS telemetry_json JSONB NOT NULL DEFAULT '{}'::jsonb;

ALTER TABLE core.skills
    ADD COLUMN IF NOT EXISTS description TEXT NOT NULL DEFAULT '',
    ADD COLUMN IF NOT EXISTS order_index INTEGER NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS transferred_from_skill_id UUID REFERENCES core.skills(id) ON DELETE SET NULL,
    ADD COLUMN IF NOT EXISTS transfer_similarity DOUBLE PRECISION;

ALTER TABLE core.skill_mastery
    ADD COLUMN IF NOT EXISTS alpha DOUBLE PRECISION NOT NULL DEFAULT 1.0,
    ADD COLUMN IF NOT EXISTS beta DOUBLE PRECISION NOT NULL DEFAULT 1.5,
    ADD COLUMN IF NOT EXISTS effective_evidence DOUBLE PRECISION NOT NULL DEFAULT 0.0,
    ADD COLUMN IF NOT EXISTS stability DOUBLE PRECISION NOT NULL DEFAULT 1.0,
    ADD COLUMN IF NOT EXISTS difficulty DOUBLE PRECISION NOT NULL DEFAULT 5.0,
    ADD COLUMN IF NOT EXISTS last_review_at TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS olm_state VARCHAR(24) NOT NULL DEFAULT 'unseen';

ALTER TABLE core.review_cards
    ADD COLUMN IF NOT EXISTS skill_id UUID REFERENCES core.skills(id) ON DELETE SET NULL,
    ADD COLUMN IF NOT EXISTS card_kind VARCHAR(24) NOT NULL DEFAULT 'lesson_recall',
    ADD COLUMN IF NOT EXISTS target_block_index INTEGER,
    ADD COLUMN IF NOT EXISTS lapses INTEGER NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS reps INTEGER NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS elapsed_days DOUBLE PRECISION NOT NULL DEFAULT 0.0,
    ADD COLUMN IF NOT EXISTS scheduled_days DOUBLE PRECISION NOT NULL DEFAULT 1.0;
