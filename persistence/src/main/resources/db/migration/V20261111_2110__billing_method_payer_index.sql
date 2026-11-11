-- 내 결제 내역(PRO-75, APP-1559)이 결제자로 수단을 찾는다. 인덱스만 더하므로 되돌리려면 지우면 됩니다.
CREATE INDEX ix_billing_payment_methods_payer ON billing_payment_methods (payer_user_id);
