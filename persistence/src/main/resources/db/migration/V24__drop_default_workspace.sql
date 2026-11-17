ALTER TABLE users
  DROP CONSTRAINT fk_users_default_workspace;

ALTER TABLE users
  DROP COLUMN default_workspace_id;
