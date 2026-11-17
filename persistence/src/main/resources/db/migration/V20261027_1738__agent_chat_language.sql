ALTER TABLE agent_chats ADD COLUMN language VARCHAR(2) DEFAULT 'ko' CHECK (language IN ('ko', 'en'));
