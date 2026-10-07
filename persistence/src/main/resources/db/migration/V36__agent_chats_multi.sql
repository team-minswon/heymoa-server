-- 「워크스페이스당 활성 대화 하나」를 걷는다.
--
-- **그 인덱스가 막던 것은 하나뿐**이었는데, 그것을 지키느라 우회 넷이 딸려 있었다:
-- 비활성화 호출 · 동시 생성 재시도 · insert 를 update 보다 먼저 flush 하지 않게 만드는 순서
-- 강제 · 「지금 화면에 떠 있는 대화」를 서버가 기억하는 일. 넷이 함께 간다.
--
-- **동시 3건이 대화 3개를 만드는 것이 이제 정답이다.**
--
-- 되돌리기: 컬럼과 인덱스는 되살릴 수 있지만 **어느 대화가 활성이었나는 못 되살린다** --
-- 그 사실을 들고 있던 것이 이 컬럼 자신이다.
--
-- 턴 계층은 안 건드린다. uq_agent_chat_turns_live(대화당 도는 턴 하나)는 그대로다 --
-- 걷는 것은 **대화**의 유일성이지 **턴**의 유일성이 아니다.
DROP INDEX uq_agent_chats_active;
ALTER TABLE agent_chats DROP COLUMN active;

-- 목록 질의는 (user_id, workspace_id) 로 좁히고 updated_at 역순 50개를 읽는다.
--
-- **순서가 계약이다.** 워크스페이스를 앞에 두면 같은 워크스페이스에 있는 **남의 대화 제목이
-- 통째로 나간다** -- 대화는 개인 것이다.
CREATE INDEX idx_agent_chats_user_workspace_updated
  ON agent_chats (user_id, workspace_id, updated_at DESC);
