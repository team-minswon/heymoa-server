ALTER TABLE audio_objects DROP CONSTRAINT fk_audio_objects_session;

ALTER TABLE audio_objects
  ADD CONSTRAINT fk_audio_objects_session
    FOREIGN KEY (transcription_session_id) REFERENCES transcription_sessions (id)
    ON DELETE CASCADE;
