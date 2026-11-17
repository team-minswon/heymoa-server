CREATE TABLE speaker_assignments
(
  id                  VARCHAR(13)                 NOT NULL,
  note_id             VARCHAR(13)                 NOT NULL,
  speaker_label       VARCHAR(8)                  NOT NULL,

  participant_id      VARCHAR(13),

  edited_by_user_id   VARCHAR(13)                 NOT NULL,
  created_at          TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  updated_at          TIMESTAMP(6) WITH TIME ZONE NOT NULL,

  CONSTRAINT pk_speaker_assignments PRIMARY KEY (id),
  CONSTRAINT fk_speaker_assignments_note FOREIGN KEY (note_id) REFERENCES notes (id) ON DELETE CASCADE,
  CONSTRAINT fk_speaker_assignments_participant
    FOREIGN KEY (participant_id) REFERENCES note_participants (id) ON DELETE CASCADE,
  CONSTRAINT fk_speaker_assignments_editor FOREIGN KEY (edited_by_user_id) REFERENCES users (id),
  CONSTRAINT uk_speaker_assignments_note_label UNIQUE (note_id, speaker_label),
  CONSTRAINT uk_speaker_assignments_note_participant UNIQUE (note_id, participant_id)
);

CREATE INDEX idx_speaker_assignments_note ON speaker_assignments (note_id);
