ALTER TABLE transcription_sessions DROP CONSTRAINT ck_transcription_sessions_end_reason;

ALTER TABLE transcription_sessions
  ADD CONSTRAINT ck_transcription_sessions_end_reason CHECK (
    end_reason IS NULL OR end_reason IN (
      'READY_TIMEOUT', 'CLIENT_DISCONNECTED', 'CLIENT_PROTOCOL_ERROR',
      'STT_PROVIDER_ERROR', 'INTERNAL_ERROR', 'MEETING_ENDED', 'HEARTBEAT_TIMEOUT', 'MEETING_PAUSED'
    )
  );
