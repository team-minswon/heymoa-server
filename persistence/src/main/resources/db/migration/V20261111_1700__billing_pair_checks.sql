-- 결제 표의 「짝」 CHECK 를 한쪽만 NULL 인 값도 거절하게 다시 만듭니다(PRO-75, APP-1556, codex 리뷰 1회차 5번).
-- `(a IS NULL AND b IS NULL) OR a < b` 는 한쪽만 NULL 이면 비교가 UNKNOWN 이라 CHECK 를 통과했습니다. 두 값이 함께 있음을 명시한 뒤
-- 순서를 비교합니다. 이름은 그대로 둡니다. 값을 덮지 않으므로 되돌리려면 V20261111_1536 의 식으로 다시 만들면 됩니다.
-- 짝이 아닌 CHECK(grant 의 ends_at IS NULL OR starts_at < ends_at — starts_at 은 NOT NULL)는 같은 구멍이 없어 건드리지 않습니다.
-- 기존 행이 새 식을 어기면 이 마이그레이션이 실패합니다. 앱이 쓰는 값은 늘 짝으로 채우므로 정상 데이터는 통과합니다.

ALTER TABLE billing_subscriptions
  DROP CONSTRAINT ck_billing_subscriptions_anchor,
  ADD CONSTRAINT ck_billing_subscriptions_anchor CHECK (
    (billing_anchor_day IS NULL AND billing_anchor_local_time IS NULL AND billing_zone IS NULL)
      OR (billing_anchor_day IS NOT NULL AND billing_anchor_local_time IS NOT NULL AND billing_zone IS NOT NULL
          AND billing_anchor_day BETWEEN 1 AND 31)),
  DROP CONSTRAINT ck_billing_subscriptions_period,
  ADD CONSTRAINT ck_billing_subscriptions_period CHECK (
    (current_period_start IS NULL AND current_period_end IS NULL)
      OR (current_period_start IS NOT NULL AND current_period_end IS NOT NULL
          AND current_period_start < current_period_end));

ALTER TABLE billing_cycles
  DROP CONSTRAINT ck_billing_cycles_scheduled,
  ADD CONSTRAINT ck_billing_cycles_scheduled CHECK (
    (scheduled_period_start IS NULL AND scheduled_period_end IS NULL)
      OR (scheduled_period_start IS NOT NULL AND scheduled_period_end IS NOT NULL
          AND scheduled_period_start < scheduled_period_end)),
  DROP CONSTRAINT ck_billing_cycles_period,
  ADD CONSTRAINT ck_billing_cycles_period CHECK (
    (period_start IS NULL AND period_end IS NULL)
      OR (period_start IS NOT NULL AND period_end IS NOT NULL AND period_start < period_end));
