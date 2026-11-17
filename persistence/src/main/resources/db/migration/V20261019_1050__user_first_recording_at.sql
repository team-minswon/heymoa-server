ALTER TABLE users
  ADD COLUMN first_recording_at TIMESTAMP(6) WITH TIME ZONE;

UPDATE users u
SET first_recording_at = s.first_created_at
FROM (SELECT started_by_user_id, MIN(created_at) AS first_created_at
      FROM transcription_sessions
      WHERE started_by_user_id IS NOT NULL
      GROUP BY started_by_user_id) s
WHERE s.started_by_user_id = u.id
  AND u.first_recording_at IS NULL;
