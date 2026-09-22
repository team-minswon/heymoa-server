-- V14 가 만든 부분 인덱스. 쓰던 워치독(미확정 승인 정리)은 APP-487 에서 없어졌고, 남은 조회는
-- 전부 (chat_id, status) 를 탄다. 쓰지 않는 인덱스는 INSERT·UPDATE 마다 값만 치른다.
-- 되돌리려면 V14 의 CREATE INDEX 를 그대로 다시 실행하면 된다 -- 데이터 손실은 없다.
DROP INDEX IF EXISTS ix_agent_chat_approvals_unresolved_created_at;
