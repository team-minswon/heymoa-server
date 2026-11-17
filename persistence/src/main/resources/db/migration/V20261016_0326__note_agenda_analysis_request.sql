ALTER TABLE notes ADD COLUMN agenda_analysis_request_id VARCHAR(13);

UPDATE notes n
SET agenda_analysis_request_id = r.id
FROM (SELECT DISTINCT ON (note_id) note_id, id
      FROM meeting_analysis_requests
      WHERE callback_body IS NOT NULL
      ORDER BY note_id, id DESC) r
WHERE n.id = r.note_id
  AND n.meeting_status = 'ENDED';
