CREATE TABLE workspace_invitations
(
  id               VARCHAR(13)                 NOT NULL,
  workspace_id     VARCHAR(13)                 NOT NULL,
  inviter_user_id  VARCHAR(13)                 NOT NULL,
  invitee_email    VARCHAR(320)                NOT NULL,
  role             VARCHAR(20)                 NOT NULL,
  status           VARCHAR(20)                 NOT NULL,
  token_digest     VARCHAR(64)                 NOT NULL,
  token_version    INTEGER                     NOT NULL,
  expires_at       TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  resolved_at      TIMESTAMP(6) WITH TIME ZONE,
  created_at       TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  updated_at       TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  CONSTRAINT pk_workspace_invitations PRIMARY KEY (id),
  CONSTRAINT fk_workspace_invitations_workspace
    FOREIGN KEY (workspace_id) REFERENCES workspaces (id),
  CONSTRAINT fk_workspace_invitations_inviter
    FOREIGN KEY (inviter_user_id) REFERENCES users (id),
  CONSTRAINT uk_workspace_invitations_token_digest UNIQUE (token_digest),
  CONSTRAINT ck_workspace_invitations_role CHECK (role IN ('ADMIN', 'MEMBER')),
  CONSTRAINT ck_workspace_invitations_status
    CHECK (status IN ('PENDING', 'ACCEPTED', 'REJECTED', 'CANCELED', 'EXPIRED')),
  CONSTRAINT ck_workspace_invitations_token_version CHECK (token_version >= 1),
  CONSTRAINT ck_workspace_invitations_resolution
    CHECK (
      (status = 'PENDING' AND resolved_at IS NULL) OR
      (status <> 'PENDING' AND resolved_at IS NOT NULL)
    )
);

CREATE UNIQUE INDEX uk_workspace_invitations_pending_workspace_email
  ON workspace_invitations (workspace_id, invitee_email)
  WHERE status = 'PENDING';

CREATE INDEX idx_workspace_invitations_workspace_created
  ON workspace_invitations (workspace_id, created_at DESC);

CREATE TABLE signup_tickets
(
  id                   VARCHAR(13)                 NOT NULL,
  provider             VARCHAR(20)                 NOT NULL,
  provider_account_id  VARCHAR(255)                NOT NULL,
  email                VARCHAR(320)                NOT NULL,
  name                 VARCHAR(100)                NOT NULL,
  image                VARCHAR(2048),
  invitation_id        VARCHAR(13),
  token_digest         VARCHAR(64)                 NOT NULL,
  token_version        INTEGER                     NOT NULL,
  expires_at           TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  consumed_at          TIMESTAMP(6) WITH TIME ZONE,
  created_at           TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  updated_at           TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  CONSTRAINT pk_signup_tickets PRIMARY KEY (id),
  CONSTRAINT fk_signup_tickets_invitation
    FOREIGN KEY (invitation_id) REFERENCES workspace_invitations (id),
  CONSTRAINT uk_signup_tickets_token_digest UNIQUE (token_digest),
  CONSTRAINT uk_signup_tickets_provider_account UNIQUE (provider, provider_account_id),
  CONSTRAINT ck_signup_tickets_provider CHECK (provider IN ('GOOGLE')),
  CONSTRAINT ck_signup_tickets_token_version CHECK (token_version >= 1)
);

UPDATE users
SET email = lower(btrim(email));

ALTER TABLE users
  ADD CONSTRAINT ck_users_email_normalized
    CHECK (email = lower(btrim(email)));

ALTER TABLE users
  ALTER COLUMN image TYPE VARCHAR(2048);
