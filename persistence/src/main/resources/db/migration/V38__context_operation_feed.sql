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

CREATE INDEX idx_context_candidate_revisions_operation
  ON context_candidate_revisions (run_id, output_ordinal);

CREATE INDEX idx_context_candidate_evidence_operation
  ON context_candidate_evidence (run_id, output_ordinal);
