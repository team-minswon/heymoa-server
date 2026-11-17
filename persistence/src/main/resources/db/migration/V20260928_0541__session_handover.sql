ALTER TABLE transcription_sessions
  ADD COLUMN handover_from_epoch INT,
  ADD COLUMN handover_cut_ms BIGINT,
  ADD COLUMN handover_tail VARCHAR(64),
  ADD COLUMN handover_cut_at_end BOOLEAN,
  ADD COLUMN handover_to_epoch INT,
  ADD COLUMN handover_heard_ms BIGINT;
