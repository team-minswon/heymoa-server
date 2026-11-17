CREATE TABLE transcription_handover_alive
(
  session_id VARCHAR(13)                 NOT NULL,
  from_epoch INT                         NOT NULL,
  alive_at   TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  CONSTRAINT pk_transcription_handover_alive PRIMARY KEY (session_id)
);
