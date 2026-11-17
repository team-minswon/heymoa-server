ALTER TABLE transcript_analysis_runs
  ADD COLUMN published_at TIMESTAMP(6) WITH TIME ZONE;

UPDATE transcript_analysis_runs r
   SET published_at = o.published_at
  FROM context_outbox_events o
 WHERE o.run_id = r.id
   AND o.change_id IS NULL
   AND o.failed_at IS NULL
   AND o.published_at IS NOT NULL;

CREATE INDEX idx_transcript_analysis_runs_unpublished
  ON transcript_analysis_runs (completed_at, id)
  WHERE completed_at IS NOT NULL AND rejection_reason IS NULL AND published_at IS NULL;

DROP TABLE context_outbox_events;
