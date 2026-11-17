CREATE TABLE paused_meeting_followups
(
  id                       VARCHAR(13)                 NOT NULL,
  note_id                  VARCHAR(13)                 NOT NULL,
  pause_session_id         VARCHAR(13)                 NOT NULL,
  paused_at                TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  recipient_user_id        VARCHAR(13),
  reminder_due_at          TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  reminder_status          VARCHAR(10)                 NOT NULL DEFAULT 'PENDING',
  reminder_reason          VARCHAR(40),
  reminder_defer_reason    VARCHAR(20),
  reminder_next_attempt_at TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  reminder_queued_at       TIMESTAMP(6) WITH TIME ZONE,
  reminder_settled_at      TIMESTAMP(6) WITH TIME ZONE,
  base_auto_end_due_at     TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  auto_end_due_at          TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  auto_end_announced       BOOLEAN,
  auto_end_status          VARCHAR(10)                 NOT NULL DEFAULT 'PENDING',
  auto_end_reason          VARCHAR(40),
  auto_end_grace_at        TIMESTAMP(6) WITH TIME ZONE,
  auto_ended_at            TIMESTAMP(6) WITH TIME ZONE,
  notice_status            VARCHAR(10),
  notice_reason            VARCHAR(40),
  notice_next_attempt_at   TIMESTAMP(6) WITH TIME ZONE,
  notice_queued_at         TIMESTAMP(6) WITH TIME ZONE,
  notice_settled_at        TIMESTAMP(6) WITH TIME ZONE,
  closed_at                TIMESTAMP(6) WITH TIME ZONE,
  closed_reason            VARCHAR(20),
  created_at               TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  updated_at               TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  CONSTRAINT pk_paused_meeting_followups PRIMARY KEY (id),
  CONSTRAINT uk_paused_meeting_followups_note_session UNIQUE (note_id, pause_session_id),
  CONSTRAINT fk_paused_meeting_followups_note FOREIGN KEY (note_id) REFERENCES notes (id) ON DELETE CASCADE,
  CONSTRAINT ck_paused_meeting_followups_reminder_status CHECK (reminder_status IN ('PENDING', 'SENT', 'SKIPPED')),
  CONSTRAINT ck_paused_meeting_followups_reminder_settled
    CHECK ((reminder_status = 'PENDING') = (reminder_settled_at IS NULL)),
  CONSTRAINT ck_paused_meeting_followups_auto_end_status CHECK (auto_end_status IN ('PENDING', 'ENDED', 'SKIPPED')),
  CONSTRAINT ck_paused_meeting_followups_auto_ended CHECK ((auto_end_status = 'ENDED') = (auto_ended_at IS NOT NULL)),
  CONSTRAINT ck_paused_meeting_followups_auto_end_due CHECK (auto_end_due_at >= base_auto_end_due_at),
  CONSTRAINT ck_paused_meeting_followups_notice_status
    CHECK (notice_status IS NULL OR notice_status IN ('PENDING', 'SENT', 'SKIPPED')),
  CONSTRAINT ck_paused_meeting_followups_notice_settled
    CHECK ((notice_status IS NULL OR notice_status = 'PENDING') = (notice_settled_at IS NULL)),
  CONSTRAINT ck_paused_meeting_followups_closed
    CHECK ((closed_at IS NULL AND closed_reason IS NULL)
      OR (closed_at IS NOT NULL AND closed_reason IN ('ended', 'superseded')))
);

CREATE INDEX idx_paused_meeting_followups_reminder_next
  ON paused_meeting_followups (reminder_next_attempt_at)
  WHERE closed_at IS NULL AND reminder_status = 'PENDING' AND reminder_queued_at IS NULL;

CREATE INDEX idx_paused_meeting_followups_auto_end_due
  ON paused_meeting_followups (auto_end_due_at)
  WHERE closed_at IS NULL AND auto_end_status = 'PENDING' AND reminder_status <> 'PENDING';

CREATE INDEX idx_notes_paused ON notes (id) WHERE meeting_status = 'PAUSED';

CREATE TABLE followup_operational_flags
(
  flag_key   VARCHAR(40)                 NOT NULL,
  enabled    BOOLEAN,
  value_at   TIMESTAMP(6) WITH TIME ZONE,
  updated_at TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  CONSTRAINT pk_followup_operational_flags PRIMARY KEY (flag_key),
  CONSTRAINT ck_followup_operational_flags_key
    CHECK (flag_key IN ('reminder_produce', 'reminder_consume', 'auto_end_execute', 'eligible_since'))
);
