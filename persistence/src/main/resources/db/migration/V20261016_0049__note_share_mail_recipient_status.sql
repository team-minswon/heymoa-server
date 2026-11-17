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

CREATE INDEX idx_note_share_mails_note_requester ON note_share_mails (note_id, requested_by, id DESC);
