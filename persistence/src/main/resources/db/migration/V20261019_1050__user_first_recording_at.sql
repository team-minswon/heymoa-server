-- APP-1249: 사용자가 처음 녹음을 시작한 시각 — 광고 전환(GA4 first_recording)을 정확히 한 번만 세는 서버 표식.
--
-- 새 녹음 세션을 만드는 트랜잭션이 `UPDATE users SET first_recording_at = :now WHERE id = :id AND first_recording_at IS NULL`
-- 의 영향 행이 1 일 때만 「첫 녹음」으로 판정한다. 컬럼은 nullable 이고 NULL = 아직 녹음을 시작한 적 없음이다.
--
-- 백필: 이미 녹음해 본 사용자가 다음 녹음에서 「첫 녹음」으로 다시 잡혀 전환이 부풀려지면 안 된다.
-- 「사용자가 녹음을 시작한 기록」은 transcription_sessions.started_by_user_id(V20260923_0005, 세션 생성자)가
-- 가장 정확하다. 그 사용자별 최초 세션 생성 시각(created_at)으로 채운다.
--   - V20260923_0005 이전 세션은 그 마이그레이션이 notes.meeting_started_by_user_id 로 이미 채웠다.
--   - started_by_user_id 가 NULL 인 세션(V11 이전 노트)은 사용자를 알 수 없어 건너뛴다.
--   - 노트를 지우면 세션도 cascade 로 지워져(V18) 그 기록밖에 없던 사용자는 NULL 로 남는다 — 그 사용자의 다음 녹음이
--     한 번 더 「첫 녹음」으로 잡힐 수 있다. 근거가 사라져 복원할 수 없고, 한 사용자당 최대 한 번이라 받아들인다.
--
-- 되돌리기: 코드를 이전 버전으로 되돌려도 이 nullable 컬럼은 남긴다(이전 코드는 모른다). 컬럼을 지우면 Flyway 기록과
-- 어긋나 다음 신 버전 기동이 실패하므로, 정말 없앨 때는 새 마이그레이션으로 `ALTER TABLE users DROP COLUMN
-- first_recording_at` 를 더한다. 백필 값은 세션에서 언제든 다시 계산할 수 있어 잃는 것이 없다.
ALTER TABLE users
  ADD COLUMN first_recording_at TIMESTAMP(6) WITH TIME ZONE;

UPDATE users u
SET first_recording_at = s.first_created_at
FROM (SELECT started_by_user_id, MIN(created_at) AS first_created_at
      FROM transcription_sessions
      WHERE started_by_user_id IS NOT NULL
      GROUP BY started_by_user_id) s
WHERE s.started_by_user_id = u.id
  AND u.first_recording_at IS NULL;
