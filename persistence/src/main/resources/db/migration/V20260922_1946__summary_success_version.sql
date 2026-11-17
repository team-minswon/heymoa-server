ALTER TABLE project_concept_summaries
    ADD COLUMN success_description_revision BIGINT,
    ADD COLUMN success_approval_version BIGINT;
