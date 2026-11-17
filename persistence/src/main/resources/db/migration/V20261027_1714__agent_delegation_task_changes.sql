SET LOCAL lock_timeout = '5s';

ALTER TABLE agent_delegations ADD COLUMN allows_task_changes BOOLEAN NOT NULL DEFAULT FALSE;

UPDATE oauth2_registered_client SET scopes = 'mcp:read,mcp:write' WHERE scopes = 'mcp:read';
