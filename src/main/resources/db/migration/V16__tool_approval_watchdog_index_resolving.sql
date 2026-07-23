-- watchdog이 PENDING뿐 아니라 RESOLVING(승인 중계 중 프로세스가 죽어 잔존)까지 정리하게 되면서
-- V15의 PENDING 전용 부분 인덱스로는 IN (...) 조건을 지원하지 못한다 — 술어를 넓혀 다시 만든다.
DROP INDEX IF EXISTS ix_agent_chat_approvals_pending_created_at;

CREATE INDEX ix_agent_chat_approvals_unresolved_created_at
  ON agent_chat_approvals (created_at)
  WHERE status IN ('PENDING', 'RESOLVING');
