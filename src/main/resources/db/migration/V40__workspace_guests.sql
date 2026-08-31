-- 계정 없는 참여자 (APP-490)
--
-- V19(APP-340)가 note_participants.user_id 를 NOT NULL + users FK 로 잡아 **참여자가 되려면
-- 계정이 있어야 했다.** 제품 모델은 참여자와 계정 사용자가 같은 사람이라고 가정하지 않는데
-- 스키마가 그 반대를 강제하고 있었다. 여기서 그 어긋남을 닫는다.
--
-- V27(APP-421)이 speaker_assignments.participant_id 를 계정이 아니라 참여 기록으로 잡아 둔
-- 덕에 **화자 연결은 한 줄도 안 바뀐다.** 그 주석이 예고한 "user_id 만 nullable 로 내리면
-- 되고 여기는 안 바뀐다"가 이 마이그레이션이다.
--
-- ─────────────────────────────────────────────────────────────────────────────
-- 되돌리기
--   1. DELETE FROM note_participants WHERE guest_id IS NOT NULL;   -- 화자 연결도 CASCADE 로 함께
--   2. ALTER TABLE note_participants DROP CONSTRAINT ck_note_participants_identity;
--      ALTER TABLE note_participants DROP CONSTRAINT uk_note_participants_note_guest;
--      ALTER TABLE note_participants DROP CONSTRAINT fk_note_participants_guest;
--      ALTER TABLE note_participants DROP COLUMN guest_id;
--      ALTER TABLE note_participants ALTER COLUMN user_id SET NOT NULL;
--   3. DROP TABLE workspace_guests;
--
-- **기존 행의 값을 안 덮는다.** 열을 더하고 NOT NULL 을 푸는 것뿐이라 지금 있는 참여 기록은
-- 전부 user_id 가 채워진 채로 그대로 있고, 1번 없이 2번을 돌리면 그 제약에 걸려 실패한다 —
-- 되돌리기가 계정 없는 참여자를 조용히 버리는 일이 없도록 순서를 적어 둔다.
-- ─────────────────────────────────────────────────────────────────────────────

CREATE TABLE workspace_guests
(
  id           VARCHAR(13)                 NOT NULL,
  workspace_id VARCHAR(13)                 NOT NULL,
  -- 이름이 전부다. 이메일 열을 두지 않는다 — 연동은 사람이 고르는 것으로 정했으므로
  -- 이메일이 푸는 문제가 없고, 화자 드롭다운에서는 묻지도 않아 대부분 빈 채로 남는다.
  -- 대가는 임시 참여자끼리 동명이인을 가를 단서가 없다는 것이다. 실제로 부딪히면 그때 더한다.
  --
  -- 길이는 workspaces.name 과 같은 100 이다. 사람이 치고 평문 맥락(모델 프롬프트)에 그대로
  -- 실리는 값이라 상한이 다를 이유가 없다. users.name(255)에 맞추면 프롬프트에 문장이
  -- 들어갈 여지가 넓어진다.
  display_name VARCHAR(100)                NOT NULL,
  created_at   TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  updated_at   TIMESTAMP(6) WITH TIME ZONE NOT NULL,

  CONSTRAINT pk_workspace_guests PRIMARY KEY (id),
  CONSTRAINT fk_workspace_guests_workspace FOREIGN KEY (workspace_id) REFERENCES workspaces (id) ON DELETE CASCADE
);

-- 이름에 UNIQUE 를 걸지 않는다. **동명이인이 정상 입력이다** — 같은 이름의 외부 참석자 둘이
-- 서로 다른 사람일 수 있고, 막으면 두 번째 사람을 못 만든다.
CREATE INDEX idx_workspace_guests_workspace ON workspace_guests (workspace_id);

-- ─────────────────────────────────────────────────────────────────────────────

ALTER TABLE note_participants
  ALTER COLUMN user_id DROP NOT NULL;

ALTER TABLE note_participants
  ADD COLUMN guest_id VARCHAR(13);

ALTER TABLE note_participants
  ADD CONSTRAINT fk_note_participants_guest
    FOREIGN KEY (guest_id) REFERENCES workspace_guests (id) ON DELETE CASCADE;

-- **참여 기록의 주인은 계정과 임시 참여자 중 정확히 하나다.** 도메인 init 이 모든 생성 경로를
-- 막고 있고 이건 그 백업이다 — 주인이 없거나 둘인 행은 참여자 조회에서 이름을 못 만들어
-- requireNotNull 로 터진다. 그 자리보다 여기서 막는 편이 싸다.
ALTER TABLE note_participants
  ADD CONSTRAINT ck_note_participants_identity
    CHECK ((user_id IS NOT NULL) <> (guest_id IS NOT NULL));

-- uk_note_participants_note_user 와 짝이다. Postgres 는 NULL 을 서로 다른 값으로 보므로
-- 계정 참여 기록이 아무리 많아도 guest_id 는 전부 NULL 이라 이 제약에 안 걸린다.
ALTER TABLE note_participants
  ADD CONSTRAINT uk_note_participants_note_guest UNIQUE (note_id, guest_id);

-- 연동 계획·회의록 수 세기·임시 참여자 삭제의 FK cascade 가 전부 guest_id 단독으로 찾는다.
-- 위 유니크는 선두 컬럼이 note_id 라 그 조회를 못 받고, Postgres 는 FK 하위 컬럼 인덱스를
-- 자동으로 안 만든다 — 없으면 그때마다 note_participants 전체를 훑는다.
CREATE INDEX idx_note_participants_guest ON note_participants (guest_id);
