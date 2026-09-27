-- APP-728: 드레인이 자른 자리(캡처 샘플). 옛 서버가 넘기기 전에 적고 다음 부착이 붙을 때 읽고 지운다.
--
-- 옛 서버는 이 자리 뒤에 시작한 말을 안 남긴다. 다음 부착이 S3 에서 이 자리부터 다시 전사한다 — 브라우저는 ACK 받은 조각을
-- 지워 다시 보내지 않으므로 소리는 S3 에만 있다. 값은 넘김 한 번(몇 초)만 산다.
--
-- 엔티티는 이 열을 쓰지 않는다(updatable = false). 잠그지 않고 실은 스냅샷이 적힌 값을 null 로 덮지 못하게 SQL 로만 쓴다.
--
-- drain_cut_until_samples 는 쉼을 찾을 폭의 끝이다. 업체가 문장 끝 음절을 실제 소리보다 앞에 찍어 자른 자리 바로 뒤는 아직
-- 말끝일 수 있어, 다음 부착이 S3 소리에서 이 폭 안의 가장 조용한 곳부터 다시 듣는다.
--
-- 되돌리기: 코드를 먼저 되돌린 뒤 두 열을 `DROP COLUMN` 한다. 옛 코드는 이 열을
-- 모르므로 열이 남아 있어도 된다. 버리는 값은 진행 중인 넘김의 자른 자리뿐이다.
ALTER TABLE transcription_sessions
  ADD COLUMN drain_cut_samples BIGINT,
  ADD COLUMN drain_cut_until_samples BIGINT;
