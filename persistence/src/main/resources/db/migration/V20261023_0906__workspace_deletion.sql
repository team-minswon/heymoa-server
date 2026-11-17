ALTER TABLE workspaces
  ADD COLUMN status         VARCHAR(10) NOT NULL DEFAULT 'ACTIVE',
  ADD COLUMN deleting_since TIMESTAMP(6) WITH TIME ZONE,
  ADD CONSTRAINT ck_workspaces_status CHECK (status IN ('ACTIVE', 'DELETING')),
  ADD CONSTRAINT ck_workspaces_deleting_since CHECK ((status = 'DELETING') = (deleting_since IS NOT NULL));

CREATE INDEX idx_workspaces_deleting ON workspaces (deleting_since) WHERE status = 'DELETING';

ALTER TABLE workspace_members
  DROP CONSTRAINT fk_workspace_members_workspace,
  ADD CONSTRAINT fk_workspace_members_workspace FOREIGN KEY (workspace_id) REFERENCES workspaces (id) ON DELETE CASCADE;

ALTER TABLE workspace_invitations
  DROP CONSTRAINT fk_workspace_invitations_workspace,
  ADD CONSTRAINT fk_workspace_invitations_workspace
    FOREIGN KEY (workspace_id) REFERENCES workspaces (id) ON DELETE CASCADE;

CREATE INDEX idx_agent_chats_workspace_id ON agent_chats (workspace_id);
