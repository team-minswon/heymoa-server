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
