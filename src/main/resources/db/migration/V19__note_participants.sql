-- 회의 참여자 (APP-340). 워크스페이스 멤버만 참여자가 될 수 있다.
--
-- 화자 분리와 무관하다. 실시간 전사의 화자 분리는 아직 없고, 이 테이블은 "누가 그 회의에
-- 있었나"만 기록한다. 나중에 화자 분리가 들어와도 이 테이블은 그대로 두고 매핑을 따로 단다.
--
-- note_id는 ON DELETE CASCADE다. V18(APP-335)이 세운 규칙 그대로 — 노트를 지우면 파생 데이터가
-- 전부 따라 지워져야 하고, 여기에 CASCADE가 없으면 노트 삭제가 FK 위반으로 실패한다.
--
-- user_id에는 CASCADE를 걸지 않는다. 유저 삭제 흐름이 아직 없고, 생길 때 함께 정한다.
-- 워크스페이스에서 나간 멤버도 참여 기록은 남는다 — 회의 시점의 사실이기 때문이다.
CREATE TABLE note_participants
(
  id         VARCHAR(13)                 NOT NULL,
  note_id    VARCHAR(13)                 NOT NULL,
  user_id    VARCHAR(13)                 NOT NULL,
  created_at TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  updated_at TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  CONSTRAINT pk_note_participants PRIMARY KEY (id),
  CONSTRAINT uk_note_participants_note_user UNIQUE (note_id, user_id),
  CONSTRAINT fk_note_participants_note FOREIGN KEY (note_id) REFERENCES notes (id) ON DELETE CASCADE,
  CONSTRAINT fk_note_participants_user FOREIGN KEY (user_id) REFERENCES users (id)
);

-- 노트 목록은 노트 ID 여러 개로 참여자를 한 번에 긁는다. uk가 (note_id, user_id) 순이라
-- note_id 단독 조회도 그 인덱스가 받아준다 — 별도 인덱스를 두지 않는다.
