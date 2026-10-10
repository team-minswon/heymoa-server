-- 에이전트 내부 경로가 카드 범위를 볼 때마다 그 턴의 질문(USER) 행을 turn_id 로 찾습니다(APP-938). 지금까지는 턴당 한두 번이던
-- 조회가 에이전트 읽기·쓰기마다 붙어, 계속 커지는 메시지 테이블을 순차 스캔하지 않도록 인덱스를 둡니다. V34 의 FK 는 인덱스를
-- 만들지 않습니다. 턴 삭제(deleteByTurnId)도 같은 인덱스를 씁니다. 되돌리려면 인덱스를 지우면 됩니다.
CREATE INDEX ix_agent_chat_messages_turn ON agent_chat_messages (turn_id);
