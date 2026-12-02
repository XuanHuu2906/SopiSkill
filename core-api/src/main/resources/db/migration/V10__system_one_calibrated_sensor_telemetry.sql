-- Phase 11F: System-1 Jev calibrated sensor telemetry on open-ended & block checks
-- Purely additive migration in `core` schema owned exclusively by `core-api`.

ALTER TABLE core.short_answer_grades
    ADD COLUMN IF NOT EXISTS calibrated_score DOUBLE PRECISION,
    ADD COLUMN IF NOT EXISTS sensor_confidence DOUBLE PRECISION,
    ADD COLUMN IF NOT EXISTS contradiction_prob DOUBLE PRECISION,
    ADD COLUMN IF NOT EXISTS misconception_code VARCHAR(64),
    ADD COLUMN IF NOT EXISTS key_point_checks JSONB NOT NULL DEFAULT '[]'::jsonb,
    ADD COLUMN IF NOT EXISTS escalated_to_llm BOOLEAN NOT NULL DEFAULT FALSE;

ALTER TABLE core.block_check_events
    ADD COLUMN IF NOT EXISTS calibrated_score DOUBLE PRECISION,
    ADD COLUMN IF NOT EXISTS sensor_confidence DOUBLE PRECISION,
    ADD COLUMN IF NOT EXISTS grader VARCHAR(32);
