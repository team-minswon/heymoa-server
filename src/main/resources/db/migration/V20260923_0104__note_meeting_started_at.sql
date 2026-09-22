-- APP-685: 회의 시작 시각을 노트에 둔다.
--
-- 지금은 그 노트의 전사 세션을 전부 읽어 `min(started_at)` 으로 조립한다. 조회에서는 그래도
-- 되는데, **실시간 이벤트가 이 값을 실으려면** 발행 지점마다 세션 조회가 하나씩 늘어난다 —
-- 전사 핫패스에 조회를 얹는 셈이다.
--
-- 기존 행은 세션에서 백필한다. 같은 식(`min(started_at)`)이라 값이 안 바뀐다.
-- NOT NULL 로 올리지 않는다 — 한 번도 녹음하지 않은 노트는 이 값이 없는 것이 맞다.
--
-- 되돌리려면 컬럼을 지운다. 조립하던 코드가 그대로 있으면 값은 같다.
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
