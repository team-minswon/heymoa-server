-- 에이전트 내부 쓰기의 실행 기록입니다. 쓰기 키는 승인 id 이고, 단건 쓰기는 고정 키 하나, 일괄 쓰기는 항목 인덱스를 item_key 로 씁니다.
-- 같은 승인으로 다시 오면(ai 재시도·재재개) 서비스를 부르지 않고 저장한 첫 응답을 돌려줍니다.
--
-- 쓰기는 이 행을 먼저 넣고 같은 트랜잭션에서 서비스를 부릅니다. 그래서 동시에 온 같은 요청은 PK 에서 앞 트랜잭션을 기다렸다가 걸러집니다.
-- status_code·response 가 nullable 인 이유가 그것입니다 — 키를 먼저 잡고 응답은 같은 트랜잭션 끝에서 채우므로, 커밋된 행에는 늘 값이 있습니다.
-- 업무 오류 응답은 서비스 트랜잭션이 롤백되므로 별도 트랜잭션에서 값을 채워 넣습니다.
--
-- 승인 행이 지워지면(대화·턴 삭제 CASCADE) 같이 지웁니다. 감사는 승인 행과 이 기록을 맞대어 하므로 하나만 남아도 쓸 데가 없습니다.
-- 되돌리려면 표를 지우면 됩니다. 기존 데이터를 건드리지 않습니다.
CREATE TABLE agent_chat_approval_executions
(
  approval_id VARCHAR(13)                 NOT NULL,
  item_key    VARCHAR(20)                 NOT NULL,
  status_code INTEGER,
  response    JSONB,
  created_at  TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  updated_at  TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  CONSTRAINT pk_agent_chat_approval_executions PRIMARY KEY (approval_id, item_key),
  CONSTRAINT fk_agent_chat_approval_executions_approval
    FOREIGN KEY (approval_id) REFERENCES agent_chat_approvals (id) ON DELETE CASCADE
);
