-- 첫 가입 안내 메일 발송 예약(PRO-73). 사용자당 한 행이고 새 표라 기존 행을 건드리지 않는다. 되돌릴 때는 표를 지우면 된다.
-- 행은 지우지 않고 남겨 누가 언제 받았는지 기록으로 쓴다. 언어는 보내는 순간 users.language 를 읽으므로 저장하지 않는다.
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

-- 주기 작업이 시각이 지난 PENDING 행만 읽는다
CREATE INDEX ix_onboarding_mail_schedules_due ON onboarding_mail_schedules (send_at) WHERE status = 'PENDING';
