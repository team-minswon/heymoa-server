-- 사용자가 회의록 PDF 를 첨부해 직접 고른 주소(워크스페이스 밖 포함)로 보낸 공유 메일과 수신자별 발송 시각입니다.
-- 메일은 요청 트랜잭션에서 outbox 이벤트와 함께 저장하고, 큐 소비자가 id 로 다시 읽어 보냅니다. PDF 는 행이 아니라 S3 의
-- object_key 에 있고 수명 주기(share-mails/ 접두어, 30일)가 지웁니다. 이 행은 남아 누가 어떤 파일(file_sha256)을 몇 명에게
-- 보냈는지 찾는 근거가 됩니다. 회의명·일시는 접수 때 값을 남겨 노트가 바뀌거나 지워져도 보낸 그 메일이 나갑니다.
-- recipients.sent_at 은 보낸 뒤에 찍습니다. DLQ 를 다시 흘리거나 중복 배달이 와도 sent_at 이 있는 수신자에게는 다시 안 나갑니다.
-- 시간당 발송 한도는 requested_by + created_at 으로 셉니다.
-- 새 표 둘이라 기존 데이터를 건드리지 않고, 되돌리려면 두 표를 지우면 됩니다(recipients 먼저). 지우면 누구에게 언제 나갔는지 찾을 근거가 사라집니다.
CREATE TABLE note_share_mails
(
  id              VARCHAR(13)                 NOT NULL,
  note_id         VARCHAR(13)                 NOT NULL,
  workspace_id    VARCHAR(13)                 NOT NULL,
  requested_by    VARCHAR(13)                 NOT NULL,
  note_title      VARCHAR(200)                NOT NULL,
  meeting_at      TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  object_key      VARCHAR(100)                NOT NULL,
  file_sha256     VARCHAR(64)                 NOT NULL,
  recipient_count INTEGER                     NOT NULL,
  includes        VARCHAR(100)                NOT NULL,
  message         TEXT,
  created_at      TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  updated_at      TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  CONSTRAINT pk_note_share_mails PRIMARY KEY (id)
);

CREATE INDEX idx_note_share_mails_requested_by_created_at ON note_share_mails (requested_by, created_at);

CREATE TABLE note_share_mail_recipients
(
  id         VARCHAR(13)                 NOT NULL,
  mail_id    VARCHAR(13)                 NOT NULL,
  email      VARCHAR(254)                NOT NULL,
  sent_at    TIMESTAMP(6) WITH TIME ZONE,
  created_at TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  updated_at TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  CONSTRAINT pk_note_share_mail_recipients PRIMARY KEY (id),
  CONSTRAINT fk_note_share_mail_recipients_mail FOREIGN KEY (mail_id) REFERENCES note_share_mails (id) ON DELETE CASCADE
);

-- 서버가 대소문자를 가리지 않고 주소를 합칩니다. 같은 기준을 DB 도 지킵니다
CREATE UNIQUE INDEX uk_note_share_mail_recipients_mail_email ON note_share_mail_recipients (mail_id, lower(email));
