CREATE TABLE desktop_auth_flows (
    id VARCHAR(13) PRIMARY KEY,
    ticket_hash VARCHAR(64) NOT NULL UNIQUE,
    state VARCHAR(128) NOT NULL,
    code_challenge VARCHAR(43),
    workspace_id VARCHAR(13),
    provider VARCHAR(32),
    user_id VARCHAR(13),
    expires_at TIMESTAMPTZ NOT NULL,
    phase VARCHAR(32) NOT NULL,
    code_hash VARCHAR(64) UNIQUE,
    provider_state_hash VARCHAR(64) UNIQUE,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL
);
CREATE INDEX idx_desktop_auth_flows_expiry ON desktop_auth_flows(expires_at);
