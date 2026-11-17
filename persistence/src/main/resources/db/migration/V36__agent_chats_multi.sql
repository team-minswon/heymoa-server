DROP INDEX uq_agent_chats_active;
ALTER TABLE agent_chats DROP COLUMN active;

CREATE INDEX idx_agent_chats_user_workspace_updated
  ON agent_chats (user_id, workspace_id, updated_at DESC);
