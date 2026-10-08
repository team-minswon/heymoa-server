UPDATE notes n
SET meeting_status = CASE
  WHEN EXISTS (
    SELECT 1 FROM transcription_sessions s
    WHERE s.note_id = n.id AND s.status IN ('READY', 'ACTIVE')
  ) THEN 'IN_PROGRESS'
  WHEN n.meeting_started_by_user_id IS NULL THEN 'NOT_STARTED'
  ELSE 'PAUSED'
END
WHERE n.meeting_status <> 'ENDED';

ALTER TABLE notes ALTER COLUMN meeting_status SET DEFAULT 'NOT_STARTED';
