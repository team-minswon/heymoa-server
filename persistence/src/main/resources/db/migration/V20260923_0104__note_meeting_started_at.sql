ALTER TABLE notes
  ADD COLUMN meeting_started_at TIMESTAMP(6) WITH TIME ZONE;

UPDATE notes n
SET meeting_started_at = s.first_started_at
FROM (
  SELECT note_id, min(started_at) AS first_started_at
  FROM transcription_sessions
  WHERE started_at IS NOT NULL
  GROUP BY note_id
) s
WHERE s.note_id = n.id;
