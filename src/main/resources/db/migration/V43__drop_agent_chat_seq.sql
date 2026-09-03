-- APP-541: 프레임의 순서가 Valkey Stream 의 entry id 로 옮겨갔다. 대화 스코프 번호 발급기와 턴의 시작
-- 경계는 그 번호 위에 서 있던 것이라 같이 사라진다.
--
-- 되돌리기: 두 컬럼을 다시 ADD 하면 스키마는 돌아오지만 값은 못 되돌린다. 값은 재시작마다 버려지던
-- 블록 천장과 이미 끝난 턴의 커서라 재구성할 것이 없다 — 버린다.
ALTER TABLE agent_chat_turns DROP COLUMN start_seq;
ALTER TABLE agent_chats DROP COLUMN last_seq;
