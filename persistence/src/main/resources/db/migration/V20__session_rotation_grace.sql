ALTER TABLE sessions
  ADD COLUMN previous_token            VARCHAR(255),
  ADD COLUMN previous_token_expires_at TIMESTAMP(6) WITH TIME ZONE;

CREATE UNIQUE INDEX uk_sessions_previous_token
  ON sessions (previous_token);
