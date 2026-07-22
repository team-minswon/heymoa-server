CREATE TABLE agent_chats
(
  id         VARCHAR(13)                 NOT NULL,
  user_id    VARCHAR(13)                 NOT NULL,
  note_id    VARCHAR(13),
  title      VARCHAR(200)                NOT NULL,
  created_at TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  updated_at TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  CONSTRAINT pk_agent_chats PRIMARY KEY (id),
  CONSTRAINT fk_agent_chats_user FOREIGN KEY (user_id) REFERENCES users (id),
  CONSTRAINT fk_agent_chats_note FOREIGN KEY (note_id) REFERENCES notes (id)
);

CREATE INDEX idx_agent_chats_user_id ON agent_chats (user_id);

CREATE TABLE agent_chat_messages
(
  id         VARCHAR(13)                 NOT NULL,
  chat_id    VARCHAR(13)                 NOT NULL,
  role       VARCHAR(20)                 NOT NULL,
  content    TEXT                        NOT NULL,
  created_at TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  updated_at TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  CONSTRAINT pk_agent_chat_messages PRIMARY KEY (id),
  CONSTRAINT fk_agent_chat_messages_chat FOREIGN KEY (chat_id) REFERENCES agent_chats (id)
);

CREATE INDEX idx_agent_chat_messages_chat_id ON agent_chat_messages (chat_id, created_at);
