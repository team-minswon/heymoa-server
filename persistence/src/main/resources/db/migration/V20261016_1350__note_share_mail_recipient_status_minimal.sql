UPDATE note_share_mail_recipients
SET status = 'SENT'
WHERE status NOT IN ('PENDING', 'SENT', 'FAILED');

DROP INDEX IF EXISTS uk_note_share_mail_recipients_ses_message_id;
DROP INDEX IF EXISTS idx_note_share_mails_note_requester;

ALTER TABLE note_share_mail_recipients
  DROP COLUMN ses_message_id,
  DROP COLUMN status_reason,
  DROP COLUMN status_changed_at;
