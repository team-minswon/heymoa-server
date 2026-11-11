-- 결과 대기 지급(RENEWAL_PENDING)을 받습니다(PRO-75, APP-1559). 갱신을 열 때 예정 기간으로 남기는 무제한(제공량 NULL) 권한이고, 그 갱신 cycle 이
-- OPEN 인 동안(승인 결과를 기다리는 동안)만 유효합니다(2026-11-11, 거절 뒤 유예는 없앴습니다). 근거는 승인이 아니라 갱신 cycle(source_key
-- `RENEWAL_PENDING:{cycleId}`)이라 source_payment_attempt_id 가 없습니다.
-- 값을 덮지 않습니다(CHECK 만 넓힙니다). 되돌리려면 RENEWAL_PENDING 행을 지운 뒤 V20261111_1536·V20261111_1725 의 식으로 다시 만들면 됩니다.

ALTER TABLE billing_entitlement_grants
  DROP CONSTRAINT ck_billing_entitlement_grants_kind,
  ADD CONSTRAINT ck_billing_entitlement_grants_kind CHECK (source_kind IN ('FREE', 'PAID', 'RENEWAL_PENDING')),
  DROP CONSTRAINT ck_billing_entitlement_grants_allowance,
  ADD CONSTRAINT ck_billing_entitlement_grants_allowance CHECK (
    (source_kind IN ('PAID', 'RENEWAL_PENDING') OR recording_allowance_ms IS NOT NULL)
      AND (recording_allowance_ms IS NULL OR recording_allowance_ms >= 0)
      AND (source_kind <> 'FREE' OR recording_allowance_ms > 0)),
  ADD CONSTRAINT ck_billing_entitlement_grants_renewal_pending CHECK (
    source_kind <> 'RENEWAL_PENDING' OR (source_payment_attempt_id IS NULL AND ends_at IS NOT NULL));
