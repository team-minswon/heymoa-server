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

-- 제목이 아직 기본값인 대화에 첫 질문을 넣는다.
--
-- ⚠️ **한 가지를 버린다.** 사용자가 제목에 정확히 '새 대화' 를 써 넣은 행은 기본값 행과
-- **구분할 수 없고**, 여기서 첫 질문으로 덮인다. 원래 값은 못 되살린다 -- 그 사실을 들고
-- 있던 것이 그 컬럼 자신이다.
--
-- 그래도 버리는 이유: (1) 잃는 것이 **이름 하나**이고 다시 지으면 되며, (2) 구분하려면
-- 「사람이 지었나」를 기록할 컬럼이 필요한데 그 컬럼은 이 백필 하나를 위해 영구히 남는다.
-- (3) APP-483 이 기존 대화를 전부 지웠으므로 실제 대상 행이 거의 없다.
--
-- 나머지 행은 잃는 값이 없다 -- 사람이 지은 다른 제목은 조건이 걸러낸다.
--
-- 접는 규칙 셋, 이 순서다: 제어문자 한 덩어리 → 공백 하나 · 양끝 공백 제거 · 앞 200자 ·
-- 양끝 공백 다시 제거. **앞뒤로 두 번 떼는 것이 규칙이다** -- 자르고 나면 200자 경계가
-- 공백 위에 떨어질 수 있다.
--
-- [[:cntrl:]] 은 런타임 `singleLine` 의 `\p{Cntrl}` 과 **같은 집합**이다([\x00-\x1F\x7F]).
-- 좁게 적으면 BEL·ESC 같은 것이 제목에 그대로 남아 두 경로가 갈린다.
--
-- **NEL(U+0085) · LS(U+2028) · PS(U+2029) 는 일부러 뺐다.** 넣으려면 문자 클래스에 유니코드
-- 이스케이프를 섞어야 하고, 그러면 이 문장이 **DB 서버의 인코딩 설정에 기대게 된다.** 그 셋이
-- 첫 질문에 섞여 있을 확률과 맞바꿀 위험이 아니다. 남아도 제목이 한 줄 넘게 보이는 것뿐이다.
--
-- **마커 되돌리기가 없다.** 백필 대상은 마커가 생기기 전의 행이라 되돌릴 것이 없다(APP-484).
--
-- 대화 수만큼 쿼리를 돌지 않는다 -- 대화별 첫 행을 한 번에 뽑아 조인한다.
WITH first_question AS (
  SELECT DISTINCT ON (chat_id) chat_id, content
  FROM agent_chat_messages
  WHERE role = 'USER'
  ORDER BY chat_id, created_at, id
)
UPDATE agent_chats c
SET title = t.candidate
FROM (
  SELECT chat_id,
         btrim(left(btrim(regexp_replace(content, '[[:cntrl:]]+', ' ', 'g')), 200)) AS candidate
  FROM first_question
) t
WHERE c.id = t.chat_id
  AND c.title = '새 대화'
  AND t.candidate <> '';
