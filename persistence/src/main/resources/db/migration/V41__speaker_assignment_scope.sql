ALTER TABLE speaker_assignments
  DROP CONSTRAINT uk_speaker_assignments_note_participant;

CREATE INDEX idx_speaker_assignments_participant ON speaker_assignments (participant_id);

CREATE TABLE segment_speaker_assignments
(
  id                VARCHAR(13)                 NOT NULL,
  note_id           VARCHAR(13)                 NOT NULL,
  segment_id        VARCHAR(13)                 NOT NULL,

  participant_id    VARCHAR(13)                 NOT NULL,

  edited_by_user_id VARCHAR(13)                 NOT NULL,
  created_at        TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  updated_at        TIMESTAMP(6) WITH TIME ZONE NOT NULL,

  CONSTRAINT pk_segment_speaker_assignments PRIMARY KEY (id),
  CONSTRAINT fk_segment_speaker_assignments_note
    FOREIGN KEY (note_id) REFERENCES notes (id) ON DELETE CASCADE,
  CONSTRAINT fk_segment_speaker_assignments_segment
    FOREIGN KEY (segment_id) REFERENCES transcript_segments (id) ON DELETE CASCADE,
  CONSTRAINT fk_segment_speaker_assignments_participant
    FOREIGN KEY (participant_id) REFERENCES note_participants (id) ON DELETE CASCADE,
  CONSTRAINT fk_segment_speaker_assignments_editor
    FOREIGN KEY (edited_by_user_id) REFERENCES users (id),
  CONSTRAINT uk_segment_speaker_assignments_segment UNIQUE (segment_id)
);

CREATE INDEX idx_segment_speaker_assignments_note ON segment_speaker_assignments (note_id);
CREATE INDEX idx_segment_speaker_assignments_participant
  ON segment_speaker_assignments (participant_id);
