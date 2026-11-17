ALTER TABLE diarization_jobs DROP CONSTRAINT ck_diarization_jobs_stage;
ALTER TABLE diarization_jobs ADD CONSTRAINT ck_diarization_jobs_stage
    CHECK (stage IN ('READY', 'ASSEMBLING', 'SUBMITTING', 'SUBMITTED', 'AWAITING_REVIEW', 'CONFIRMED'));
