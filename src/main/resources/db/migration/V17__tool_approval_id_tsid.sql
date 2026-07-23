-- approvalId는 승인 API path와 공유 챗봇 조회 응답에 노출되는 공개 식별자다(AGENTS.md ⑤).
-- heymoa-ai가 13자 TSID로 발급하기로 확정됐으므로 컬럼을 VARCHAR(13)으로 좁힌다.
--
-- 남아 있는 13자 초과 row는 ALTER를 실패시키므로 먼저 지운다. 승인 row는 300초 대기 상한을 넘기면
-- 만료 취급이라(ToolApproval.WAIT_TIMEOUT) 배포 시점에 살아 있을 수 있는 건 극소수의 대기 중 승인뿐이고,
-- 그마저도 재개할 AI 측 interrupt가 배포로 사라진다 — 보존 가치가 없다.
DELETE FROM agent_chat_approvals WHERE LENGTH(id) <> 13;

ALTER TABLE agent_chat_approvals
  ALTER COLUMN id TYPE VARCHAR(13);
