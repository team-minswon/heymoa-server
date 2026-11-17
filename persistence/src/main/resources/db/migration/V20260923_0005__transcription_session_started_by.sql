ALTER TABLE transcription_sessions
  ADD COLUMN started_by_user_id VARCHAR(13);

UPDATE transcription_sessions s
SET started_by_user_id = n.meeting_started_by_user_id
FROM notes n
WHERE n.id = s.note_id
  AND n.meeting_started_by_user_id IS NOT NULL;

ALTER TABLE transcription_sessions
  ADD CONSTRAINT fk_transcription_sessions_started_by FOREIGN KEY (started_by_user_id) REFERENCES users (id);
