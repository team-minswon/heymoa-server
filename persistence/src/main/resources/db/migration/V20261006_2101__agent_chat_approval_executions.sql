CREATE TABLE agent_chat_approval_executions
(
  approval_id VARCHAR(13)                 NOT NULL,
  item_key    VARCHAR(20)                 NOT NULL,
  status_code INTEGER,
  response    JSONB,
  created_at  TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  updated_at  TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  CONSTRAINT pk_agent_chat_approval_executions PRIMARY KEY (approval_id, item_key),
  CONSTRAINT fk_agent_chat_approval_executions_approval
    FOREIGN KEY (approval_id) REFERENCES agent_chat_approvals (id) ON DELETE CASCADE
);
