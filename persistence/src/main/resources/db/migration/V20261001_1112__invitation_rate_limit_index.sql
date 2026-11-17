SET LOCAL lock_timeout = '5s';

CREATE INDEX idx_workspace_invitations_inviter_created
    ON workspace_invitations (inviter_user_id, created_at);
CREATE INDEX idx_workspace_invitations_email_created
    ON workspace_invitations (invitee_email, created_at);
