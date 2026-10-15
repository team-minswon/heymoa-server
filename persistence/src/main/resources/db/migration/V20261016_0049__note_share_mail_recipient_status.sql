-- 공유 메일 수신자마다 발송 상태를 남깁니다. sent_at 만으로는 SES 가 받았는지만 알 뿐 전달됐는지·반송됐는지를 모릅니다.
-- status 는 앱이 SES 응답과 SES 이벤트(구성 세트 → SNS → SQS)로 옮깁니다(NoteShareMailRecipientStatus).
-- ses_message_id 는 SES 이벤트를 수신자 행에 잇는 열쇠라 유일합니다. status_reason 은 반송 종류·SES 오류 코드이고 화면에 안 나갑니다.
-- 이미 sent_at 이 찍힌 행은 SES 가 받은 것이라 ACCEPTED 로 채우고, 나머지는 기본값 PENDING 입니다. sent_at 을 덮지 않습니다.
-- 되돌리려면 네 열과 인덱스를 지우면 됩니다. 지우면 수신자별 전달 결과가 사라집니다.
ALTER TABLE note_share_mail_recipients
  ADD COLUMN status            VARCHAR(20) NOT NULL DEFAULT 'PENDING',
  ADD COLUMN ses_message_id    VARCHAR(100),
  ADD COLUMN status_reason     VARCHAR(100),
  ADD COLUMN status_changed_at TIMESTAMP(6) WITH TIME ZONE;

UPDATE note_share_mail_recipients
SET status            = 'ACCEPTED',
    status_changed_at = sent_at
WHERE sent_at IS NOT NULL;

CREATE UNIQUE INDEX uk_note_share_mail_recipients_ses_message_id
  ON note_share_mail_recipients (ses_message_id)
  WHERE ses_message_id IS NOT NULL;

-- 보낸 사람이 한 노트에서 보낸 메일을 최근 것부터 읽습니다(GET /v1/notes/{noteId}/share-mails)
CREATE INDEX idx_note_share_mails_note_requester ON note_share_mails (note_id, requested_by, id DESC);
