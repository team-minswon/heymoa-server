-- APP-531: 워치독이 닫은 세션의 사유를 HEARTBEAT_TIMEOUT 으로 남긴다.
-- 기존 행을 덮지 않고 체크 제약에 값만 더한다 — 원본 보존 문제 없음.
ALTER TABLE transcription_sessions DROP CONSTRAINT ck_transcription_sessions_end_reason;

ALTER TABLE transcription_sessions
  ADD CONSTRAINT ck_transcription_sessions_end_reason CHECK (
    end_reason IS NULL OR end_reason IN (
      'READY_TIMEOUT', 'CLIENT_DISCONNECTED', 'CLIENT_PROTOCOL_ERROR',
      'STT_PROVIDER_ERROR', 'INTERNAL_ERROR', 'MEETING_ENDED', 'HEARTBEAT_TIMEOUT', 'MEETING_PAUSED'
    )
  );
