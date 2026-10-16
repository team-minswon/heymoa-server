-- 공유 메일 수신자 상태를 SES 발송 응답만으로 정하는 세 값(PENDING·SENT·FAILED)으로 줄입니다. SES 이벤트 연결을 빼서
-- 전달·반송 단계와 그 근거 열이 더는 쓰이지 않습니다(V20261016_0049 가 더한 것).
-- SES 가 받은 뒤의 상태(ACCEPTED·DELAYED·DELIVERED·SOFT_BOUNCED·BOUNCED·COMPLAINED)는 모두 SENT 로 접습니다. PENDING·FAILED 는 그대로입니다.
-- 노트별 목록 API 를 빼서 그 인덱스도 지웁니다.
-- 되돌릴 수 없는 정보 손실: 반송·전달 구분과 ses_message_id·status_reason·status_changed_at 이 사라집니다. 이 열은 아직 운영에 나간 적이 없습니다.
UPDATE note_share_mail_recipients
SET status = 'SENT'
WHERE status NOT IN ('PENDING', 'SENT', 'FAILED');

DROP INDEX IF EXISTS uk_note_share_mail_recipients_ses_message_id;
DROP INDEX IF EXISTS idx_note_share_mails_note_requester;

ALTER TABLE note_share_mail_recipients
  DROP COLUMN ses_message_id,
  DROP COLUMN status_reason,
  DROP COLUMN status_changed_at;
