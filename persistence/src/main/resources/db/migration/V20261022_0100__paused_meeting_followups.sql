-- APP-1307 (PRO-67-I16). 중지 한 번마다 후속 조치(리마인더·자동 종료·안내 메일)의 일정을 한 행으로 기억한다.
-- 행을 만드는 것은 api 스케줄러의 스캔뿐이다. 중지 트랜잭션(녹음 정지·워치독 핫패스)에는 손대지 않는다.
--
-- 새 표 둘과 노트의 부분 인덱스 하나만 더한다. 기존 행의 값은 덮지 않는다.
-- 되돌리기: 두 표와 idx_notes_paused 를 DROP 하면 된다. 잃는 것은 후속 행(효과 판단의 정본)과 운영 플래그 값이다.

CREATE TABLE paused_meeting_followups
(
  id                       VARCHAR(13)                 NOT NULL,
  note_id                  VARCHAR(13)                 NOT NULL,
  -- 중지를 만든 세션(started_at 이 있는 마지막 세션). FK 를 걸지 않는다 — 세션도 노트와 함께 사라지고,
  -- 걸면 노트 삭제 CASCADE 사슬에 경로가 둘 생긴다
  pause_session_id         VARCHAR(13)                 NOT NULL,
  -- 그 세션 ended_at 의 사본. 워치독 중지는 닫은 시각이라 마지막 하트비트보다 75~105초쯤 늦다(그대로 쓴다)
  paused_at                TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  -- 그 세션 시작자, 없으면 회의 시작자. 둘 다 없으면 NULL 이고 소비 때 no_recipient 로 건너뛴다
  recipient_user_id        VARCHAR(13),
  reminder_due_at          TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  reminder_status          VARCHAR(10)                 NOT NULL DEFAULT 'PENDING',
  reminder_reason          VARCHAR(40),
  reminder_defer_reason    VARCHAR(20),
  reminder_next_attempt_at TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  reminder_queued_at       TIMESTAMP(6) WITH TIME ZONE,
  reminder_settled_at      TIMESTAMP(6) WITH TIME ZONE,
  base_auto_end_due_at     TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  auto_end_due_at          TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  -- 리마인더를 마감할 때 한 번 정한다. 그 전에는 NULL(아직 판정 안 함)
  auto_end_announced       BOOLEAN,
  auto_end_status          VARCHAR(10)                 NOT NULL DEFAULT 'PENDING',
  auto_end_reason          VARCHAR(40),
  auto_end_grace_at        TIMESTAMP(6) WITH TIME ZONE,
  auto_ended_at            TIMESTAMP(6) WITH TIME ZONE,
  -- 자동 종료가 ENDED 가 되는 트랜잭션에서 PENDING 이 된다. 그 전에는 NULL
  notice_status            VARCHAR(10),
  notice_reason            VARCHAR(40),
  notice_next_attempt_at   TIMESTAMP(6) WITH TIME ZONE,
  notice_queued_at         TIMESTAMP(6) WITH TIME ZONE,
  notice_settled_at        TIMESTAMP(6) WITH TIME ZONE,
  closed_at                TIMESTAMP(6) WITH TIME ZONE,
  closed_reason            VARCHAR(20),
  created_at               TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  updated_at               TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  CONSTRAINT pk_paused_meeting_followups PRIMARY KEY (id),
  -- 같은 중지를 두 번 읽어도 한 행이다. 노트 FK 의 선두 열 인덱스 요건(IndexCoverageIT)도 이것이 채운다
  CONSTRAINT uk_paused_meeting_followups_note_session UNIQUE (note_id, pause_session_id),
  CONSTRAINT fk_paused_meeting_followups_note FOREIGN KEY (note_id) REFERENCES notes (id) ON DELETE CASCADE,
  CONSTRAINT ck_paused_meeting_followups_reminder_status CHECK (reminder_status IN ('PENDING', 'SENT', 'SKIPPED')),
  -- 마감(SENT·SKIPPED)이면 마감 시각이 있고 아니면 없다. 이월은 마감이 아니다
  CONSTRAINT ck_paused_meeting_followups_reminder_settled
    CHECK ((reminder_status = 'PENDING') = (reminder_settled_at IS NULL)),
  CONSTRAINT ck_paused_meeting_followups_auto_end_status CHECK (auto_end_status IN ('PENDING', 'ENDED', 'SKIPPED')),
  CONSTRAINT ck_paused_meeting_followups_auto_ended CHECK ((auto_end_status = 'ENDED') = (auto_ended_at IS NOT NULL)),
  -- 기한은 뒤로만 움직인다. 줄어드는 갱신을 앱 코드(GREATEST)가 막고, 고정 기한 아래로는 DB 도 막는다
  CONSTRAINT ck_paused_meeting_followups_auto_end_due CHECK (auto_end_due_at >= base_auto_end_due_at),
  CONSTRAINT ck_paused_meeting_followups_notice_status
    CHECK (notice_status IS NULL OR notice_status IN ('PENDING', 'SENT', 'SKIPPED')),
  CONSTRAINT ck_paused_meeting_followups_notice_settled
    CHECK ((notice_status IS NULL OR notice_status = 'PENDING') = (notice_settled_at IS NULL)),
  CONSTRAINT ck_paused_meeting_followups_closed
    CHECK ((closed_at IS NULL AND closed_reason IS NULL)
      OR (closed_at IS NOT NULL AND closed_reason IN ('ended', 'superseded')))
);

-- 처리할 행만 담는다. 마감·닫힌 행은 빠지므로 행이 쌓여도 틱이 느려지지 않는다
CREATE INDEX idx_paused_meeting_followups_reminder_next
  ON paused_meeting_followups (reminder_next_attempt_at)
  WHERE closed_at IS NULL AND reminder_status = 'PENDING' AND reminder_queued_at IS NULL;

CREATE INDEX idx_paused_meeting_followups_auto_end_due
  ON paused_meeting_followups (auto_end_due_at)
  WHERE closed_at IS NULL AND auto_end_status = 'PENDING' AND reminder_status <> 'PENDING';

-- 후보 쿼리가 중지 상태 노트만 훑는다. notes 에는 프로젝트 기준 인덱스뿐이다
CREATE INDEX idx_notes_paused ON notes (id) WHERE meeting_status = 'PAUSED';

-- 재시작·배포 없이 바꾸는 켜짐 값. 틱과 소비자가 실행 직전에 읽는다. 행이 없으면 설정(meeting-followup.flag-defaults)이
-- 기본값이고 행이 있으면 행이 이긴다. 그래서 기본 행을 넣지 않는다 — 넣으면 설정의 기본값이 아무 뜻이 없어진다.
-- eligible_since 는 enabled 를 쓰지 않고 value_at 만 쓴다. 처음 실제로 켤 때 앱이 한 번 넣고 바꾸지 않는다
CREATE TABLE followup_operational_flags
(
  flag_key   VARCHAR(40)                 NOT NULL,
  enabled    BOOLEAN,
  value_at   TIMESTAMP(6) WITH TIME ZONE,
  updated_at TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  CONSTRAINT pk_followup_operational_flags PRIMARY KEY (flag_key),
  CONSTRAINT ck_followup_operational_flags_key
    CHECK (flag_key IN ('reminder_produce', 'reminder_consume', 'auto_end_execute', 'eligible_since'))
);
