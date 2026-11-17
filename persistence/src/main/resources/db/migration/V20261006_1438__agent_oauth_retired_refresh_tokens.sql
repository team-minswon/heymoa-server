CREATE TABLE agent_oauth_retired_refresh_tokens
(
  token_digest     VARCHAR(100)                NOT NULL,
  authorization_id VARCHAR(100)                NOT NULL,
  retired_at       TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  expires_at       TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  CONSTRAINT pk_agent_oauth_retired_refresh_tokens PRIMARY KEY (token_digest)
);

CREATE INDEX idx_agent_oauth_retired_refresh_tokens_expires_at ON agent_oauth_retired_refresh_tokens (expires_at);

CREATE INDEX idx_oauth2_authorization_refresh_token_value ON oauth2_authorization (refresh_token_value);
