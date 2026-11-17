ALTER TABLE billing_subscriptions ADD COLUMN auto_retry_at TIMESTAMPTZ;
ALTER TABLE billing_subscriptions ADD COLUMN auto_retries INTEGER NOT NULL DEFAULT 0;
