ALTER TABLE project_task_revisions
    ADD COLUMN approval_version BIGINT;

UPDATE project_task_revisions r
   SET approval_version = a.approval_version
  FROM meeting_approvals a
 WHERE a.id = r.approval_id;
