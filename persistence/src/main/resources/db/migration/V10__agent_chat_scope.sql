DELETE FROM agent_chat_messages
 WHERE chat_id IN (SELECT id FROM agent_chats WHERE note_id IS NULL);
DELETE FROM agent_chats WHERE note_id IS NULL;

ALTER TABLE agent_chats
  ADD COLUMN scope        VARCHAR(20),
  ADD COLUMN workspace_id VARCHAR(13),
  ADD COLUMN active       BOOLEAN;

UPDATE agent_chats
   SET scope = 'NOTE',
       workspace_id = p.workspace_id
  FROM notes n
  JOIN projects p ON p.id = n.project_id
 WHERE agent_chats.note_id = n.id;

UPDATE agent_chats c
   SET active = (c.id = (
     SELECT c2.id FROM agent_chats c2
      WHERE c2.user_id = c.user_id AND c2.note_id = c.note_id
      ORDER BY c2.created_at DESC, c2.id DESC
      LIMIT 1
   ));

ALTER TABLE agent_chats
  ALTER COLUMN scope SET NOT NULL,
  ALTER COLUMN workspace_id SET NOT NULL,
  ALTER COLUMN active SET NOT NULL;

ALTER TABLE agent_chats
  ADD CONSTRAINT fk_agent_chats_workspace FOREIGN KEY (workspace_id) REFERENCES workspaces (id);

CREATE UNIQUE INDEX uq_agent_chats_active_workspace
  ON agent_chats (user_id, workspace_id)
  WHERE active AND scope = 'WORKSPACE';
CREATE UNIQUE INDEX uq_agent_chats_active_note
  ON agent_chats (user_id, note_id)
  WHERE active AND scope = 'NOTE';
