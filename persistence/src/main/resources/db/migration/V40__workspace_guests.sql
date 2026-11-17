CREATE TABLE workspace_guests
(
  id           VARCHAR(13)                 NOT NULL,
  workspace_id VARCHAR(13)                 NOT NULL,
  display_name VARCHAR(100)                NOT NULL,
  created_at   TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  updated_at   TIMESTAMP(6) WITH TIME ZONE NOT NULL,

  CONSTRAINT pk_workspace_guests PRIMARY KEY (id),
  CONSTRAINT fk_workspace_guests_workspace FOREIGN KEY (workspace_id) REFERENCES workspaces (id) ON DELETE CASCADE
);

CREATE INDEX idx_workspace_guests_workspace ON workspace_guests (workspace_id);

ALTER TABLE note_participants
  ALTER COLUMN user_id DROP NOT NULL;

ALTER TABLE note_participants
  ADD COLUMN guest_id VARCHAR(13);

ALTER TABLE note_participants
  ADD CONSTRAINT fk_note_participants_guest
    FOREIGN KEY (guest_id) REFERENCES workspace_guests (id) ON DELETE CASCADE;

ALTER TABLE note_participants
  ADD CONSTRAINT ck_note_participants_identity
    CHECK ((user_id IS NOT NULL) <> (guest_id IS NOT NULL));

ALTER TABLE note_participants
  ADD CONSTRAINT uk_note_participants_note_guest UNIQUE (note_id, guest_id);

CREATE INDEX idx_note_participants_guest ON note_participants (guest_id);
