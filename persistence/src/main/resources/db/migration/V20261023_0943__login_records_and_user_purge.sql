CREATE TABLE login_records
(
  id           BIGINT GENERATED ALWAYS AS IDENTITY,
  user_id      VARCHAR(13)                 NOT NULL,
  logged_in_at TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  CONSTRAINT pk_login_records PRIMARY KEY (id),
  CONSTRAINT fk_login_records_user FOREIGN KEY (user_id) REFERENCES users (id)
);

CREATE INDEX idx_login_records_logged_in_at ON login_records (logged_in_at);
CREATE INDEX idx_login_records_user_id ON login_records (user_id);

ALTER TABLE users
  ADD COLUMN data_purged_at TIMESTAMP(6) WITH TIME ZONE;

CREATE INDEX idx_users_deleted_at ON users (deleted_at) WHERE deleted_at IS NOT NULL;
