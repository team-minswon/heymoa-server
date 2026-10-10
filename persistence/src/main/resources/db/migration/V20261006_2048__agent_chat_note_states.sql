-- 턴을 만들 때 찍은 범위 노트의 상태(meetingStatus, analysisFlowStatus)입니다. USER 행에만 채우고, 시작과 재개가 같은 값을 싣습니다.
-- 기존 행은 비어 있고 비어 있으면 요청에서 빼므로 백필하지 않습니다. 되돌리려면 칼럼을 지우면 됩니다.
ALTER TABLE agent_chat_messages
    ADD COLUMN note_states JSONB;
