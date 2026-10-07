CREATE TABLE workspaces
(
  id          VARCHAR(13)                 NOT NULL,
  name        VARCHAR(100)                NOT NULL,
  description VARCHAR(1000),
  created_at  TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  updated_at  TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  CONSTRAINT pk_workspaces PRIMARY KEY (id)
);

CREATE TABLE projects
(
  id           VARCHAR(13)                 NOT NULL,
  workspace_id VARCHAR(13)                 NOT NULL,
  name         VARCHAR(100)                NOT NULL,
  description  VARCHAR(1000),
  created_at   TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  updated_at   TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  CONSTRAINT pk_projects PRIMARY KEY (id),
  CONSTRAINT fk_projects_workspace FOREIGN KEY (workspace_id) REFERENCES workspaces (id)
);

CREATE INDEX idx_projects_workspace_created
  ON projects (workspace_id, created_at DESC, id DESC);

CREATE TABLE users
(
  id                   VARCHAR(13)                 NOT NULL,
  name                 VARCHAR(255)                NOT NULL,
  email                VARCHAR(255)                NOT NULL,
  image                VARCHAR(255),
  default_workspace_id VARCHAR(13)                 NOT NULL,
  created_at           TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  updated_at           TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  CONSTRAINT pk_users PRIMARY KEY (id),
  CONSTRAINT uk_users_email UNIQUE (email),
  CONSTRAINT fk_users_default_workspace FOREIGN KEY (default_workspace_id) REFERENCES workspaces (id)
);

CREATE TABLE workspace_members
(
  id           VARCHAR(13)                 NOT NULL,
  workspace_id VARCHAR(13)                 NOT NULL,
  user_id      VARCHAR(13)                 NOT NULL,
  role         VARCHAR(20)                 NOT NULL,
  created_at   TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  updated_at   TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  CONSTRAINT pk_workspace_members PRIMARY KEY (id),
  CONSTRAINT uk_workspace_members_workspace_user UNIQUE (workspace_id, user_id),
  CONSTRAINT ck_workspace_members_role CHECK (role IN ('ADMIN', 'MEMBER')),
  CONSTRAINT fk_workspace_members_workspace FOREIGN KEY (workspace_id) REFERENCES workspaces (id),
  CONSTRAINT fk_workspace_members_user FOREIGN KEY (user_id) REFERENCES users (id)
);

CREATE TABLE accounts
(
  id         VARCHAR(13)                 NOT NULL,
  user_id    VARCHAR(13)                 NOT NULL,
  provider   VARCHAR(255)                NOT NULL,
  account_id VARCHAR(255)                NOT NULL,
  created_at TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  updated_at TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  CONSTRAINT pk_accounts PRIMARY KEY (id),
  CONSTRAINT uk_accounts_provider_account_id UNIQUE (provider, account_id),
  CONSTRAINT fk_accounts_user FOREIGN KEY (user_id) REFERENCES users (id)
);

CREATE TABLE sessions
(
  id         VARCHAR(13)                 NOT NULL,
  user_id    VARCHAR(13)                 NOT NULL,
  token      VARCHAR(255)                NOT NULL,
  expires_at TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  revoked_at TIMESTAMP(6) WITH TIME ZONE,
  ip_address VARCHAR(255),
  user_agent VARCHAR(255),
  created_at TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  updated_at TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  CONSTRAINT pk_sessions PRIMARY KEY (id),
  CONSTRAINT uk_sessions_token UNIQUE (token),
  CONSTRAINT fk_sessions_user FOREIGN KEY (user_id) REFERENCES users (id)
);

CREATE TABLE notes
(
  id         VARCHAR(13)                 NOT NULL,
  project_id VARCHAR(13)                 NOT NULL,
  title      VARCHAR(200)                NOT NULL,
  created_at TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  updated_at TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  CONSTRAINT pk_notes PRIMARY KEY (id),
  CONSTRAINT fk_notes_project FOREIGN KEY (project_id) REFERENCES projects (id)
);

CREATE INDEX idx_notes_project_created
  ON notes (project_id, created_at DESC, id DESC);

CREATE TABLE transcription_sessions
(
  id                VARCHAR(13)                 NOT NULL,
  note_id           VARCHAR(13)                 NOT NULL,
  status            VARCHAR(20)                 NOT NULL,
  ready_expires_at  TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  started_at        TIMESTAMP(6) WITH TIME ZONE,
  ended_at          TIMESTAMP(6) WITH TIME ZONE,
  end_reason        VARCHAR(30),
  created_at        TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  updated_at        TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  CONSTRAINT pk_transcription_sessions PRIMARY KEY (id),
  CONSTRAINT fk_transcription_sessions_note FOREIGN KEY (note_id) REFERENCES notes (id),
  CONSTRAINT ck_transcription_sessions_status CHECK (status IN ('READY', 'ACTIVE', 'COMPLETED', 'INTERRUPTED')),
  CONSTRAINT ck_transcription_sessions_end_reason CHECK (
    end_reason IS NULL OR end_reason IN (
                                         'READY_TIMEOUT', 'CLIENT_DISCONNECTED', 'CLIENT_PROTOCOL_ERROR',
                                         'OPENAI_ERROR', 'INTERNAL_ERROR'
      )
    )
);

CREATE INDEX idx_transcription_sessions_note_started
  ON transcription_sessions (note_id, started_at ASC NULLS FIRST, id ASC);

CREATE UNIQUE INDEX uk_transcription_sessions_note_open
  ON transcription_sessions (note_id)
  WHERE status IN ('READY', 'ACTIVE');

CREATE TABLE transcript_segments
(
  id                       VARCHAR(13)                 NOT NULL,
  transcription_session_id VARCHAR(13)                 NOT NULL,
  sequence                 BIGINT                      NOT NULL,
  text                     TEXT                        NOT NULL,
  started_at_ms            BIGINT                      NOT NULL,
  ended_at_ms              BIGINT                      NOT NULL,
  created_at               TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  updated_at               TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  CONSTRAINT pk_transcript_segments PRIMARY KEY (id),
  CONSTRAINT uk_transcript_segments_session_sequence UNIQUE (transcription_session_id, sequence),
  CONSTRAINT ck_transcript_segments_sequence CHECK (sequence > 0),
  CONSTRAINT ck_transcript_segments_started_at CHECK (started_at_ms >= 0),
  CONSTRAINT ck_transcript_segments_ended_at CHECK (ended_at_ms >= 0),
  CONSTRAINT ck_transcript_segments_range CHECK (ended_at_ms >= started_at_ms),
  CONSTRAINT fk_transcript_segments_session FOREIGN KEY (transcription_session_id)
    REFERENCES transcription_sessions (id)
);
