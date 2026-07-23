-- id는 heymoa-ai가 발급하는 approvalId다. 승인 API path와 공유 챗봇 조회 응답에 노출되는 공개
-- 식별자라 AGENTS.md ⑤에 따라 13자 TSID다.
CREATE TABLE agent_chat_approvals
(
  id                    VARCHAR(13)                  NOT NULL,
  chat_id               VARCHAR(13)                  NOT NULL,
  requested_by_user_id  VARCHAR(13)                  NOT NULL,
  tool                  VARCHAR(100)                 NOT NULL,
  summary               TEXT,
  status                VARCHAR(20)                  NOT NULL,
  created_at            TIMESTAMP(6) WITH TIME ZONE  NOT NULL,
  updated_at            TIMESTAMP(6) WITH TIME ZONE  NOT NULL,
  resolved_at           TIMESTAMP(6) WITH TIME ZONE,
  CONSTRAINT pk_agent_chat_approvals PRIMARY KEY (id),
  CONSTRAINT fk_agent_chat_approvals_requested_by_user FOREIGN KEY (requested_by_user_id) REFERENCES users (id)
);

CREATE INDEX idx_agent_chat_approvals_chat_id_status ON agent_chat_approvals (chat_id, status);

-- watchdog은 status IN ('PENDING','RESOLVING') AND created_at < :threshold 로 정리한다.
-- (chat_id, status) 인덱스는 선두 컬럼을 쓰지 않아 이 쿼리를 지원하지 못하므로 미확정만 담는 부분
-- 인덱스를 둔다 — 확정된 row는 계속 쌓이지만 색인 대상이 아니다.
CREATE INDEX ix_agent_chat_approvals_unresolved_created_at
  ON agent_chat_approvals (created_at)
  WHERE status IN ('PENDING', 'RESOLVING');

ALTER TABLE agent_chat_messages
  ADD COLUMN tool_name     VARCHAR(100),
  ADD COLUMN tool_decision VARCHAR(20),
  ADD COLUMN tool_status   VARCHAR(20),
  ADD COLUMN tool_url      TEXT;

ALTER TABLE note_shared_chat_messages
  ADD COLUMN tool_name     VARCHAR(100),
  ADD COLUMN tool_decision VARCHAR(20),
  ADD COLUMN tool_status   VARCHAR(20),
  ADD COLUMN tool_url      TEXT;
