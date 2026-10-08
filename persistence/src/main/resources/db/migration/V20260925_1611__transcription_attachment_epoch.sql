-- 실시간 전사 재설계(I-F): 세션은 녹음 한 번이고 연결은 거기 붙는 「부착」이다.
--
-- transcription_sessions
--   owner_epoch      붙을 때마다 1 오른다. 옛 부착의 늦은 쓰기를 가르는 펜싱 번호다
--   lease_until      지금 부착이 살아 있다고 주장하는 시각. 5초마다 now+15s 로 민다.
--                    lease_until + 재개 창(300s) 이 지나면 워치독이 세션을 닫는다
--   owner_client_id  부착한 브라우저 탭의 표시. 다른 기기가 리스를 쥔 세션을 빼앗지 않게 본다
--
-- audio_objects
--   epoch            그 오브젝트를 쓴 부착의 에포크. 조각 번호 범위가 겹치면 큰 에포크가 이긴다.
--                    기존 행은 0 이다 — 부착이 하나뿐이던 시절이라 겨룰 상대가 없다
--   유일 제약을 (세션, 순번) → (세션, 에포크, 순번) 으로 바꾼다. 적재가 DB 를 기다리지 않으므로
--   순번을 DB 에서 받지 않고 조각 번호로 정한다. 부착이 달라지면 같은 조각 번호가 두 번 올 수 있다.
--
-- 되돌리기: 새 열 셋·epoch 를 DROP 하고 (transcription_session_id, object_seq) 유일 제약을 되살린다.
-- 에포크가 둘 이상인 세션이 생긴 뒤에는 그 제약이 깨지므로, 되살리기 전에 겹친 옛 에포크 행을 지워야 한다.
-- 기존 행의 값을 덮지 않는다(기본값으로 채울 뿐이다).

ALTER TABLE transcription_sessions
  ADD COLUMN owner_epoch     INT NOT NULL DEFAULT 0,
  ADD COLUMN lease_until     TIMESTAMP(6) WITH TIME ZONE,
  ADD COLUMN owner_client_id VARCHAR(64);

ALTER TABLE audio_objects
  ADD COLUMN epoch INT NOT NULL DEFAULT 0;

ALTER TABLE audio_objects DROP CONSTRAINT uk_audio_objects_session_seq;

ALTER TABLE audio_objects
  ADD CONSTRAINT uk_audio_objects_session_epoch_seq UNIQUE (transcription_session_id, epoch, object_seq);
