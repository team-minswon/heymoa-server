-- watchdog은 status = 'PENDING' AND created_at < :threshold 로 정리한다.
-- (chat_id, status) 인덱스는 선두 컬럼을 쓰지 않아 이 쿼리를 지원하지 못하므로,
-- PENDING만 담는 부분 인덱스를 둔다 — 확정된 row는 계속 쌓이지만 색인 대상이 아니다.
CREATE INDEX ix_agent_chat_approvals_pending_created_at
  ON agent_chat_approvals (created_at)
  WHERE status = 'PENDING';
