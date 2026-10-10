-- 에이전트가 보낸 회의 결과 메일과 수신자별 발송 시각입니다.
-- 메일은 요청 트랜잭션에서 outbox 이벤트와 함께 저장하고, 큐 소비자가 id 로 다시 읽어 보냅니다.
-- recipients.sent_at 은 보낸 뒤에 찍습니다. DLQ 를 다시 흘리거나 중복 배달이 와도 sent_at 이 있는 수신자에게는 다시 안 나갑니다.
-- 하루 발송 한도는 requested_by + created_at 으로 셉니다. 수신자에게는 주소가 아니라 user id 만 남기고, 주소는 보낼 때 users 에서 읽습니다.
-- 새 표 둘이라 기존 데이터를 건드리지 않고, 되돌리려면 두 표를 지우면 됩니다(recipients 먼저). 지우면 누구에게 언제 나갔는지 찾을 근거가 사라집니다.
CREATE TABLE note_result_mails
(
  id           VARCHAR(13)                 NOT NULL,
  note_id      VARCHAR(13)                 NOT NULL,
  workspace_id VARCHAR(13)                 NOT NULL,
  requested_by VARCHAR(13)                 NOT NULL,
  subject      VARCHAR(200)                NOT NULL,
  body         TEXT                        NOT NULL,
  created_at   TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  updated_at   TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  CONSTRAINT pk_note_result_mails PRIMARY KEY (id)
);

CREATE INDEX idx_note_result_mails_requested_by_created_at ON note_result_mails (requested_by, created_at);

CREATE TABLE note_result_mail_recipients
(
  id         VARCHAR(13)                 NOT NULL,
  mail_id    VARCHAR(13)                 NOT NULL,
  user_id    VARCHAR(13)                 NOT NULL,
  sent_at    TIMESTAMP(6) WITH TIME ZONE,
  created_at TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  updated_at TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  CONSTRAINT pk_note_result_mail_recipients PRIMARY KEY (id),
  CONSTRAINT uk_note_result_mail_recipients_mail_user UNIQUE (mail_id, user_id),
  CONSTRAINT fk_note_result_mail_recipients_mail FOREIGN KEY (mail_id) REFERENCES note_result_mails (id) ON DELETE CASCADE
);
