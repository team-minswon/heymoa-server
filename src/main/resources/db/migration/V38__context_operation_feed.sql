-- 후보 operation 증분 피드(APP-497)의 커서 조회를 위해 note_id 를 비정규화한다.
-- 피드는 노트 하나의 operation 을 (created_at, run_id, output_ordinal) 순서로 당기는데,
-- note_id 가 runs 에만 있으면 매 페이지가 join 을 타고 커서 인덱스도 걸 수 없다.
--
-- 되돌리기: note_id 는 context_classification_runs.note_id 에서 온 사본이라 원본 유실이 없다.
-- 되돌리려면 새 마이그레이션으로 인덱스와 컬럼을 DROP 하면 된다.
ALTER TABLE context_operation_events
  ADD COLUMN note_id VARCHAR(13);

UPDATE context_operation_events e
   SET note_id = r.note_id
  FROM context_classification_runs r
 WHERE r.id = e.run_id;

ALTER TABLE context_operation_events
  ALTER COLUMN note_id SET NOT NULL,
  ADD CONSTRAINT fk_context_operation_events_note
    FOREIGN KEY (note_id) REFERENCES notes (id) ON DELETE CASCADE;

CREATE INDEX idx_context_operation_events_feed_cursor
  ON context_operation_events (note_id, created_at, run_id, output_ordinal);
