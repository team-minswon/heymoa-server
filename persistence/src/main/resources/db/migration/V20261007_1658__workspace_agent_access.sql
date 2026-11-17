ALTER TABLE workspaces
  ADD COLUMN agent_access_allowed BOOLEAN NOT NULL DEFAULT TRUE;

ALTER TABLE agent_delegations
  ALTER COLUMN revoke_reason TYPE VARCHAR(32);
