-- APP-728 실험: 겹치는 동안 옛 서버가 살아 있다고 적는 시각. 새 서버는 자른 자리가 없고 이 값이 멎어 있으면 옛 서버가 죽은 것으로 보고
-- 시한(30초)을 기다리지 않고 가장 늦게 저장된 발화로 잇는다. 두 서버의 시계를 섞지 않도록 쓰기와 읽기 모두 DB now() 로 잰다.
--
-- 백필하지 않는다. null 이면 옛 서버가 이 열을 모르는 것이고, 새 서버는 전처럼 시한까지 기다린다.
--
-- 되돌리기: 코드를 먼저 되돌린 뒤 DROP COLUMN handover_from_alive_at. 옛 코드는 이 열을 모르므로 남아 있어도 된다.
ALTER TABLE transcription_sessions
  ADD COLUMN handover_from_alive_at TIMESTAMP(6) WITH TIME ZONE;
