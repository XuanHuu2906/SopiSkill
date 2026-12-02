-- Additive migration: persist user-selected section anchors when creating a course from a source document.
ALTER TABLE core.course_sources
    ADD COLUMN IF NOT EXISTS selected_section_anchors JSONB;
