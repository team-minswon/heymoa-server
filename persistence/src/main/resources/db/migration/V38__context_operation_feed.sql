-- 후보 operation 증분 피드(APP-497)의 커서 조회를 위한 보강이다.
--
-- note_id: 피드는 노트 하나의 operation 을 순서대로 당기는데, note_id 가 runs 에만 있으면
-- 매 페이지가 join 을 타고 커서 인덱스도 걸 수 없다. runs.note_id 의 사본이라 원본 유실이 없다.
--
-- feed_seq: 커서 키다. created_at 을 쓰지 않는 이유 — 값이 애플리케이션 wall clock 이라
-- 인스턴스 간 시계가 어긋나거나 시계가 뒤로 가면 나중에 커밋된 행이 이전 커서보다 작은
-- 값을 달고 영구히 숨는다. 시퀀스는 INSERT 시점(노트 락 획득 후)에 뽑혀 노트 안에서
-- 커밋 순서와 일치한다.
--
-- 기존 행 backfill 순서는 (created_at, run_id, output_ordinal) 이다. wall clock 을 신뢰하는
-- 이유: 지금까지의 배포는 단일 컨테이너(deploy/app/compose.yml, heymoa-app 하나)라 기존 행은
-- 전부 한 인스턴스의 한 시계가 노트 락 아래 순서대로 쓴 것이고, 인스턴스 간 시계 어긋남이
-- 존재한 적이 없다. 다른 순서 근거(커밋 순서 기록)는 데이터에 남아 있지 않다.
-- 값을 덮는 UPDATE 는 새 컬럼 채우기뿐이다. 되돌리려면 새 마이그레이션으로
-- 인덱스·제약·컬럼·시퀀스를 DROP 하면 된다.
ALTER TABLE context_operation_events
  ADD COLUMN note_id VARCHAR(13),
  ADD COLUMN feed_seq BIGINT;

UPDATE context_operation_events e
   SET note_id = r.note_id
  FROM context_classification_runs r
 WHERE r.id = e.run_id;

WITH ordered AS (
  SELECT run_id, output_ordinal,
         row_number() OVER (ORDER BY created_at, run_id, output_ordinal) AS rn
    FROM context_operation_events
)
UPDATE context_operation_events e
   SET feed_seq = o.rn
  FROM ordered o
 WHERE o.run_id = e.run_id AND o.output_ordinal = e.output_ordinal;

CREATE SEQUENCE context_operation_events_feed_seq AS BIGINT
  OWNED BY context_operation_events.feed_seq;

SELECT setval(
  'context_operation_events_feed_seq',
  COALESCE((SELECT MAX(feed_seq) FROM context_operation_events), 0) + 1,
  false
);

ALTER TABLE context_operation_events
  ALTER COLUMN note_id SET NOT NULL,
  ALTER COLUMN feed_seq SET NOT NULL,
  ALTER COLUMN feed_seq SET DEFAULT nextval('context_operation_events_feed_seq'),
  ADD CONSTRAINT fk_context_operation_events_note
    FOREIGN KEY (note_id) REFERENCES notes (id) ON DELETE CASCADE,
  ADD CONSTRAINT uk_context_operation_events_feed_seq UNIQUE (feed_seq);

CREATE INDEX idx_context_operation_events_feed_cursor
  ON context_operation_events (note_id, feed_seq);

-- 피드가 페이지마다 (run_id, output_ordinal) 로 하위 표를 뒤진다. PostgreSQL 은 FK 에
-- 인덱스를 자동으로 안 만들므로 없으면 이력이 쌓일수록 전체 스캔이 된다.
CREATE INDEX idx_context_candidate_revisions_operation
  ON context_candidate_revisions (run_id, output_ordinal);

CREATE INDEX idx_context_candidate_evidence_operation
  ON context_candidate_evidence (run_id, output_ordinal);
