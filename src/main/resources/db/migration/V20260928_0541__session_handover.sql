-- APP-728 실험: 두 스트림 겹치기. 드레인하는 옛 서버와 새로 붙은 서버가 세션 행으로 이음매를 주고받는다.
--
-- 옛 서버는 reattach 를 보내기 전에 handover_from_epoch 에 제 에포크를 적고(주인일 때만), 옛 스트림을 자르면
-- handover_cut_ms(회의 축)와 handover_tail(그때까지 낸 끝 글자), handover_cut_at_end(발화 끝에서 잘랐나)를 적는다. 다음 에포크로 붙은
-- 새 서버는 handover_to_epoch 에 넘겨받았다고 적고(겹치기를 모르는 서버는 안 적는다 — 옛 서버는 그걸 보고 겹치지 않는다), 이음매를 읽어
-- 새 스트림의 확정 중 어디부터 낼지 정한다. 새 서버는 새 스트림이 들은 끝을 handover_heard_ms 에 적고, 옛 서버는 그 값이 발화 끝을
-- 따라왔을 때만 자른다(새 스트림이 멈췄으면 옛 스트림이 계속 받아 적는다). 엔티티는 여섯을 쓰지 않는다(updatable = false) — 잠그지 않고
-- 실은 엔티티가 덮지 못한다.
--
-- 백필하지 않는다. null 이면 넘기기가 없던 것이다.
--
-- 되돌리기: 코드를 먼저 되돌린 뒤 여섯을 DROP COLUMN. 옛 코드는 이 열을 모르므로 남아 있어도 된다. 버리는 값은 지난 이음매뿐이다.
ALTER TABLE transcription_sessions
  ADD COLUMN handover_from_epoch INT,
  ADD COLUMN handover_cut_ms BIGINT,
  ADD COLUMN handover_tail VARCHAR(64),
  ADD COLUMN handover_cut_at_end BOOLEAN,
  ADD COLUMN handover_to_epoch INT,
  ADD COLUMN handover_heard_ms BIGINT;
