ALTER TABLE agent_chat_approvals
    ADD COLUMN card JSONB;

ALTER TABLE agent_chat_messages
    ADD COLUMN tool_card JSONB;
