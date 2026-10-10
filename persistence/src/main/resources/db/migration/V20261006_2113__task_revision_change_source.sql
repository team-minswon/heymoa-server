-- 할 일 이력 한 판을 만든 변경 경로(MEMBER, AGENT_CHAT)입니다. 기록만 하고 화면에는 보이지 않습니다.
-- 기존 행은 비어 있고 코드가 MEMBER 로 읽습니다. 값을 덮지 않으므로 되돌리려면 칼럼을 지우면 됩니다.
ALTER TABLE project_task_revisions
    ADD COLUMN change_source VARCHAR(16);
