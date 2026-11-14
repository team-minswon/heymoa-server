-- APP-1623: 갱신 승인이 확정 거절되면 구독을 미납 유예(PAST_DUE)로 두고 유예 끝 시각을 root 에 남긴다.
-- 새 열과 CHECK 만 더한다. 기존 행은 PAST_DUE 가 아니고 새 열은 NULL 이라 두 CHECK 를 모두 만족한다(값을 덮지 않는다).
-- 되돌릴 때: PAST_DUE 행을 먼저 끝낸 뒤(ENDED/UNPAID) 아래 CHECK 둘을 지우고 상태 CHECK 를 ('FREE', 'ACTIVE', 'ENDED') 로 되돌리고 열을 지운다.

ALTER TABLE billing_subscriptions ADD COLUMN past_due_ends_at TIMESTAMPTZ;

ALTER TABLE billing_subscriptions DROP CONSTRAINT ck_billing_subscriptions_status;
ALTER TABLE billing_subscriptions
  ADD CONSTRAINT ck_billing_subscriptions_status CHECK (status IN ('FREE', 'ACTIVE', 'PAST_DUE', 'ENDED'));

ALTER TABLE billing_subscriptions
  ADD CONSTRAINT ck_billing_subscriptions_past_due CHECK ((status = 'PAST_DUE') = (past_due_ends_at IS NOT NULL));
