ALTER TABLE transcription_sessions
  ADD COLUMN owner_epoch     INT NOT NULL DEFAULT 0,
  ADD COLUMN lease_until     TIMESTAMP(6) WITH TIME ZONE,
  ADD COLUMN owner_client_id VARCHAR(64);

ALTER TABLE audio_objects
  ADD COLUMN epoch INT NOT NULL DEFAULT 0;

ALTER TABLE audio_objects DROP CONSTRAINT uk_audio_objects_session_seq;

ALTER TABLE audio_objects
  ADD CONSTRAINT uk_audio_objects_session_epoch_seq UNIQUE (transcription_session_id, epoch, object_seq);
