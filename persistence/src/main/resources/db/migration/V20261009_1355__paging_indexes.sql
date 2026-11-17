CREATE INDEX idx_agent_chats_user_workspace_updated_id
  ON agent_chats (user_id, workspace_id, updated_at DESC, id DESC);
DROP INDEX idx_agent_chats_user_workspace_updated;

CREATE INDEX idx_workspace_guests_workspace_name
  ON workspace_guests (workspace_id, display_name, id);
DROP INDEX idx_workspace_guests_workspace;
