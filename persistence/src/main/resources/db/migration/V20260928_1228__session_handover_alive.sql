-- APP-728 실험: 겹치는 동안 옛 서버가 살아 있다고 적는 시각. 새 서버는 자른 자리가 없고 이 값이 멎어 있으면 옛 서버가 죽은 것으로 보고
-- 시한(30초)을 기다리지 않고 가장 늦게 저장된 발화로 잇는다. 두 서버의 시계를 섞지 않도록 쓰기와 읽기 모두 DB now() 로 잰다.
--
-- transcription_sessions 의 열이 아니라 따로 둔다. 발화 저장이 세션 행을 FOR UPDATE 로 잡는 동안 같은 행의 UPDATE 는 그 뒤에 줄 서고,
-- now() 는 줄 서기 전 시각이 된다 — 새 서버가 살아 있는 옛 서버를 죽은 것으로 본다. 외래 키도 걸지 않는다(참조 검사가 세션 행을 잠근다).
--
-- 세션당 한 줄이고 지우지 않는다. 옛 서버가 넘기기를 열 때마다 제 에포크로 덮는다.
--
-- 되돌리기: 코드를 먼저 되돌린 뒤 DROP TABLE transcription_handover_alive. 옛 코드는 이 표를 모른다.
CREATE TABLE transcription_handover_alive
(
  session_id VARCHAR(13)                 NOT NULL,
  from_epoch INT                         NOT NULL,
  alive_at   TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  CONSTRAINT pk_transcription_handover_alive PRIMARY KEY (session_id)
);
