CREATE TABLE workspace_invitations
(
  id              VARCHAR(13)                 NOT NULL,
  workspace_id    VARCHAR(13)                 NOT NULL,
  inviter_user_id VARCHAR(13)                 NOT NULL,
  invitee_user_id VARCHAR(13)                 NOT NULL,
  role            VARCHAR(20)                 NOT NULL,
  status          VARCHAR(20)                 NOT NULL,
  created_at      TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  updated_at      TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  CONSTRAINT pk_workspace_invitations PRIMARY KEY (id),
  CONSTRAINT ck_workspace_invitations_role CHECK (role IN ('ADMIN', 'MEMBER')),
  CONSTRAINT ck_workspace_invitations_status CHECK (status IN ('PENDING', 'ACCEPTED', 'DECLINED', 'CANCELED')),
  CONSTRAINT fk_workspace_invitations_workspace FOREIGN KEY (workspace_id) REFERENCES workspaces (id),
  CONSTRAINT fk_workspace_invitations_inviter FOREIGN KEY (inviter_user_id) REFERENCES users (id),
  CONSTRAINT fk_workspace_invitations_invitee FOREIGN KEY (invitee_user_id) REFERENCES users (id)
);

-- 중복 PENDING 초대를 DB 레벨에서 차단 (uk_transcription_sessions_note_open과 같은 partial unique 패턴)
CREATE UNIQUE INDEX uk_workspace_invitations_pending
  ON workspace_invitations (workspace_id, invitee_user_id)
  WHERE status = 'PENDING';

CREATE INDEX idx_workspace_invitations_workspace_status
  ON workspace_invitations (workspace_id, status);

CREATE TABLE notifications
(
  id          VARCHAR(13)                 NOT NULL,
  user_id     VARCHAR(13)                 NOT NULL,
  type        VARCHAR(30)                 NOT NULL,
  resource_id VARCHAR(13)                 NOT NULL,
  read_at     TIMESTAMP(6) WITH TIME ZONE,
  created_at  TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  updated_at  TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  CONSTRAINT pk_notifications PRIMARY KEY (id),
  CONSTRAINT ck_notifications_type CHECK (type IN ('WORKSPACE_INVITATION')),
  CONSTRAINT fk_notifications_user FOREIGN KEY (user_id) REFERENCES users (id)
);

CREATE INDEX idx_notifications_user_created
  ON notifications (user_id, created_at DESC, id DESC);
