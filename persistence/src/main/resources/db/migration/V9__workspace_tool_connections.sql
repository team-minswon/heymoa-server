DROP TABLE tool_connections;

CREATE TABLE tool_connections
(
  id                      VARCHAR(13)                 NOT NULL,
  workspace_id            VARCHAR(13)                 NOT NULL,
  provider                VARCHAR(20)                 NOT NULL,
  connected_by_user_id    VARCHAR(13)                 NOT NULL,
  encrypted_access_token  TEXT                        NOT NULL,
  encrypted_refresh_token TEXT,
  access_token_expires_at TIMESTAMP(6) WITH TIME ZONE,
  scope                   VARCHAR(500),
  created_at              TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  updated_at              TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  CONSTRAINT pk_tool_connections PRIMARY KEY (id),
  CONSTRAINT uq_tool_connections_workspace_provider UNIQUE (workspace_id, provider),
  CONSTRAINT fk_tool_connections_workspace FOREIGN KEY (workspace_id) REFERENCES workspaces (id),
  CONSTRAINT fk_tool_connections_connected_by_user FOREIGN KEY (connected_by_user_id) REFERENCES users (id)
);

CREATE INDEX idx_tool_connections_workspace_id ON tool_connections (workspace_id);
