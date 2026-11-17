ALTER TABLE notes
  ADD COLUMN recording_seal VARCHAR(16),
  ADD COLUMN audio_retained BOOLEAN NOT NULL DEFAULT FALSE;

ALTER TABLE notes
  ADD CONSTRAINT ck_notes_recording_seal
    CHECK (recording_seal IS NULL OR recording_seal IN ('COMPLETE', 'TRUNCATED'));

ALTER TABLE transcription_sessions
  ADD COLUMN sample_rate           INT,
  ADD COLUMN channel_count         INT,
  ADD COLUMN note_offset_ms        BIGINT,
  ADD COLUMN audio_samples         BIGINT,
  ADD COLUMN capture_span_samples  BIGINT,
  ADD COLUMN final_chunk_seq       INT,
  ADD COLUMN anchor_at             TIMESTAMP(6) WITH TIME ZONE,
  ADD COLUMN anchor_uncertainty_ms BIGINT,
  ADD COLUMN last_chunk_at         TIMESTAMP(6) WITH TIME ZONE;

ALTER TABLE transcription_sessions
  ADD CONSTRAINT ck_transcription_sessions_samples
    CHECK (audio_samples IS NULL OR capture_span_samples IS NULL
           OR capture_span_samples >= audio_samples);

ALTER TABLE transcript_segments
  ADD COLUMN note_id      VARCHAR(13),
  ADD COLUMN utterance_id VARCHAR(13),
  ADD COLUMN tokens       JSONB,
  ADD COLUMN speaker_label VARCHAR(8);

CREATE TABLE audio_objects
(
  id                       VARCHAR(13)                 NOT NULL,
  transcription_session_id VARCHAR(13)                 NOT NULL,
  object_seq               INT                         NOT NULL,
  s3_key                   TEXT                        NOT NULL,
  bytes                    BIGINT                      NOT NULL,
  checksum                 TEXT                        NOT NULL,
  first_chunk_seq          INT                         NOT NULL,
  last_chunk_seq           INT                         NOT NULL,
  capture_start_samples    BIGINT                      NOT NULL,
  state                    VARCHAR(16)                 NOT NULL,
  created_at               TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  updated_at               TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  CONSTRAINT pk_audio_objects PRIMARY KEY (id),
  CONSTRAINT fk_audio_objects_session
    FOREIGN KEY (transcription_session_id) REFERENCES transcription_sessions (id),
  CONSTRAINT uk_audio_objects_s3_key UNIQUE (s3_key),
  CONSTRAINT uk_audio_objects_session_seq UNIQUE (transcription_session_id, object_seq),
  CONSTRAINT ck_audio_objects_bytes_even CHECK (bytes % 2 = 0),
  CONSTRAINT ck_audio_objects_bytes CHECK (bytes > 0),
  CONSTRAINT ck_audio_objects_chunk_range CHECK (last_chunk_seq >= first_chunk_seq),
  CONSTRAINT ck_audio_objects_state CHECK (state IN ('PENDING', 'UPLOADED', 'COMMITTED'))
);

CREATE INDEX idx_audio_objects_session_capture
  ON audio_objects (transcription_session_id, capture_start_samples);

WITH ordered AS (
  SELECT id,
         note_id,
         started_at,
         COALESCE(
           EXTRACT(EPOCH FROM (ended_at - started_at)) * 1000, 0
         )::BIGINT AS duration_ms
    FROM transcription_sessions
   WHERE started_at IS NOT NULL
),
offsets AS (
  SELECT id,
         note_id,
         started_at,
         COALESCE(
           SUM(duration_ms) OVER (
             PARTITION BY note_id ORDER BY started_at, id
             ROWS BETWEEN UNBOUNDED PRECEDING AND 1 PRECEDING
           ), 0
         ) AS note_offset_ms
    FROM ordered
)
UPDATE transcription_sessions s
   SET note_offset_ms = o.note_offset_ms,
       anchor_at      = o.started_at
  FROM offsets o
 WHERE o.id = s.id;

UPDATE transcription_sessions SET note_offset_ms = 0 WHERE note_offset_ms IS NULL;

UPDATE transcript_segments g
   SET note_id = s.note_id
  FROM transcription_sessions s
 WHERE s.id = g.transcription_session_id;

UPDATE transcript_segments g
   SET started_at_ms = g.started_at_ms + s.note_offset_ms,
       ended_at_ms   = g.ended_at_ms   + s.note_offset_ms
  FROM transcription_sessions s
 WHERE s.id = g.transcription_session_id
   AND s.note_offset_ms IS NOT NULL;

ALTER TABLE transcript_segments DROP CONSTRAINT uk_transcript_segments_session_sequence;

WITH renumbered AS (
  SELECT g.id,
         row_number() OVER (
           PARTITION BY g.note_id ORDER BY g.started_at_ms, s.started_at, g.sequence, g.id
         ) AS seq
    FROM transcript_segments g
    JOIN transcription_sessions s ON s.id = g.transcription_session_id
)
UPDATE transcript_segments g
   SET sequence = r.seq
  FROM renumbered r
 WHERE r.id = g.id;

ALTER TABLE transcript_segments
  ALTER COLUMN note_id SET NOT NULL,
  ADD CONSTRAINT uk_transcript_segments_note_sequence UNIQUE (note_id, sequence),
  ADD CONSTRAINT fk_transcript_segments_note
    FOREIGN KEY (note_id) REFERENCES notes (id) ON DELETE CASCADE;

CREATE INDEX idx_transcript_segments_note_started
  ON transcript_segments (note_id, started_at_ms);

UPDATE notes n
   SET recording_seal = 'COMPLETE'
 WHERE EXISTS (SELECT 1 FROM transcript_segments g WHERE g.note_id = n.id);
