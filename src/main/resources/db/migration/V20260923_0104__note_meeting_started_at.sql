-- APP-685: 회의 시작 시각을 노트에 둔다.
--
-- 지금은 그 노트의 전사 세션을 전부 읽어 `min(started_at)` 으로 조립한다. 조회에서는 그래도
-- 되는데, **실시간 이벤트가 이 값을 실으려면** 발행 지점마다 세션 조회가 하나씩 늘어난다 —
-- 전사 핫패스에 조회를 얹는 셈이다.
--
-- 기존 행은 세션에서 백필한다. 같은 식(`min(started_at)`)이라 값이 안 바뀐다.
-- NOT NULL 로 올리지 않는다 — 한 번도 녹음하지 않은 노트는 이 값이 없는 것이 맞다.
--
-- 이전 애플리케이션 버전으로 되돌릴 때는 이 nullable 컬럼을 남긴다. Flyway가 이미 적용된
-- 마이그레이션은 재실행하지 않으므로 컬럼만 지우면 다음 신 버전 기동이 실패한다.
-- 롤링 중 구 인스턴스가 활성화한 세션은 이 백필 뒤에 생긴다. 신 버전은 읽기 fallback과
-- 다음 활성화 시 최초 세션 시각 복구를 제공한다. 롤링 완료 뒤 별도 재백필도 필요하다.
ALTER TABLE notes
  ADD COLUMN meeting_started_at TIMESTAMP(6) WITH TIME ZONE;

UPDATE notes n
SET meeting_started_at = s.first_started_at
FROM (
  SELECT note_id, min(started_at) AS first_started_at
  FROM transcription_sessions
  WHERE started_at IS NOT NULL
  GROUP BY note_id
) s
WHERE s.note_id = n.id;
