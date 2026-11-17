SET LOCAL lock_timeout = '5s';
SET LOCAL statement_timeout = '5s';

CREATE TABLE meeting_analysis_input_overdue_reports (
  note_id     VARCHAR(13) PRIMARY KEY,
  reported_at TIMESTAMPTZ NOT NULL,
  CONSTRAINT fk_meeting_analysis_input_overdue_reports_note FOREIGN KEY (note_id) REFERENCES notes (id) ON DELETE CASCADE
);

CREATE INDEX idx_notes_meeting_ended_at ON notes (meeting_ended_at) WHERE meeting_status = 'ENDED';
