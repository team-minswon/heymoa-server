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

CREATE UNIQUE INDEX uk_note_share_mail_recipients_mail_email ON note_share_mail_recipients (mail_id, lower(email));
