-- 유료 구독은 녹음 무제한입니다(PRO-75 제품 결정, APP-1556·APP-1562). 지급의 녹음 제공량 NULL 을 「무제한」으로 쓰고, 그것은 PAID 만 허용합니다.
-- FREE 는 양수 제공량이 있어야 합니다. LEGACY_ACCESS·TEST 는 지금처럼 0 이상의 값이 있어야 합니다.
-- 값을 덮지 않습니다(기존 PAID 행의 양수 제공량도 새 식을 통과합니다). 되돌리려면 NULL 행을 먼저 양수로 채운 뒤
-- V20261111_1536 의 NOT NULL·ck_billing_entitlement_grants_paid·ck_billing_entitlement_grants_allowance 식으로 다시 만들면 됩니다.

ALTER TABLE billing_entitlement_grants
  ALTER COLUMN recording_allowance_ms DROP NOT NULL,
  DROP CONSTRAINT ck_billing_entitlement_grants_paid,
  ADD CONSTRAINT ck_billing_entitlement_grants_paid CHECK (
    source_kind <> 'PAID'
      OR (source_payment_attempt_id IS NOT NULL AND ends_at IS NOT NULL
          AND (recording_allowance_ms IS NULL OR recording_allowance_ms > 0))),
  DROP CONSTRAINT ck_billing_entitlement_grants_allowance,
  ADD CONSTRAINT ck_billing_entitlement_grants_allowance CHECK (
    (source_kind = 'PAID' OR recording_allowance_ms IS NOT NULL)
      AND (recording_allowance_ms IS NULL OR recording_allowance_ms >= 0)
      AND (source_kind <> 'FREE' OR recording_allowance_ms > 0));
