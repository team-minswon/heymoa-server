SET LOCAL lock_timeout = '5s';

CREATE INDEX idx_meeting_approvals_project_version ON meeting_approvals (project_id, approval_version);
CREATE INDEX idx_meeting_reviews_approval ON meeting_reviews (approval_id);
CREATE INDEX idx_project_task_revisions_approval ON project_task_revisions (approval_id);
CREATE INDEX idx_meeting_review_items_ended_by_approval ON meeting_review_items (ended_by_approval_id);
