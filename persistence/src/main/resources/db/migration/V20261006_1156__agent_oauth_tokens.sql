ALTER TABLE agent_credentials
    ALTER COLUMN token_digest DROP NOT NULL,
    ALTER COLUMN token_hint DROP NOT NULL,
    ADD COLUMN oauth_registered_client_id VARCHAR(100),
    ADD COLUMN oauth_authorization_id VARCHAR(100);

ALTER TABLE agent_credentials
    ADD CONSTRAINT ck_agent_credentials_kind_columns CHECK (
        (kind = 'PERSONAL_TOKEN'
            AND token_digest IS NOT NULL AND token_hint IS NOT NULL
            AND oauth_registered_client_id IS NULL AND oauth_authorization_id IS NULL)
        OR (kind = 'OAUTH'
            AND token_digest IS NULL AND token_hint IS NULL
            AND oauth_registered_client_id IS NOT NULL AND oauth_authorization_id IS NOT NULL)
    );

ALTER TABLE agent_credentials
    ADD CONSTRAINT uq_agent_credentials_oauth_authorization_id UNIQUE (oauth_authorization_id);

CREATE INDEX idx_agent_credentials_oauth_registered_client_id ON agent_credentials (oauth_registered_client_id);

ALTER TABLE oauth2_authorization
    ADD COLUMN created_at TIMESTAMP(6) WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL;

CREATE INDEX idx_oauth2_authorization_authorization_code_value ON oauth2_authorization (authorization_code_value);
CREATE INDEX idx_oauth2_authorization_access_token_value ON oauth2_authorization (access_token_value);
