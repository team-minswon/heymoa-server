-- APP-728 실험: 두 스트림 겹치기. 드레인하는 옛 서버와 새로 붙은 서버가 세션 행으로 이음매를 주고받는다.
--
-- 옛 서버는 reattach 를 보내기 전에 handover_from_epoch 에 제 에포크를 적고(주인일 때만), 옛 스트림을 자르면
-- handover_cut_ms(회의 축)와 handover_tail(그때까지 낸 끝 글자)을 적는다. 다음 에포크로 붙은 새 서버는 이 값을 읽어
-- 새 스트림의 확정 중 어디부터 낼지 정한다. 엔티티는 셋을 쓰지 않는다(updatable = false) — 잠그지 않고 실은 엔티티가 덮지 못한다.
--
-- 백필하지 않는다. null 이면 넘기기가 없던 것이다.
--
-- 되돌리기: 코드를 먼저 되돌린 뒤 셋을 DROP COLUMN. 옛 코드는 이 열을 모르므로 남아 있어도 된다. 버리는 값은 지난 이음매뿐이다.
ALTER TABLE transcription_sessions
  ADD COLUMN handover_from_epoch INT,
  ADD COLUMN handover_cut_ms BIGINT,
  ADD COLUMN handover_tail VARCHAR(64);
