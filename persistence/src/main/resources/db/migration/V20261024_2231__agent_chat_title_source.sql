-- 대화 제목이 어디서 왔는지(APP-1431). 사용자가 바꾼 제목(USER)은 첫 질문·AI 제목이 다시 덮지 않는다.
-- 백필: 기본 제목이면 DEFAULT, 그 밖은 첫 질문에서 온 것으로 본다(QUESTION). 기존 제목에 풀려 남은 범위 이름은 건드리지 않는다.
-- 값을 덮지 않고 열만 더하므로 되돌리려면 두 열을 지우면 된다.
ALTER TABLE agent_chats ADD COLUMN title_source VARCHAR(16);

UPDATE agent_chats SET title_source = CASE WHEN title = '새 대화' THEN 'DEFAULT' ELSE 'QUESTION' END;

ALTER TABLE agent_chats ALTER COLUMN title_source SET NOT NULL;
ALTER TABLE agent_chats ADD CONSTRAINT ck_agent_chats_title_source
    CHECK (title_source IN ('DEFAULT', 'QUESTION', 'AI', 'USER'));

-- AI 제목을 요청한 시각. 대화당 한 번만 요청한다 — 처음 정상 완료된 턴의 정산이 같은 트랜잭션에서 찍는다.
-- 이미 정상 완료된 턴이 있는 옛 대화는 그 시점이 지났으므로 찍어 둔다(배포 뒤 다음 턴에서 갑자기 제목이 바뀌지 않게).
ALTER TABLE agent_chats ADD COLUMN title_ai_requested_at TIMESTAMPTZ;

UPDATE agent_chats c SET title_ai_requested_at = now()
WHERE EXISTS (SELECT 1 FROM agent_chat_turns t WHERE t.chat_id = c.id AND t.status = 'COMPLETED');
