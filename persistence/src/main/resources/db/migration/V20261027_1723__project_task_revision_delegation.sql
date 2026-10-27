-- 외부 에이전트가 만든 할 일 판에 그 위임을 남긴다(APP-1461). change_source 에 EXTERNAL_AGENT 가 더해지고(길이 16 안),
-- delegation_id 는 그 판에만 채운다. 회수한 연결이 무엇을 바꿨는지 찾는 열이다.
--
-- 외래 키를 걸지 않는다. 위임 행은 지금 워크스페이스 삭제(WorkspaceDeletionStore)와 코드를 바꾸지 않은 OAuth 인가 정리
-- (AgentOAuthStorageRepositoryImpl)가 지운다. 앞의 것은 프로젝트·판 이력도 함께 지우고 뒤의 것은 토큰이 없어 판을 만든 적이
-- 없지만, 위임을 지우는 길이 늘면 판 이력이 그 길을 막거나(RESTRICT) 함께 사라진다(CASCADE). 판 이력은 위임보다 오래
-- 남아야 하므로 값만 남긴다.
--
-- 되돌리기: 이 열을 읽는 코드를 먼저 되돌린 뒤 `ALTER TABLE project_task_revisions DROP COLUMN delegation_id`. 어느 위임이
-- 바꿨는지는 잃고 change_source 는 남는다.
SET LOCAL lock_timeout = '5s';

ALTER TABLE project_task_revisions ADD COLUMN delegation_id VARCHAR(13);
