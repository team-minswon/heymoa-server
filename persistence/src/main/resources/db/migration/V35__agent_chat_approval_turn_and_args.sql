ALTER TABLE agent_chat_approvals
  ADD COLUMN turn_id VARCHAR(13),
  ADD CONSTRAINT fk_agent_chat_approvals_turn
    FOREIGN KEY (turn_id) REFERENCES agent_chat_turns (id) ON DELETE CASCADE;

CREATE INDEX ix_agent_chat_approvals_turn ON agent_chat_approvals (turn_id);

ALTER TABLE agent_chat_approvals
  ADD COLUMN args JSONB;
