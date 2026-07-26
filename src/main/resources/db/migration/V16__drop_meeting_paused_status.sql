-- APP-218: 회의 중지(PAUSED) 폐기. Kotlin enum에서 값을 지우기 전에 남은 행을 되돌린다.
--
-- notes.meeting_status에는 CHECK 제약이 없어(V3) 값 목록을 강제하는 것이 MeetingStatus enum 뿐이다.
-- @Enumerated(EnumType.STRING)이라 'PAUSED' 행이 남아 있으면 읽는 순간 Hibernate가 던지고,
-- 재개 API도 사라져 그 노트는 전사 시작도 재개도 못 하는 영구 교착이 된다.
-- Flyway가 기동 전에 돌므로 이 순서가 보장된다.
--
-- IN_PROGRESS로 되돌리는 이유: PAUSED는 "아직 안 끝난 회의"다. ENDED로 보내면 요약 없이 종료된
-- 노트가 생겨 사용자가 잃는 것이 더 크다.
UPDATE notes SET meeting_status = 'IN_PROGRESS' WHERE meeting_status = 'PAUSED';

-- transcription_sessions.end_reason의 'MEETING_PAUSED'는 건드리지 않는다.
-- 과거에 회의 중지로 끊긴 세션의 실제 이력이고, 다른 사유로 덮으면 거짓이 된다.
-- TranscriptionSessionEndReason.MEETING_PAUSED를 legacy 값으로 남긴 이유가 이것이다.
