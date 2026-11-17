ALTER TABLE notes
  ADD COLUMN meeting_started_by_user_id VARCHAR(13);
ALTER TABLE notes
  ADD CONSTRAINT fk_notes_meeting_starter FOREIGN KEY (meeting_started_by_user_id) REFERENCES users (id);
