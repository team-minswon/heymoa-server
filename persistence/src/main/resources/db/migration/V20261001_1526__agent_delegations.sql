CREATE TABLE agent_delegations
(
  id            VARCHAR(13)                 NOT NULL,
  user_id       VARCHAR(13)                 NOT NULL,
  workspace_id  VARCHAR(13)                 NOT NULL,
  name          VARCHAR(50)                 NOT NULL,
  last_used_at  TIMESTAMP(6) WITH TIME ZONE,
  expires_at    TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  revoked_at    TIMESTAMP(6) WITH TIME ZONE,
  revoke_reason VARCHAR(20),
  created_at    TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  updated_at    TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  CONSTRAINT pk_agent_delegations PRIMARY KEY (id),
  CONSTRAINT fk_agent_delegations_user FOREIGN KEY (user_id) REFERENCES users (id),
  CONSTRAINT fk_agent_delegations_workspace FOREIGN KEY (workspace_id) REFERENCES workspaces (id),
  CONSTRAINT ck_agent_delegations_revoked CHECK ((revoked_at IS NULL) = (revoke_reason IS NULL))
);

CREATE INDEX idx_agent_delegations_user_id ON agent_delegations (user_id);
CREATE INDEX idx_agent_delegations_workspace_user ON agent_delegations (workspace_id, user_id);

CREATE TABLE agent_credentials
(
  id            VARCHAR(13)                 NOT NULL,
  delegation_id VARCHAR(13)                 NOT NULL,
  kind          VARCHAR(20)                 NOT NULL,
  token_digest  VARCHAR(64)                 NOT NULL,
  token_hint    VARCHAR(16)                 NOT NULL,
  created_at    TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  updated_at    TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  CONSTRAINT pk_agent_credentials PRIMARY KEY (id),
  CONSTRAINT uq_agent_credentials_token_digest UNIQUE (token_digest),
  CONSTRAINT fk_agent_credentials_delegation FOREIGN KEY (delegation_id) REFERENCES agent_delegations (id)
);

CREATE INDEX idx_agent_credentials_delegation_id ON agent_credentials (delegation_id);
