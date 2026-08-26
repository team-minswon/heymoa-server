-- 스코프 지정 에이전트 채팅.
--
-- 공유 회의 챗봇을 없애고 개인 채팅으로 통일한다. 스코프(어느 회의록·프로젝트를 볼지)는
-- 대화가 아니라 **메시지**가 갖는다 -- 턴마다 바뀌기 때문이다.
--
-- 되돌리기: 스키마는 되돌릴 수 있다. **데이터는 되돌릴 수 없다** -- 기존 채팅을 전부 지운다.
-- V10 이 같은 판단을 한 선례가 있다("note 없는 기존 채팅은 ... 삭제(프리릴리즈 결정)").
-- 채팅은 전사·요약과 달리 원본이 아니라 파생물이다.
--
-- **"크게 운영 중이 아니다"는 짐작이다.** 프로덕션 row 수를 안 쟀다 -- dev 로 올리기 전에
-- 세고 그 숫자를 PR 에 적는다. 세지 않고 지르면 무엇을 잃었는지 영영 모른다.

-- ── 1. 공유 챗봇 제거 ────────────────────────────────────────
-- 자식부터. FK 는 V18 에서 CASCADE 로 바뀌었지만 순서를 명시해 의도를 남긴다.
DROP TABLE note_shared_chat_messages;
DROP TABLE note_shared_chats;

-- ── 2. 기존 채팅 삭제 ────────────────────────────────────────
-- **순서가 규칙이다 -- 승인 → 메시지 → 대화.**
-- agent_chat_messages 의 FK 는 CASCADE 지만 agent_chat_approvals 의 chat_id 는 아직
-- 다형 참조라 FK 가 없어 저절로 안 지워진다. 대화를 먼저 지우면 그 행이 아무도 안 가리키는
-- 채로 남고, 아래 4번에서 거는 진짜 FK 가 그 고아 행 때문에 안 걸린다.
DELETE FROM agent_chat_approvals;
DELETE FROM agent_chat_messages;
DELETE FROM agent_chats;

-- ── 3. 대화에서 스코프 축 제거 ───────────────────────────────
-- "활성 대화 하나"를 걷는 것이 아니라 **축만 하나로 줄인다.** 컬럼째 걷는 것은 APP-488 이고,
-- 그 사이에 제약 없는 구간을 만들지 않는 것이 요점이다.
DROP INDEX uq_agent_chats_active_note;
DROP INDEX uq_agent_chats_active_workspace;
-- V18 이 노트 삭제 cascade 성능용으로 만든 인덱스. note_id 가 사라지므로 같이 간다.
DROP INDEX idx_agent_chats_note_id;

ALTER TABLE agent_chats
  DROP CONSTRAINT fk_agent_chats_note,
  DROP COLUMN note_id,
  DROP COLUMN scope;

-- 남는 불변식은 이것 하나다 -- 유저·워크스페이스당 활성 대화 하나.
CREATE UNIQUE INDEX uq_agent_chats_active
  ON agent_chats (user_id, workspace_id)
  WHERE active;

-- ── 4. 승인의 다형 참조 해소 ─────────────────────────────────
-- chat_id 가 agent_chats 와 note_shared_chats 둘 중 하나를 가리켜서 FK 를 못 걸었고,
-- V18 이 그 때문에 note_id 컬럼 + FK + 인덱스를 따로 달아 노트 삭제 cascade 를 흉내 냈다.
-- 공유챗이 사라지면 진짜 FK 하나로 대체된다.
DROP INDEX idx_agent_chat_approvals_note_id;
ALTER TABLE agent_chat_approvals
  DROP CONSTRAINT fk_agent_chat_approvals_note,
  DROP COLUMN note_id,
  ADD CONSTRAINT fk_agent_chat_approvals_chat
    FOREIGN KEY (chat_id) REFERENCES agent_chats (id) ON DELETE CASCADE;

-- ── 5. 턴 스코프와 근거 ──────────────────────────────────────
-- 요청(무엇을 볼까)과 응답(무엇을 봤나)이 **같은 모양**을 쓴다. scope 는 title 이 비어 있고
-- refs 는 채워져 있는 것만 다르다. kind 는 NOTE·PROJECT 둘뿐이다.
--
-- **번호 각주용 필드를 미리 두지 않는다.** 인용 단계는 다른 문턱 둘이 함께 통과해야 열리고
-- 둘 다 아직 없다. 비어 있는 필드가 "인용까지 준비됐다"로 읽히는 손해만 있다.
--
-- 인덱스를 안 만든다: 언제나 chat_id 로 이미 좁혀진 행을 읽고, 스코프로 메시지를 검색하는
-- 요구가 없다. 생기면 그때 GIN 을 얹는다.
--
-- 노트를 지워도 이 값은 안 지워진다 -- agent_chats 가 더 이상 노트를 참조하지 않기 때문이다.
-- 죽은 id 는 조회 시 재검증으로 다룬다.
ALTER TABLE agent_chat_messages
  ADD COLUMN scope JSONB,   -- USER 행. [{kind,id}]
  ADD COLUMN refs  JSONB;   -- ASSISTANT 행. [{kind,id,title}]
