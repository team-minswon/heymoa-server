ALTER TABLE meeting_review_item_decisions
  ADD COLUMN expected_task_revision BIGINT,
  ADD COLUMN task_status VARCHAR(16),
  ADD COLUMN task_assignee_given BOOLEAN,
  ADD COLUMN assignee_type VARCHAR(16),
  ADD COLUMN assignee_id VARCHAR(13),
  ADD COLUMN assignee_label VARCHAR(8),
  ADD COLUMN task_due_given BOOLEAN,
  ADD COLUMN task_due_date DATE;
