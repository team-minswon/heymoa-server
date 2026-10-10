-- 사람이 승인 요청에서 고른 decision(APPROVED·REJECTED)입니다. claim 이 PENDING 에서 RESOLVING 으로 바꾸는 같은 UPDATE 에서 씁니다.
-- 재개 중에 쓰기 가드가 이 값을 읽어 승인인지 거절인지 알게 하려는 것입니다. 기존 행은 비어 있고 status 로만 판정합니다.
-- 되돌리려면 칼럼을 지우면 됩니다.
ALTER TABLE agent_chat_approvals
    ADD COLUMN decision VARCHAR(20);
