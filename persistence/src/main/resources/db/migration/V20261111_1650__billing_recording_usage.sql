-- 녹음 사용량(PRO-75, APP-1562). 새 표 둘이라 기존 행을 건드리지 않는다. 되돌릴 때는 billing_usage_sessions → billing_usage_periods 순으로 지운다.
--
-- 단위는 16kHz 샘플 수(BIGINT)다. 정본은 봉인 때 `transcription_sessions.audio_samples` 이고 분 올림을 하지 않는다.
-- 기간은 권한(grant) 하나다 — 유효한 PAID 가 있으면 그것, 없으면 그 달(Asia/Seoul)의 FREE.
-- 유료(PAID)는 녹음 무제한이다. 그 기간은 allowance_samples 가 NULL 이고 예약을 잡지 않으며 used 는 표시용으로만 센다.
-- 한도 검사는 FREE 기간의 「시작」에만 건다 — 진행 중인 회의는 끝까지 녹음하고 실제 길이를 센다.

CREATE TABLE billing_usage_periods
(
  id                VARCHAR(13) NOT NULL,
  subscription_id   VARCHAR(13) NOT NULL,
  grant_id          VARCHAR(13) NOT NULL,
  -- NULL = 무제한(PAID)
  allowance_samples BIGINT,
  -- 봉인된 실제 길이의 합. 예약보다 길게 녹음됐으면 allowance 를 넘을 수 있고, 그것을 사실로 남긴다
  used_samples      BIGINT      NOT NULL,
  reserved_samples  BIGINT      NOT NULL,
  created_at        TIMESTAMPTZ NOT NULL,
  updated_at        TIMESTAMPTZ NOT NULL,
  CONSTRAINT pk_billing_usage_periods PRIMARY KEY (id),
  CONSTRAINT fk_billing_usage_periods_subscription FOREIGN KEY (subscription_id)
    REFERENCES billing_subscriptions (id) ON DELETE RESTRICT,
  CONSTRAINT fk_billing_usage_periods_grant FOREIGN KEY (grant_id)
    REFERENCES billing_entitlement_grants (id) ON DELETE RESTRICT,
  -- 첫 예약이 지연 생성한다. 동시에 둘이 만들어도 하나다(ON CONFLICT DO NOTHING)
  CONSTRAINT uq_billing_usage_periods_grant UNIQUE (grant_id),
  CONSTRAINT ck_billing_usage_periods_values CHECK (
    (allowance_samples IS NULL OR allowance_samples >= 0) AND used_samples >= 0 AND reserved_samples >= 0),
  CONSTRAINT ck_billing_usage_periods_unlimited CHECK (allowance_samples IS NOT NULL OR reserved_samples = 0)
);

-- 세션당 한 행. 원장과 예약을 겸한다. session_id 는 전사 세션 id 인데 FK 를 두지 않는다 —
-- 노트 삭제의 CASCADE 가 세션을 지워도 사용 기록은 남아야 한다(사용량을 돌려주지 않는다).
CREATE TABLE billing_usage_sessions
(
  session_id       VARCHAR(13) NOT NULL,
  workspace_id     VARCHAR(13) NOT NULL,
  usage_period_id  VARCHAR(13) NOT NULL,
  reserved_samples BIGINT      NOT NULL,
  counted_samples  BIGINT      NOT NULL,
  status           VARCHAR(20) NOT NULL,
  created_at       TIMESTAMPTZ NOT NULL,
  updated_at       TIMESTAMPTZ NOT NULL,
  CONSTRAINT pk_billing_usage_sessions PRIMARY KEY (session_id),
  CONSTRAINT fk_billing_usage_sessions_period FOREIGN KEY (usage_period_id)
    REFERENCES billing_usage_periods (id) ON DELETE RESTRICT,
  CONSTRAINT ck_billing_usage_sessions_status CHECK (status IN ('RESERVED', 'SETTLED', 'RELEASED')),
  CONSTRAINT ck_billing_usage_sessions_values CHECK (reserved_samples >= 0 AND counted_samples >= 0),
  -- 예약이 남은 것은 RESERVED 뿐이다
  CONSTRAINT ck_billing_usage_sessions_reserved CHECK (status = 'RESERVED' OR reserved_samples = 0)
);

CREATE INDEX ix_billing_usage_sessions_period ON billing_usage_sessions (usage_period_id);
