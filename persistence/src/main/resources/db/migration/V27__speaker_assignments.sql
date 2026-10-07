-- 화자에 참석자를 연결한다 (APP-421)
--
-- spec: docs repo projects/PRO-32-화자-분리/spec/APP-421/spec.md
--
-- ─────────────────────────────────────────────────────────────────────────────
-- 되돌리기
--   DROP TABLE speaker_assignments;
--
-- **기존 행의 값을 안 덮는다.** 새 표 하나뿐이라 원본이 사라지는 자리가 없다.
-- ─────────────────────────────────────────────────────────────────────────────

CREATE TABLE speaker_assignments
(
  id                  VARCHAR(13)                 NOT NULL,
  note_id             VARCHAR(13)                 NOT NULL,
  -- 정규화된 화자 라벨. diarization_turns.speaker_label 과 같은 값이다
  speaker_label       VARCHAR(8)                  NOT NULL,

  -- **계정이 아니라 이 회의의 참여 기록을 가리킨다.** 나중에 계정 없는 외부 참석자를
  -- 열 때 note_participants.user_id 만 nullable 로 내리면 되고 여기는 안 바뀐다.
  --
  -- NULL 은 「모르겠다」가 아니라 **「참석자 중에 없다」로 사람이 확정한 것**이다.
  -- 미결정은 이 행이 아예 없는 것으로 표현된다 — 되돌릴 값을 따로 두면 「아직 안 봤다」와
  -- 「봤는데 모르는 사람이다」가 같은 값이 되어 남은 화자를 셀 수 없다.
  participant_id      VARCHAR(13),

  -- 누가 언제 정했나. 늦게 온 기계 결과가 사람 정정을 덮지 못하게 하는 근거다
  edited_by_user_id   VARCHAR(13)                 NOT NULL,
  created_at          TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  updated_at          TIMESTAMP(6) WITH TIME ZONE NOT NULL,

  CONSTRAINT pk_speaker_assignments PRIMARY KEY (id),
  CONSTRAINT fk_speaker_assignments_note FOREIGN KEY (note_id) REFERENCES notes (id) ON DELETE CASCADE,
  CONSTRAINT fk_speaker_assignments_participant
    FOREIGN KEY (participant_id) REFERENCES note_participants (id) ON DELETE CASCADE,
  CONSTRAINT fk_speaker_assignments_editor FOREIGN KEY (edited_by_user_id) REFERENCES users (id),
  -- 화자 하나에 연결 하나
  CONSTRAINT uk_speaker_assignments_note_label UNIQUE (note_id, speaker_label),
  -- **한 사람이 두 화자일 수 없다.** 새로 붙이면 이전 화자에서 떨어뜨린다
  CONSTRAINT uk_speaker_assignments_note_participant UNIQUE (note_id, participant_id)
);

CREATE INDEX idx_speaker_assignments_note ON speaker_assignments (note_id);
