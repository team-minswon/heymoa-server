ALTER TABLE agent_delegations ADD COLUMN credential_kind VARCHAR(20);
UPDATE agent_delegations d SET credential_kind = c.kind FROM agent_credentials c WHERE c.delegation_id = d.id;
ALTER TABLE agent_delegations ALTER COLUMN credential_kind SET NOT NULL;
