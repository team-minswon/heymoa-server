ALTER TABLE billing_payment_attempts
  ADD COLUMN net_cancel_requested_at TIMESTAMPTZ,
  ADD COLUMN resent_at TIMESTAMPTZ;
