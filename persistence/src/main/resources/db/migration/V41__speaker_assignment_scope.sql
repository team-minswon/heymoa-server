-- 화자 지정의 범위를 넓힌다
--
-- 둘을 한 번에 푼다. 같은 화면(전사)의 같은 메뉴가 내는 두 동작이고, 앞의 것만 열면
-- 「화자 둘을 같은 사람으로」는 되는데 「이 한 줄만 다른 사람으로」가 여전히 안 된다.
--
-- ─────────────────────────────────────────────────────────────────────────────
-- 되돌리기
--   DROP TABLE segment_speaker_assignments;
--   ALTER TABLE speaker_assignments
--     ADD CONSTRAINT uk_speaker_assignments_note_participant UNIQUE (note_id, participant_id);
--
-- **되돌리기 전에 중복을 지워야 한다.** 이 마이그레이션 뒤에 한 사람을 두 화자에 붙였다면
-- 유니크를 다시 걸 수 없다. 되돌릴 일이 생기면 그때 어느 화자를 남길지 사람이 골라야 한다.
-- ─────────────────────────────────────────────────────────────────────────────

-- ── 1. 한 사람이 여러 화자를 맡을 수 있다 ────────────────────────────────────
--
-- pyannote 가 한 사람을 여럿으로 쪼개는 일이 실제로 있다 — 3명 회의를 4명으로 나눈다.
-- 그때 사람이 할 수 있는 유일한 정정이 「화자 1과 화자 2는 같은 사람」인데, 유니크가
-- 그것을 막고 있었다. 새로 붙이면 앞 화자에서 조용히 떨어져 고칠수록 나빠졌다.

ALTER TABLE speaker_assignments
  DROP CONSTRAINT uk_speaker_assignments_note_participant;

-- **유니크를 떼면 그것이 데리고 있던 인덱스도 함께 사라진다.** Postgres 는 유니크 제약마다
-- 인덱스를 하나 만들어 두는데, 여기서는 그게 `(note_id, participant_id)` 였다.
-- 연동 병합의 `repointParticipant` 와 참여 기록 삭제의 FK cascade 가 `participant_id` 로
-- 찾으므로, 대체를 안 두면 그때마다 speaker_assignments 전체를 훑는다.
CREATE INDEX idx_speaker_assignments_participant ON speaker_assignments (participant_id);

-- ── 2. 발화 하나만 다른 사람으로 ─────────────────────────────────────────────
--
-- 라벨은 맞는데 그 줄 하나만 남의 말로 붙은 경우다. 라벨 전체를 옮기면 나머지가 전부
-- 틀리므로 라벨과 별개의 자리가 있어야 한다.

CREATE TABLE segment_speaker_assignments
(
  id                VARCHAR(13)                 NOT NULL,
  note_id           VARCHAR(13)                 NOT NULL,
  segment_id        VARCHAR(13)                 NOT NULL,

  -- **`speaker_assignments` 와 달리 NOT NULL 이다.** 저기서 NULL 은 「참석자 중에 없다」로
  -- 사람이 확정한 값인데, 발화 단위에는 그 개념이 없다. 행이 없으면 「라벨을 따른다」,
  -- 있으면 「이 사람」 — 두 상태뿐이라 세 번째 값을 둘 자리가 없다.
  -- 개별 지정 해제는 이 행을 지우는 것이다.
  participant_id    VARCHAR(13)                 NOT NULL,

  edited_by_user_id VARCHAR(13)                 NOT NULL,
  created_at        TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  updated_at        TIMESTAMP(6) WITH TIME ZONE NOT NULL,

  CONSTRAINT pk_segment_speaker_assignments PRIMARY KEY (id),
  CONSTRAINT fk_segment_speaker_assignments_note
    FOREIGN KEY (note_id) REFERENCES notes (id) ON DELETE CASCADE,
  CONSTRAINT fk_segment_speaker_assignments_segment
    FOREIGN KEY (segment_id) REFERENCES transcript_segments (id) ON DELETE CASCADE,
  -- 참여 기록이 사라지면 같이 사라진다. `speaker_assignments` 와 같은 규칙이다 —
  -- 참석자에서 빠진 사람이 전사에 이름만 남는 일이 없어야 한다.
  CONSTRAINT fk_segment_speaker_assignments_participant
    FOREIGN KEY (participant_id) REFERENCES note_participants (id) ON DELETE CASCADE,
  CONSTRAINT fk_segment_speaker_assignments_editor
    FOREIGN KEY (edited_by_user_id) REFERENCES users (id),
  -- 발화 하나에 지정 하나. note_id 를 안 넣는다 — 발화는 노트 하나에만 속하므로
  -- 복합으로 걸면 같은 발화에 노트만 다른 행이 들어갈 자리를 남기는 셈이다.
  CONSTRAINT uk_segment_speaker_assignments_segment UNIQUE (segment_id)
);

-- 전사 한 장을 그릴 때 노트로 한 번에 긁는다
CREATE INDEX idx_segment_speaker_assignments_note ON segment_speaker_assignments (note_id);
-- 연동이 이 컬럼으로 벌크 UPDATE 하고, 참여 기록 삭제의 FK cascade 도 같은 컬럼을 탄다.
-- PostgreSQL 은 FK 하위 컬럼 인덱스를 자동으로 안 만든다 — 없으면 둘 다 전체 스캔이다.
CREATE INDEX idx_segment_speaker_assignments_participant
  ON segment_speaker_assignments (participant_id);
