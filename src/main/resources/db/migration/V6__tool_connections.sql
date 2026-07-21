CREATE TABLE tool_connections
(
  id                      VARCHAR(13)                 NOT NULL,
  user_id                 VARCHAR(13)                 NOT NULL,
  provider                VARCHAR(20)                 NOT NULL,
  encrypted_access_token  TEXT                        NOT NULL,
  encrypted_refresh_token TEXT,
  access_token_expires_at TIMESTAMP(6) WITH TIME ZONE,
  scope                   VARCHAR(500),
  created_at              TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  updated_at              TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  CONSTRAINT pk_tool_connections PRIMARY KEY (id),
  CONSTRAINT uq_tool_connections_user_provider UNIQUE (user_id, provider),
  CONSTRAINT fk_tool_connections_user FOREIGN KEY (user_id) REFERENCES users (id)
);

CREATE INDEX idx_tool_connections_user_id ON tool_connections (user_id);
