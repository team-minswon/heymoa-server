DELETE FROM context_classification_runs WHERE from_sequence IS NULL;

ALTER TABLE context_classification_runs
  ADD COLUMN drop_reasons TEXT[] NOT NULL DEFAULT '{}',
  ADD COLUMN completed_at TIMESTAMP(6) WITH TIME ZONE;

UPDATE context_classification_runs r
   SET drop_reasons = d.reasons
  FROM (SELECT run_id, array_agg(reason ORDER BY output_ordinal) AS reasons
          FROM context_run_drops
         GROUP BY run_id) d
 WHERE d.run_id = r.id;

UPDATE context_classification_runs SET completed_at = applied_at;

ALTER TABLE context_operation_events
  ADD COLUMN source_proposal_id VARCHAR(13),
  ADD COLUMN source_revision BIGINT,
  ADD COLUMN metadata JSONB NOT NULL DEFAULT '{}',
  ADD COLUMN updated_at TIMESTAMP(6) WITH TIME ZONE;
UPDATE context_operation_events SET updated_at = created_at;
ALTER TABLE context_operation_events ALTER COLUMN updated_at SET NOT NULL;

UPDATE context_operation_events e
   SET source_proposal_id = l.candidate_id,
       source_revision = l.candidate_revision
  FROM context_operation_revision_links l
 WHERE l.run_id = e.run_id
   AND l.output_ordinal = e.output_ordinal
   AND l.revision_role = 'FROM';

UPDATE context_operation_events e
   SET source_proposal_id = r.candidate_id,
       source_revision = r.revision_no
  FROM context_candidate_evidence ev
  JOIN context_candidate_revisions r ON r.id = ev.candidate_revision_id
 WHERE ev.run_id = e.run_id
   AND ev.output_ordinal = e.output_ordinal
   AND e.operation = 'REAFFIRM';

DELETE FROM context_operation_events WHERE operation = 'REAFFIRM' AND source_proposal_id IS NULL;

ALTER TABLE context_candidate_revisions
  ADD COLUMN origin_change_id BIGINT,
  ADD COLUMN metadata JSONB NOT NULL DEFAULT '{}';

UPDATE context_candidate_revisions r
   SET origin_change_id = e.feed_seq
  FROM context_operation_events e
 WHERE e.run_id = r.run_id
   AND e.output_ordinal = r.output_ordinal;

ALTER TABLE context_candidate_evidence
  ADD COLUMN proposal_id VARCHAR(13),
  ADD COLUMN revision BIGINT,
  ADD COLUMN origin_change_id BIGINT,
  ADD COLUMN metadata JSONB NOT NULL DEFAULT '{}';

UPDATE context_candidate_evidence ev
   SET proposal_id = r.candidate_id,
       revision = r.revision_no
  FROM context_candidate_revisions r
 WHERE r.id = ev.candidate_revision_id;

UPDATE context_candidate_evidence ev
   SET origin_change_id = e.feed_seq
  FROM context_operation_events e
 WHERE e.run_id = ev.run_id
   AND e.output_ordinal = ev.output_ordinal;

ALTER TABLE context_outbox_events
  ADD COLUMN change_id BIGINT;

UPDATE context_outbox_events o
   SET change_id = e.feed_seq
  FROM context_operation_events e
 WHERE e.run_id = o.run_id
   AND e.output_ordinal = o.output_ordinal;

DROP TABLE context_resolution_results;
DROP TABLE context_resolutions;
DROP TABLE context_run_drops;
DROP TABLE context_operation_revision_links;
DROP TABLE context_candidate_anchors;
DROP TABLE context_candidates CASCADE;

ALTER TABLE context_operation_events DROP CONSTRAINT fk_context_operation_events_run;
ALTER TABLE context_candidate_revisions
  DROP CONSTRAINT fk_context_candidate_revisions_run,
  DROP CONSTRAINT fk_context_candidate_revisions_operation;
ALTER TABLE context_candidate_evidence
  DROP CONSTRAINT fk_context_candidate_evidence_run,
  DROP CONSTRAINT fk_context_candidate_evidence_operation,
  DROP CONSTRAINT fk_context_candidate_evidence_revision;
ALTER TABLE context_outbox_events
  DROP CONSTRAINT fk_context_outbox_events_run,
  DROP CONSTRAINT fk_context_outbox_events_operation,
  DROP CONSTRAINT uk_context_outbox_events_operation;
ALTER TABLE context_classification_batch_outbox_events
  DROP CONSTRAINT fk_context_classification_batch_outbox_events_run;

UPDATE context_operation_events e SET run_id = r.run_key
  FROM context_classification_runs r WHERE r.id = e.run_id;
UPDATE context_outbox_events o SET run_id = r.run_key
  FROM context_classification_runs r WHERE r.id = o.run_id;
UPDATE context_classification_batch_outbox_events o SET run_id = r.run_key
  FROM context_classification_runs r WHERE r.id = o.run_id;

ALTER TABLE context_classification_runs
  DROP CONSTRAINT pk_context_classification_runs,
  DROP CONSTRAINT uk_context_classification_runs_run_key;
UPDATE context_classification_runs SET id = run_key;

ALTER TABLE context_classification_runs RENAME TO transcript_analysis_runs;
ALTER TABLE transcript_analysis_runs RENAME COLUMN from_sequence TO start_sequence;
ALTER TABLE transcript_analysis_runs RENAME COLUMN to_sequence TO end_sequence;
ALTER TABLE transcript_analysis_runs RENAME CONSTRAINT fk_context_classification_runs_note TO fk_transcript_analysis_runs_note;
ALTER INDEX idx_context_classification_runs_note_created RENAME TO idx_transcript_analysis_runs_note_created;

ALTER TABLE transcript_analysis_runs
  DROP COLUMN run_key,
  DROP COLUMN payload_hash,
  DROP COLUMN snapshot_key,
  DROP COLUMN raw_delta_saturated,
  DROP COLUMN semantic_unit_saturated,
  DROP COLUMN status,
  DROP COLUMN applied_count,
  DROP COLUMN applied_semantic_unit_count,
  DROP COLUMN applied_at,
  DROP COLUMN drop_count,
  DROP COLUMN candidate_ids_json,
  DROP COLUMN terminal_http_status,
  DROP COLUMN terminal_error_code,
  DROP COLUMN terminal_body,
  ALTER COLUMN start_sequence SET NOT NULL,
  ALTER COLUMN end_sequence SET NOT NULL,
  ADD CONSTRAINT pk_transcript_analysis_runs PRIMARY KEY (id),
  ADD CONSTRAINT ck_transcript_analysis_runs_range CHECK (start_sequence > 0 AND end_sequence >= start_sequence);

ALTER TABLE context_operation_events RENAME TO proposal_changes;
ALTER TABLE proposal_changes
  DROP CONSTRAINT pk_context_operation_events,
  DROP CONSTRAINT uk_context_operation_events_feed_seq,
  DROP COLUMN output_ordinal;
ALTER TABLE proposal_changes RENAME COLUMN feed_seq TO id;
ALTER SEQUENCE context_operation_events_feed_seq RENAME TO proposal_changes_id_seq;
ALTER TABLE proposal_changes RENAME CONSTRAINT fk_context_operation_events_note TO fk_proposal_changes_note;
ALTER TABLE proposal_changes
  ADD CONSTRAINT pk_proposal_changes PRIMARY KEY (id),
  ADD CONSTRAINT fk_proposal_changes_run
    FOREIGN KEY (run_id) REFERENCES transcript_analysis_runs (id) ON DELETE CASCADE;
DROP INDEX idx_context_operation_events_feed_cursor;
CREATE INDEX idx_proposal_changes_note_cursor ON proposal_changes (note_id, id);

ALTER TABLE context_candidate_revisions RENAME TO proposals;
ALTER TABLE proposals
  RENAME CONSTRAINT pk_context_candidate_revisions TO pk_proposals;
ALTER TABLE proposals
  RENAME CONSTRAINT uk_context_candidate_revisions_candidate_no TO uk_proposals_revision;
ALTER TABLE proposals
  DROP CONSTRAINT ck_context_candidate_revisions_origin,
  DROP CONSTRAINT ck_context_candidate_revisions_status;
DROP INDEX idx_context_candidate_revisions_operation;

ALTER TABLE proposals
  DROP COLUMN origin,
  DROP COLUMN actor_type,
  DROP COLUMN actor_id,
  DROP COLUMN source_run_key,
  DROP COLUMN workspace_id,
  DROP COLUMN project_id,
  DROP COLUMN note_id,
  DROP COLUMN last_evidence_sequence,
  DROP COLUMN ai_semantic_revision_count,
  DROP COLUMN revision_source,
  DROP COLUMN run_id,
  DROP COLUMN output_ordinal,
  DROP COLUMN operation;
ALTER TABLE proposals RENAME COLUMN candidate_id TO proposal_id;
ALTER TABLE proposals RENAME COLUMN revision_no TO revision;
ALTER TABLE proposals RENAME COLUMN created_sequence TO origin_sequence;
ALTER TABLE proposals
  ALTER COLUMN origin_change_id SET NOT NULL,
  ADD CONSTRAINT fk_proposals_origin_change
    FOREIGN KEY (origin_change_id) REFERENCES proposal_changes (id) ON DELETE CASCADE,
  ADD CONSTRAINT ck_proposals_revision CHECK (revision > 0),
  ADD CONSTRAINT ck_proposals_status CHECK (
    (status = 'OPEN' AND close_reason IS NULL)
    OR (status = 'CLOSED' AND close_reason = 'RETRACTED')
    OR (kind = 'QUESTION' AND status = 'CLOSED' AND close_reason = 'RESOLVED')
  );
CREATE INDEX idx_proposals_origin_change ON proposals (origin_change_id);

ALTER TABLE context_candidate_evidence RENAME TO proposal_citations;
ALTER TABLE proposal_citations
  RENAME CONSTRAINT pk_context_candidate_evidence TO pk_proposal_citations;
ALTER TABLE proposal_citations
  DROP CONSTRAINT uk_context_candidate_evidence_anchor;
DROP INDEX idx_context_candidate_evidence_operation;

ALTER TABLE proposal_citations
  DROP COLUMN candidate_revision_id,
  DROP COLUMN line_no,
  DROP COLUMN line_source,
  DROP COLUMN start_offset,
  DROP COLUMN end_offset,
  DROP COLUMN rendered_text_hash,
  DROP COLUMN run_id,
  DROP COLUMN output_ordinal;
ALTER TABLE proposal_citations RENAME COLUMN segment_id TO transcript_segment_id;
ALTER TABLE proposal_citations RENAME COLUMN evidence_role TO role;
ALTER TABLE proposal_citations RENAME CONSTRAINT fk_context_candidate_evidence_segment TO fk_proposal_citations_segment;
ALTER TABLE proposal_citations
  ALTER COLUMN proposal_id SET NOT NULL,
  ALTER COLUMN revision SET NOT NULL,
  ALTER COLUMN origin_change_id SET NOT NULL,
  ADD CONSTRAINT uk_proposal_citations_role UNIQUE (proposal_id, revision, transcript_segment_id, role),
  ADD CONSTRAINT fk_proposal_citations_proposal
    FOREIGN KEY (proposal_id, revision) REFERENCES proposals (proposal_id, revision) ON DELETE CASCADE,
  ADD CONSTRAINT fk_proposal_citations_origin_change
    FOREIGN KEY (origin_change_id) REFERENCES proposal_changes (id) ON DELETE CASCADE;
CREATE INDEX idx_proposal_citations_origin_change ON proposal_citations (origin_change_id);

ALTER TABLE context_outbox_events
  DROP CONSTRAINT ck_context_outbox_events_header,
  DROP CONSTRAINT ck_context_outbox_events_failure_code,
  DROP COLUMN output_ordinal,
  DROP COLUMN type,
  DROP COLUMN event_version,
  DROP COLUMN payload,
  ADD COLUMN created_at TIMESTAMP(6) WITH TIME ZONE,
  ADD COLUMN updated_at TIMESTAMP(6) WITH TIME ZONE;

UPDATE context_outbox_events
   SET created_at = occurred_at,
       updated_at = COALESCE(published_at, failed_at, occurred_at);

INSERT INTO context_outbox_events
  (id, note_id, run_id, change_id, occurred_at, created_at, updated_at, published_at, failed_at, failure_code)
SELECT id, note_id, run_id, NULL, occurred_at, occurred_at, COALESCE(published_at, failed_at, occurred_at),
       published_at, failed_at, failure_code
  FROM context_classification_batch_outbox_events;

DROP TABLE context_classification_batch_outbox_events;
DROP INDEX idx_context_outbox_events_pending;

ALTER TABLE context_outbox_events
  DROP COLUMN occurred_at,
  ALTER COLUMN created_at SET NOT NULL,
  ALTER COLUMN updated_at SET NOT NULL,
  ADD CONSTRAINT fk_context_outbox_events_run
    FOREIGN KEY (run_id) REFERENCES transcript_analysis_runs (id) ON DELETE CASCADE,
  ADD CONSTRAINT fk_context_outbox_events_change
    FOREIGN KEY (change_id) REFERENCES proposal_changes (id) ON DELETE CASCADE,
  ADD CONSTRAINT uk_context_outbox_events_change UNIQUE (change_id);

CREATE INDEX idx_context_outbox_events_pending
  ON context_outbox_events (created_at, id)
  WHERE published_at IS NULL AND failed_at IS NULL;
