CREATE TABLE note_participants
(
  id         VARCHAR(13)                 NOT NULL,
  note_id    VARCHAR(13)                 NOT NULL,
  user_id    VARCHAR(13)                 NOT NULL,
  created_at TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  updated_at TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  CONSTRAINT pk_note_participants PRIMARY KEY (id),
  CONSTRAINT uk_note_participants_note_user UNIQUE (note_id, user_id),
  CONSTRAINT fk_note_participants_note FOREIGN KEY (note_id) REFERENCES notes (id) ON DELETE CASCADE,
  CONSTRAINT fk_note_participants_user FOREIGN KEY (user_id) REFERENCES users (id)
);
