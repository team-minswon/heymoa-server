DROP TABLE note_shared_chat_messages;
DROP TABLE note_shared_chats;

DELETE FROM agent_chat_approvals;
DELETE FROM agent_chat_messages;
DELETE FROM agent_chats;

DROP INDEX uq_agent_chats_active_note;
DROP INDEX uq_agent_chats_active_workspace;
DROP INDEX idx_agent_chats_note_id;

ALTER TABLE agent_chats
  DROP CONSTRAINT fk_agent_chats_note,
  DROP COLUMN note_id,
  DROP COLUMN scope;

CREATE UNIQUE INDEX uq_agent_chats_active
  ON agent_chats (user_id, workspace_id)
  WHERE active;

DROP INDEX idx_agent_chat_approvals_note_id;
ALTER TABLE agent_chat_approvals
  DROP CONSTRAINT fk_agent_chat_approvals_note,
  DROP COLUMN note_id,
  ADD CONSTRAINT fk_agent_chat_approvals_chat
    FOREIGN KEY (chat_id) REFERENCES agent_chats (id) ON DELETE CASCADE;

ALTER TABLE agent_chat_messages
  ADD COLUMN scope JSONB,
  ADD COLUMN refs  JSONB;
