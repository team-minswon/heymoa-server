SET LOCAL lock_timeout = '5s';

ALTER TABLE project_task_revisions ADD COLUMN delegation_id VARCHAR(13);
