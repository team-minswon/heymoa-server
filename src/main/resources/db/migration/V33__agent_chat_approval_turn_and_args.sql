-- 승인이 자기 턴과 인자를 든다.
--
-- ── turn_id ──────────────────────────────────────────────
-- **승인은 대화가 아니라 실행에 속한다.** 대화에만 매달면 중지된 턴의 고아 카드가 **남의 턴을
-- 재개시킨다** -- ai 는 멈춰 선 자리가 다른 승인이라 404 를 주고, 그 턴이 답을 절반만 낸 채
-- 죽는다. 받던 답이 사라진다.
--
-- nullable 인 이유는 이 마이그레이션 전에 만들어진 행에 값이 없어서다. **백필하지 않는다** --
-- 가리킬 턴을 추측하는 식은 휴리스틱이고, 턴이 비면 재개가 어차피 실패해 애초에 누를 수 없는
-- 행이다. 그 행은 승인 게이트가 404 로 접는다.
--
-- chat_id 는 남긴다. 대화 삭제 CASCADE 가 그 열쇠로 걸려 있다.
--
-- 인덱스가 없으면 턴을 지울 때마다 승인 표를 통째로 훑는다.
ALTER TABLE agent_chat_approvals
  ADD COLUMN turn_id VARCHAR(13),
  ADD CONSTRAINT fk_agent_chat_approvals_turn
    FOREIGN KEY (turn_id) REFERENCES agent_chat_turns (id) ON DELETE CASCADE;

CREATE INDEX ix_agent_chat_approvals_turn ON agent_chat_approvals (turn_id);

-- ── args ─────────────────────────────────────────────────
-- **승인 카드가 무엇을 승인하는지 말한다.** 카드를 띄운 채 탭을 닫았다 20분 뒤에 돌아오면
-- 인자를 나른 프레임은 이미 버퍼에서 밀려났다 -- 그러려면 그 값이 프레임이 아니라 **행**에
-- 있어야 한다.
--
-- 모양이 도구마다 달라 jsonb 다. **서버는 이 값을 해석하지 않는다** -- 받아서 저장하고 그대로
-- 돌려준다. 안에 무엇이 들었든 화면에서는 글자다.
--
-- **인덱스를 안 만든다.** 언제나 id 로 이미 좁혀진 한 행을 읽고, 인자로 승인을 검색하는 요구가
-- 없다. 인자 없는 도구와 옛 행은 비어 있고, 그때 카드는 요약만으로 묻는다.
ALTER TABLE agent_chat_approvals
  ADD COLUMN args JSONB;

-- ── 옛 EXPIRED 행을 걷는다 ────────────────────────────────
-- 승인 만료를 없앴다(APP-487). `ToolApprovalStatus` 에서 `EXPIRED` 를 지웠으므로, 그 값이 든
-- 행이 남아 있으면 **조회하는 순간 enum 역직렬화가 터져 404 판정 전에 500 이 난다.**
--
-- pro-40 을 이미 굴려 본 환경(로컬 포함)에 옛 워치독이 남긴 행이 있을 수 있다.
--
-- **되돌리기: 못 되돌린다.** 만료된 승인은 재개할 자리가 없어 애초에 누를 수 없는 행이고,
-- turn_id 도 비어 있어 새 게이트가 어차피 404 로 접는다. 버려도 되는 것을 버린다.
DELETE FROM agent_chat_approvals WHERE status = 'EXPIRED';
