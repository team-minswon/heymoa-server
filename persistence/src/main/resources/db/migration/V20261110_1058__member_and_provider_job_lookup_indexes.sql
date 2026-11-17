SET LOCAL lock_timeout = '5s';

CREATE INDEX idx_workspace_members_user_created ON workspace_members (user_id, created_at, id);
CREATE INDEX idx_diarization_jobs_provider_job ON diarization_jobs (provider_job_id) WHERE provider_job_id IS NOT NULL;
