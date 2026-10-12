-- 승인 카드 내용(tool_approval_request.card)을 굳혀 새로고침한 화면이 같은 카드를 그리게 합니다(APP-1059).
-- 승인 행의 card 는 대기 중인 카드를, 메시지의 tool_card 는 확정된 승인 행이 든 그 카드를 다시 그리는 데 씁니다.
-- 덧붙이는 nullable 열이라 기존 행은 비어 있고 백필하지 않습니다(옛 스트림은 이미 걷혔습니다). 되돌리려면 열을 지우면 됩니다.
ALTER TABLE agent_chat_approvals
    ADD COLUMN card JSONB;

ALTER TABLE agent_chat_messages
    ADD COLUMN tool_card JSONB;
