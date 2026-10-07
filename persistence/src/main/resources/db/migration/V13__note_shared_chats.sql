CREATE TABLE note_shared_chats
(
  id                VARCHAR(13)                 NOT NULL,
  note_id           VARCHAR(13)                 NOT NULL,
  workspace_id      VARCHAR(13)                 NOT NULL,
  locked_by_user_id VARCHAR(13),
  lock_expires_at   TIMESTAMP(6) WITH TIME ZONE,
  created_at        TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  updated_at        TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  CONSTRAINT pk_note_shared_chats PRIMARY KEY (id),
  CONSTRAINT uq_note_shared_chats_note UNIQUE (note_id),
  CONSTRAINT fk_note_shared_chats_note FOREIGN KEY (note_id) REFERENCES notes (id),
  CONSTRAINT fk_note_shared_chats_workspace FOREIGN KEY (workspace_id) REFERENCES workspaces (id),
  CONSTRAINT fk_note_shared_chats_locked_by_user FOREIGN KEY (locked_by_user_id) REFERENCES users (id)
);

CREATE TABLE note_shared_chat_messages
(
  id             VARCHAR(13)                 NOT NULL,
  chat_id        VARCHAR(13)                 NOT NULL,
  author_user_id VARCHAR(13),
  role           VARCHAR(20)                 NOT NULL,
  content        TEXT                        NOT NULL,
  created_at     TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  updated_at     TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  CONSTRAINT pk_note_shared_chat_messages PRIMARY KEY (id),
  CONSTRAINT fk_note_shared_chat_messages_chat FOREIGN KEY (chat_id) REFERENCES note_shared_chats (id),
  CONSTRAINT fk_note_shared_chat_messages_author_user FOREIGN KEY (author_user_id) REFERENCES users (id)
);

CREATE INDEX idx_note_shared_chat_messages_chat_id ON note_shared_chat_messages (chat_id, created_at);
