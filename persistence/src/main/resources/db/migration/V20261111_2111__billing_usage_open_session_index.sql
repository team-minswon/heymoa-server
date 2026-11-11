-- 녹음 중 환불 거절(PRO-75, APP-1559). 환불 요청·공간 요금제 조회가 공간의 닫히지 않은(RESERVED) 사용 기록을 찾는다.
-- 인덱스만 더하므로 되돌리려면 지우면 됩니다.
CREATE INDEX ix_billing_usage_sessions_open ON billing_usage_sessions (workspace_id) WHERE status = 'RESERVED';
