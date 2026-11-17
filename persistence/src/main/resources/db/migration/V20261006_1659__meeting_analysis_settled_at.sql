ALTER TABLE meeting_analysis_requests
    ADD COLUMN settled_at TIMESTAMP(6) WITH TIME ZONE;

UPDATE meeting_analysis_requests
   SET settled_at = updated_at
 WHERE callback_body IS NOT NULL;
