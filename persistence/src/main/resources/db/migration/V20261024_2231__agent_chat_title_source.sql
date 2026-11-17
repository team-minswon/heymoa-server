ALTER TABLE agent_chats ADD COLUMN title_source VARCHAR(16);

UPDATE agent_chats SET title_source = CASE WHEN title = '새 대화' THEN 'DEFAULT' ELSE 'QUESTION' END;

ALTER TABLE agent_chats ALTER COLUMN title_source SET NOT NULL;
ALTER TABLE agent_chats ADD CONSTRAINT ck_agent_chats_title_source
    CHECK (title_source IN ('DEFAULT', 'QUESTION', 'AI', 'USER'));

ALTER TABLE agent_chats ADD COLUMN title_ai_requested_at TIMESTAMPTZ;

UPDATE agent_chats c SET title_ai_requested_at = now()
WHERE EXISTS (SELECT 1 FROM agent_chat_turns t WHERE t.chat_id = c.id AND t.status = 'COMPLETED');
