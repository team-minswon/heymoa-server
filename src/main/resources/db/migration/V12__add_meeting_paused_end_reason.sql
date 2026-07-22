-- APP-120: 회의 중지 시 ACTIVE 전사 세션을 MEETING_PAUSED 사유로 중단.
ALTER TABLE transcription_sessions DROP CONSTRAINT ck_transcription_sessions_end_reason;

ALTER TABLE transcription_sessions
  ADD CONSTRAINT ck_transcription_sessions_end_reason CHECK (
    end_reason IS NULL OR end_reason IN (
      'READY_TIMEOUT', 'CLIENT_DISCONNECTED', 'CLIENT_PROTOCOL_ERROR',
      'STT_PROVIDER_ERROR', 'INTERNAL_ERROR', 'MEETING_ENDED', 'MEETING_PAUSED'
    )
  );
