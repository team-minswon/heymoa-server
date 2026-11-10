-- 첫 가입 안내 메일을 아웃박스 → 큐 → 소비자 경로로 옮긴다(PRO-73). 틱은 QUEUED 와 접수 표식(queued_at)만 남기고, 소비자가 보내기 직전에
-- SENDING 과 시도 시각(attempted_at)을 먼저 커밋한다. 재배달이 SENDING 을 만나면 보내지 않는다(최대 한 번). 결과를 모르면 FAILED 다.
-- 되돌릴 때 이 표를 지우지 않는다 — 발송 기록이 사라지면 다시 켰을 때 이미 받은 사람에게 또 간다. 코드를 되돌려도 표는 남긴다.
ALTER TABLE onboarding_mail_schedules
  ADD COLUMN queued_at    TIMESTAMPTZ,
  ADD COLUMN attempted_at TIMESTAMPTZ;

ALTER TABLE onboarding_mail_schedules DROP CONSTRAINT ck_onboarding_mail_schedules_status;
ALTER TABLE onboarding_mail_schedules ADD CONSTRAINT ck_onboarding_mail_schedules_status
  CHECK (status IN ('PENDING', 'QUEUED', 'SENDING', 'SENT', 'SKIPPED', 'CANCELLED', 'FAILED'));

ALTER TABLE onboarding_mail_schedules DROP CONSTRAINT ck_onboarding_mail_schedules_reason;
ALTER TABLE onboarding_mail_schedules ADD CONSTRAINT ck_onboarding_mail_schedules_reason
  CHECK (status NOT IN ('SKIPPED', 'CANCELLED', 'FAILED') OR skipped_reason IS NOT NULL);

-- 접수하고 소비되지 않은 행을 틱이 찾는다
CREATE INDEX ix_onboarding_mail_schedules_inflight ON onboarding_mail_schedules (status) WHERE status IN ('QUEUED', 'SENDING');
