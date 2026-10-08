-- 기존 턴은 null로 남겨 구 AI의 300초 progress 판정을 보존합니다.
-- 되돌릴 때는 liveness 설정을 OFF로 바꾼 뒤 컬럼을 제거할 수 있습니다.
-- 실행 token만 저장하며 채팅 상태·본문·기존 시각을 덮어쓰지 않습니다.
ALTER TABLE agent_chat_turns ADD COLUMN heartbeat_token VARCHAR(36);
