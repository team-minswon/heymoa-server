CREATE TABLE agent_chat_turns
(
  id           VARCHAR(13)                 NOT NULL,
  chat_id      VARCHAR(13)                 NOT NULL,
  status       VARCHAR(20)                 NOT NULL,
  failure_code VARCHAR(40),
  start_seq    BIGINT                      NOT NULL,
  created_at   TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  updated_at   TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  CONSTRAINT pk_agent_chat_turns PRIMARY KEY (id),
  CONSTRAINT fk_agent_chat_turns_chat FOREIGN KEY (chat_id) REFERENCES agent_chats (id) ON DELETE CASCADE
);

CREATE UNIQUE INDEX uq_agent_chat_turns_live
  ON agent_chat_turns (chat_id)
  WHERE status IN ('IN_PROGRESS', 'WAITING_APPROVAL');

CREATE INDEX ix_agent_chat_turns_stale
  ON agent_chat_turns (updated_at)
  WHERE status = 'IN_PROGRESS';

CREATE INDEX ix_agent_chat_turns_chat_created
  ON agent_chat_turns (chat_id, created_at DESC);

ALTER TABLE agent_chats
  ADD COLUMN last_seq BIGINT NOT NULL DEFAULT 0;

ALTER TABLE agent_chat_messages
  ADD COLUMN turn_id VARCHAR(13);

ALTER TABLE agent_chat_messages
  ADD CONSTRAINT fk_agent_chat_messages_turn
    FOREIGN KEY (turn_id) REFERENCES agent_chat_turns (id) ON DELETE SET NULL;
