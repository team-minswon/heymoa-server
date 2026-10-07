-- 회의 축 좌표와 오디오 오브젝트 (APP-414)
--
-- 지금 전사 좌표는 **세션 기준**이라 세션이 바뀔 때마다 00:00 으로 되돌아간다. 다세션 노트는
-- 화면에서 1시간짜리 세션과 35분짜리 세션이 겹쳐 그려진다 (2026-08-17 운영 실측: 전사 있는
-- 노트 37개 중 21개가 다세션).
--
-- 이 마이그레이션이 좌표를 **회의 기준**으로 옮기고, 소리를 남길 자리를 만든다.
--
-- spec: docs repo projects/PRO-31-실시간-전사/spec/APP-414/spec.md
--
-- ─────────────────────────────────────────────────────────────────────────────
-- 되돌리기 (Flyway 커뮤니티판에는 undo 가 없다. 손으로 돌린다)
--
--   -- transcript_segments.transcription_session_id 가 남으므로 역산된다
--   UPDATE transcript_segments g
--      SET started_at_ms = g.started_at_ms - s.note_offset_ms,
--          ended_at_ms   = g.ended_at_ms   - s.note_offset_ms
--     FROM transcription_sessions s
--    WHERE s.id = g.transcription_session_id;
--
--   -- sequence 는 세션 내 순서로 되돌린다
--   WITH renumbered AS (
--     SELECT id, row_number() OVER (
--              PARTITION BY transcription_session_id ORDER BY started_at_ms, id
--            ) AS seq
--       FROM transcript_segments
--   )
--   UPDATE transcript_segments g SET sequence = r.seq FROM renumbered r WHERE r.id = g.id;
--
--   ALTER TABLE transcript_segments DROP COLUMN note_id, DROP COLUMN utterance_id, DROP COLUMN tokens;
--   ALTER TABLE transcript_segments DROP CONSTRAINT uk_transcript_segments_note_sequence;
--   ALTER TABLE transcript_segments ADD CONSTRAINT uk_transcript_segments_session_sequence
--     UNIQUE (transcription_session_id, sequence);
--   DROP TABLE audio_objects;
--   ALTER TABLE transcription_sessions DROP COLUMN sample_rate, ... ;
--   ALTER TABLE notes DROP COLUMN recording_seal, DROP COLUMN audio_retained;
-- ─────────────────────────────────────────────────────────────────────────────

-- ── 1. 확장 ──────────────────────────────────────────────────────────────────

ALTER TABLE notes
  ADD COLUMN recording_seal VARCHAR(16),
  -- 옛 노트는 전사만 있고 소리가 없다. 「COMPLETE 인데 조립은 못 한다」가 정상 조합이다.
  ADD COLUMN audio_retained BOOLEAN NOT NULL DEFAULT FALSE;

ALTER TABLE notes
  ADD CONSTRAINT ck_notes_recording_seal
    CHECK (recording_seal IS NULL OR recording_seal IN ('COMPLETE', 'TRUNCATED'));

-- recording_manifest 를 두지 않는다. audio_objects 가 불변이라 다시 읽으면 같은 답이고,
-- 봉인은 「이제 그만 기다린다」는 판정이지 불변 행의 사본이 아니다.

-- generation(세대 펜싱) 컬럼을 두지 않는다. 한 세션의 쓰는 사람은 처음부터 끝까지 하나다 —
-- 세션은 그 브라우저의 WebSocket 에 묶여 있고, 서버가 죽으면 소켓이 끊기고 브라우저는 새
-- 세션을 연다. 인계가 없으니 펜싱할 대상도 없다. 나중에 워치독이 세션을 대신 닫게 되어도
-- 카운터는 안 필요하다 — `WHERE status = 'ACTIVE'` 조건부 UPDATE 면 된다.
ALTER TABLE transcription_sessions
  ADD COLUMN sample_rate           INT,
  ADD COLUMN channel_count         INT,
  -- 회의 축에서 이 세션이 시작한 자리
  ADD COLUMN note_offset_ms        BIGINT,
  -- 소리가 있는 샘플 수. 받은 바이트 ÷ 2
  ADD COLUMN audio_samples         BIGINT,
  -- 회의 축 길이. audio_samples + 그 안의 공백. 차이가 그 세션이 잃은 소리다
  ADD COLUMN capture_span_samples  BIGINT,
  ADD COLUMN final_chunk_seq       INT,
  ADD COLUMN anchor_at             TIMESTAMP(6) WITH TIME ZONE,
  ADD COLUMN anchor_uncertainty_ms BIGINT,
  -- 워치독이 읽는다
  ADD COLUMN last_chunk_at         TIMESTAMP(6) WITH TIME ZONE;

ALTER TABLE transcription_sessions
  ADD CONSTRAINT ck_transcription_sessions_samples
    CHECK (audio_samples IS NULL OR capture_span_samples IS NULL
           OR capture_span_samples >= audio_samples);

ALTER TABLE transcript_segments
  -- 소속이 세션 → 노트로 옮겨진다
  ADD COLUMN note_id      VARCHAR(13),
  -- partial 을 이어 붙일 키
  ADD COLUMN utterance_id VARCHAR(13),
  -- 원본 토큰. 단어별 시각과 confidence. 별도 표를 만들지 않는다 —
  -- 행마다 토큰 수십 개를 쓰면 쓰기가 그만큼 늘고 읽을 때 조립해야 한다
  ADD COLUMN tokens       JSONB,
  -- PRO-32 가 회의 뒤에 채운다. 겹침이 0이면 NULL 로 남는다
  ADD COLUMN speaker_label VARCHAR(8);

-- started_at_ms · ended_at_ms 의 의미가 세션 기준 → 회의 기준으로 바뀐다.
-- sequence 의 범위도 세션 내 → 노트 내로 바뀐다.
-- uncertainty_ms 를 두지 않는다 — captureSamples 로 좌표가 정확해졌다.

-- ── 2. 신설 ──────────────────────────────────────────────────────────────────

CREATE TABLE audio_objects
(
  id                       VARCHAR(13)                 NOT NULL,
  transcription_session_id VARCHAR(13)                 NOT NULL,
  object_seq               INT                         NOT NULL,
  -- `notes/{noteId}/sessions/{sessionId}/{objectSeq}`. 세션당 쓰는 사람이 하나뿐이라
  -- 세대 구분자가 없다. 조건부 PUT(If-None-Match: *) 은 남긴다 — 이제 412 가 나면 버그다
  s3_key                   TEXT                        NOT NULL,
  bytes                    BIGINT                      NOT NULL,
  checksum                 TEXT                        NOT NULL,
  first_chunk_seq          INT                         NOT NULL,
  last_chunk_seq           INT                         NOT NULL,
  -- 캡처 축에서 이 오브젝트가 시작한 자리. 오브젝트 사이의 빈칸이 공백이다
  capture_start_samples    BIGINT                      NOT NULL,
  state                    VARCHAR(16)                 NOT NULL,
  created_at               TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  updated_at               TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  CONSTRAINT pk_audio_objects PRIMARY KEY (id),
  CONSTRAINT fk_audio_objects_session
    FOREIGN KEY (transcription_session_id) REFERENCES transcription_sessions (id),
  CONSTRAINT uk_audio_objects_s3_key UNIQUE (s3_key),
  CONSTRAINT uk_audio_objects_session_seq UNIQUE (transcription_session_id, object_seq),
  -- 홀수 바이트는 잘린 샘플이다
  CONSTRAINT ck_audio_objects_bytes_even CHECK (bytes % 2 = 0),
  CONSTRAINT ck_audio_objects_bytes CHECK (bytes > 0),
  CONSTRAINT ck_audio_objects_chunk_range CHECK (last_chunk_seq >= first_chunk_seq),
  CONSTRAINT ck_audio_objects_state CHECK (state IN ('PENDING', 'UPLOADED', 'COMMITTED'))
);

-- 공백 유도가 이 순서로 훑는다
CREATE INDEX idx_audio_objects_session_capture
  ON audio_objects (transcription_session_id, capture_start_samples);

-- ── 3. 기존 데이터를 회의 축으로 옮긴다 ──────────────────────────────────────
--
-- 지우지 않는다. meeting_item_evidence 718건이 transcript_segment_id 를 참조하므로
-- 삭제하면 근거가 CASCADE 로 함께 사라진다.
--
--   note_offset_ms(N) = Σ (session_i.ended_at − session_i.started_at)  for i < N
--
-- **세션 길이만 더하고 사이는 안 더한다** — 중지는 회의 축에서 제외다. 그래서 세션
-- 사이가 2.5일이어도 좌표가 안 부풀려진다.

WITH ordered AS (
  SELECT id,
         note_id,
         started_at,
         COALESCE(
           EXTRACT(EPOCH FROM (ended_at - started_at)) * 1000, 0
         )::BIGINT AS duration_ms
    FROM transcription_sessions
   WHERE started_at IS NOT NULL
),
offsets AS (
  SELECT id,
         note_id,
         started_at,
         COALESCE(
           SUM(duration_ms) OVER (
             PARTITION BY note_id ORDER BY started_at, id
             ROWS BETWEEN UNBOUNDED PRECEDING AND 1 PRECEDING
           ), 0
         ) AS note_offset_ms
    FROM ordered
)
UPDATE transcription_sessions s
   SET note_offset_ms = o.note_offset_ms,
       -- 회의 축의 원점이 되는 실제 시각. 첫 세션은 자기 시작, 나머지도 자기 시작이다
       anchor_at      = o.started_at
  FROM offsets o
 WHERE o.id = s.id;

-- 시작한 적 없는 세션은 축에 자리가 없다
UPDATE transcription_sessions SET note_offset_ms = 0 WHERE note_offset_ms IS NULL;

-- 발화의 소속을 노트로 옮긴다
UPDATE transcript_segments g
   SET note_id = s.note_id
  FROM transcription_sessions s
 WHERE s.id = g.transcription_session_id;

-- 좌표를 회의 축으로 민다. **id 를 안 건드린다** — 근거가 끊긴다
UPDATE transcript_segments g
   SET started_at_ms = g.started_at_ms + s.note_offset_ms,
       ended_at_ms   = g.ended_at_ms   + s.note_offset_ms
  FROM transcription_sessions s
 WHERE s.id = g.transcription_session_id
   AND s.note_offset_ms IS NOT NULL;

-- 노트 내 순서로 다시 번호를 매긴다.
-- **옛 유니크를 먼저 내린다** — Postgres 는 비-deferrable 유니크를 행마다 검사하므로
-- 번호를 옮기는 중간 상태에서 충돌한다.
ALTER TABLE transcript_segments DROP CONSTRAINT uk_transcript_segments_session_sequence;

WITH renumbered AS (
  SELECT g.id,
         row_number() OVER (
           PARTITION BY g.note_id ORDER BY g.started_at_ms, s.started_at, g.sequence, g.id
         ) AS seq
    FROM transcript_segments g
    JOIN transcription_sessions s ON s.id = g.transcription_session_id
)
UPDATE transcript_segments g
   SET sequence = r.seq
  FROM renumbered r
 WHERE r.id = g.id;

ALTER TABLE transcript_segments
  ALTER COLUMN note_id SET NOT NULL,
  ADD CONSTRAINT uk_transcript_segments_note_sequence UNIQUE (note_id, sequence),
  -- 노트를 지우면 발화도 함께 간다. 지금도 세션 경유로 그랬고, 이 FK 가 그 경로를 막으면
  -- 노트 삭제가 통째로 실패한다.
  ADD CONSTRAINT fk_transcript_segments_note
    FOREIGN KEY (note_id) REFERENCES notes (id) ON DELETE CASCADE;

CREATE INDEX idx_transcript_segments_note_started
  ON transcript_segments (note_id, started_at_ms);

-- 봉인: 옛 회의는 전사가 끝까지 있으므로 COMPLETE 다. 소리는 없다(audio_retained=FALSE).
UPDATE notes n
   SET recording_seal = 'COMPLETE'
 WHERE EXISTS (SELECT 1 FROM transcript_segments g WHERE g.note_id = n.id);

-- 공백 행은 안 만든다. 옛 데이터는 end_reason 이 있어도 「사람이 눌러 멈춤」과
-- 「끊겨서 죽음」이 안 갈린다. 좌표는 안전하다 — 중지가 축에서 빠지기 때문이다.
