-- APP-728: 드레인이 자른 자리(캡처 샘플). 옛 서버가 넘기기 전에 적고 다음 부착이 붙을 때 읽고 지운다.
--
-- 옛 서버는 이 자리 뒤에 시작한 말을 안 남긴다. 다음 부착이 S3 에서 이 자리 뒤를 다시 전사한다 — 브라우저는 ACK 받은 조각을
-- 지워 다시 보내지 않으므로 소리는 S3 에만 있다. 값은 넘김 한 번(몇 초)만 산다.
--
-- 엔티티는 이 열을 쓰지 않는다(updatable = false). 잠그지 않고 실은 스냅샷이 적힌 값을 null 로 덮지 못하게 SQL 로만 쓴다.
--
-- drain_replay_from_samples 는 다음 부착이 다시 들을 첫 자리다. 자른 자리보다 앞이다(길어도 3초) — 앞 문맥과 함께 들어야
-- 새 스트림이 첫 단어를 제대로 적는다. 그 사이 토큰은 옛 서버가 이미 냈으므로 다음 부착이 버린다.
--
-- drain_cut_tail_text 는 옛 서버가 자른 자리까지 낸 끝 글자(원문 20자)다. 새 부착이 앞 문맥과 함께 다시 들은 말끝을 이 글자와
-- 대 보고 겹치는 앞부분만 뗀다. 같지 않으면 아무것도 안 버린다.
--
-- 되돌리기: 코드를 먼저 되돌린 뒤 세 열을 `DROP COLUMN` 한다. 옛 코드는 이 열을
-- 모르므로 열이 남아 있어도 된다. 버리는 값은 진행 중인 넘김의 자른 자리뿐이다.
ALTER TABLE transcription_sessions
  ADD COLUMN drain_cut_samples BIGINT,
  ADD COLUMN drain_replay_from_samples BIGINT,
  ADD COLUMN drain_cut_tail_text TEXT;
