-- 화자 분리 (APP-419)
--
-- 봉인된 회의의 조각을 이어 붙여 pyannote 에 보내고 그 결과를 받는다.
--
-- spec: docs repo projects/PRO-32-화자-분리/spec/APP-419/spec.md
--
-- ─────────────────────────────────────────────────────────────────────────────
-- 되돌리기 (Flyway 커뮤니티판에는 undo 가 없다. 손으로 돌린다)
--
--   DROP TABLE diarization_turns;
--   DROP TABLE diarization_jobs;
--   ALTER TABLE notes
--     DROP COLUMN merged_s3_key, DROP COLUMN merged_samples, DROP COLUMN merged_resampled;
--
-- **기존 행의 값을 덮지 않는다.** 전부 새 열과 새 표라 원본이 사라지는 자리가 없다.
-- ─────────────────────────────────────────────────────────────────────────────

-- ── 1. 잡 ────────────────────────────────────────────────────────────────────
--
-- **행이 큐다.** SQS 를 안 쓴다 — analysis_jobs 와 같은 패턴이고 ADR 0006 이 근거다.

CREATE TABLE diarization_jobs
(
  id                VARCHAR(13)                 NOT NULL,
  note_id           VARCHAR(13)                 NOT NULL,

  -- **진행 단계와 결과를 두 열로 가른다.** 한 열이면 「업체가 실패했지만 확인 대기까지
  -- 왔다」를 적을 자리가 없고, 그러면 실패했다는 사실이 사라진다.
  -- `AWAITING_REVIEW + FAILED` 가 정상 조합이다.
  stage             VARCHAR(16)                 NOT NULL,
  outcome           VARCHAR(16),

  -- 조립이 만든 것. 여기까지 왔으면 다시 조립할 필요가 없다
  merged_s3_key     TEXT,
  merged_samples    BIGINT,
  -- 세션 간 샘플레이트가 달라 리샘플했나. 좌표를 의심할 때 먼저 보는 값이다
  merged_resampled  BOOLEAN                     NOT NULL DEFAULT FALSE,

  -- **응답을 받는 즉시 쓴다.** 결과 보존이 24시간이라 이 값이 없으면 복구가 불가능하다
  provider_job_id   TEXT,
  submitted_at      TIMESTAMP(6) WITH TIME ZONE,

  -- 죽은 서버의 잡이 돌아오는 길. 만료된 lease 를 다시 집는 것이 재개 경로다
  lease_owner       TEXT,
  lease_expires_at  TIMESTAMP(6) WITH TIME ZONE,

  failure_reason    TEXT,
  created_at        TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  updated_at        TIMESTAMP(6) WITH TIME ZONE NOT NULL,

  CONSTRAINT pk_diarization_jobs PRIMARY KEY (id),
  CONSTRAINT fk_diarization_jobs_note FOREIGN KEY (note_id) REFERENCES notes (id) ON DELETE CASCADE,
  -- 노트당 잡 하나. 중복 발행이 곧 중복 과금이다
  CONSTRAINT uk_diarization_jobs_note UNIQUE (note_id),
  CONSTRAINT ck_diarization_jobs_stage
    CHECK (stage IN ('READY', 'ASSEMBLING', 'SUBMITTED', 'AWAITING_REVIEW', 'CONFIRMED')),
  CONSTRAINT ck_diarization_jobs_outcome
    CHECK (outcome IS NULL OR outcome IN ('SUCCEEDED', 'FAILED')),
  CONSTRAINT ck_diarization_jobs_merged_samples CHECK (merged_samples IS NULL OR merged_samples > 0)
);

-- 스케줄러가 이 순서로 훑는다 — 집을 수 있는 것과 만료된 lease
CREATE INDEX idx_diarization_jobs_pickup ON diarization_jobs (stage, lease_expires_at, created_at);
-- 워치독이 제출된 지 오래된 것을 찾는다
CREATE INDEX idx_diarization_jobs_submitted ON diarization_jobs (submitted_at) WHERE provider_job_id IS NOT NULL;

-- ── 2. turn ──────────────────────────────────────────────────────────────────
--
-- **회의 축으로 변환해서 저장한다.** 조인마다 변환하면 한 번 빠뜨렸을 때 조용히 틀린다.

CREATE TABLE diarization_turns
(
  id                  VARCHAR(13)                 NOT NULL,
  diarization_job_id  VARCHAR(13)                 NOT NULL,
  note_id             VARCHAR(13)                 NOT NULL,
  -- 업체가 준 라벨을 정규화한 것. `speaker_assignments`(APP-421) 가 이 값을 가리킨다
  speaker_label       VARCHAR(8)                  NOT NULL,
  started_at_ms       BIGINT                      NOT NULL,
  ended_at_ms         BIGINT                      NOT NULL,
  created_at          TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  updated_at          TIMESTAMP(6) WITH TIME ZONE NOT NULL,

  CONSTRAINT pk_diarization_turns PRIMARY KEY (id),
  -- **job_id 가 멱등 키다.** 재시도로 새 잡이 돌아도 옛 turn 과 안 섞인다
  CONSTRAINT fk_diarization_turns_job
    FOREIGN KEY (diarization_job_id) REFERENCES diarization_jobs (id) ON DELETE CASCADE,
  CONSTRAINT fk_diarization_turns_note FOREIGN KEY (note_id) REFERENCES notes (id) ON DELETE CASCADE,
  CONSTRAINT ck_diarization_turns_span CHECK (ended_at_ms >= started_at_ms),
  CONSTRAINT ck_diarization_turns_start CHECK (started_at_ms >= 0)
);

-- 발화와의 겹침을 계산할 때 이 순서로 훑는다 (APP-420)
CREATE INDEX idx_diarization_turns_note_span ON diarization_turns (note_id, started_at_ms, ended_at_ms);
