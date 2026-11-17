ALTER TABLE onboarding_mail_schedules
  ADD COLUMN queued_at    TIMESTAMPTZ,
  ADD COLUMN attempted_at TIMESTAMPTZ;

ALTER TABLE onboarding_mail_schedules DROP CONSTRAINT ck_onboarding_mail_schedules_status;
ALTER TABLE onboarding_mail_schedules ADD CONSTRAINT ck_onboarding_mail_schedules_status
  CHECK (status IN ('PENDING', 'QUEUED', 'SENDING', 'SENT', 'SKIPPED', 'CANCELLED', 'FAILED'));

ALTER TABLE onboarding_mail_schedules DROP CONSTRAINT ck_onboarding_mail_schedules_reason;
ALTER TABLE onboarding_mail_schedules ADD CONSTRAINT ck_onboarding_mail_schedules_reason
  CHECK (status NOT IN ('SKIPPED', 'CANCELLED', 'FAILED') OR skipped_reason IS NOT NULL);

CREATE INDEX ix_onboarding_mail_schedules_inflight ON onboarding_mail_schedules (status) WHERE status IN ('QUEUED', 'SENDING');
