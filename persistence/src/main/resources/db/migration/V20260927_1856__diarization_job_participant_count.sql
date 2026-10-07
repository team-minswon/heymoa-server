-- 화자 분리 잡에 잡을 만든 순간(보통 회의 종료, 늦은 소리 봉인이면 그때)의 참여자 수 (APP-720)
--
-- pyannote 제출에 maxSpeakers 로 싣는다(2명 이상일 때만). 제출 시점에 다시 세지 않고 여기에 박는 이유는
-- 조립이 배포마다 끊겨 다시 집히기 때문이다 — 그 사이 참여자를 고치면 같은 회의가 시도마다 다른 요청이 된다.
--
-- 새 열뿐이라 기존 값을 덮지 않는다. 기존 행은 NULL 로 남고 NULL 은 「힌트 없음」이다(지금까지와 같은 요청).
--
-- 되돌리기: ALTER TABLE diarization_jobs DROP COLUMN participant_count;  (잃는 것은 힌트뿐이다)

ALTER TABLE diarization_jobs
  ADD COLUMN participant_count INTEGER;
