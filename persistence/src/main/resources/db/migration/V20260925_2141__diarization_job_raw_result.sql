ALTER TABLE diarization_jobs
  ADD COLUMN raw_result        JSONB,
  ADD COLUMN raw_result_origin TEXT,
  ADD COLUMN raw_result_at     TIMESTAMP(6) WITH TIME ZONE,
  ADD CONSTRAINT ck_diarization_jobs_raw_result_origin
    CHECK (raw_result_origin IS NULL OR raw_result_origin IN ('webhook', 'poll', 'shadow-rerun'));
