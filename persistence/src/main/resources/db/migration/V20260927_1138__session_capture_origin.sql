-- APP-693: 세션의 캡처 원점을 한 번만 적어 전사·화자 분리·공백이 같은 값을 읽게 한다.
--
-- 전에는 셋이 각자 유도했다. 전사는 받은 조각 중 가장 앞(또는 행의 firstChunkSeq 첫 오브젝트), 화자 분리는 남은
-- 오브젝트 중 가장 앞. 첫 조각이 전사된 뒤 S3 에 안 남거나 늦게 오면 두 원점이 갈려 화자 구간이 통째로 밀렸다.
--
-- 처음 정해질 때 `WHERE capture_origin_samples IS NULL` 조건부 UPDATE 로 한 번만 쓴다. 먼저 쓴 쪽이 이기고 진 쪽은
-- 이긴 값을 다시 읽는다. 엔티티는 이 열을 쓰지 않는다(updatable = false) — 잠그지 않고 실은 엔티티가 null 로 덮지 못한다.
--
-- 백필하지 않는다. 옛 세션의 전사가 어느 원점을 썼는지는 어디에도 안 남았다 — 채우면 추측이고, 끝난 노트의
-- 화자 분리 재실행 결과가 바뀔 수 있다. null 이면 읽는 쪽이 전처럼 남은 첫 오브젝트로 유도한다.
--
-- 되돌리기: 코드를 먼저 되돌린 뒤 `ALTER TABLE transcription_sessions DROP COLUMN capture_origin_samples;`.
-- 옛 코드는 이 열을 모르므로 열이 남아 있어도 된다. 버리는 값은 원점뿐이고, 옛 코드는 다시 오브젝트에서 유도한다.
ALTER TABLE transcription_sessions
  ADD COLUMN capture_origin_samples BIGINT;
