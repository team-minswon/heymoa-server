CREATE TABLE onboarding_mail_schedules
(
  user_id        VARCHAR(13) NOT NULL,
  send_at        TIMESTAMPTZ NOT NULL,
  status         VARCHAR(10) NOT NULL DEFAULT 'PENDING',
  sent_at        TIMESTAMPTZ,
  skipped_reason VARCHAR(40),
  created_at     TIMESTAMPTZ NOT NULL DEFAULT now(),
  CONSTRAINT pk_onboarding_mail_schedules PRIMARY KEY (user_id),
  CONSTRAINT fk_onboarding_mail_schedules_user FOREIGN KEY (user_id) REFERENCES users (id),
  CONSTRAINT ck_onboarding_mail_schedules_status CHECK (status IN ('PENDING', 'SENT', 'SKIPPED', 'CANCELLED')),
  CONSTRAINT ck_onboarding_mail_schedules_sent CHECK (status <> 'SENT' OR sent_at IS NOT NULL),
  CONSTRAINT ck_onboarding_mail_schedules_reason CHECK (status NOT IN ('SKIPPED', 'CANCELLED') OR skipped_reason IS NOT NULL)
);

CREATE INDEX ix_onboarding_mail_schedules_due ON onboarding_mail_schedules (send_at) WHERE status = 'PENDING';
