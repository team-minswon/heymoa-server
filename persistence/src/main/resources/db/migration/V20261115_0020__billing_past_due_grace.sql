ALTER TABLE billing_subscriptions ADD COLUMN past_due_ends_at TIMESTAMPTZ;

ALTER TABLE billing_subscriptions DROP CONSTRAINT ck_billing_subscriptions_status;
ALTER TABLE billing_subscriptions
  ADD CONSTRAINT ck_billing_subscriptions_status CHECK (status IN ('FREE', 'ACTIVE', 'PAST_DUE', 'ENDED'));

ALTER TABLE billing_subscriptions
  ADD CONSTRAINT ck_billing_subscriptions_past_due CHECK ((status = 'PAST_DUE') = (past_due_ends_at IS NOT NULL));
