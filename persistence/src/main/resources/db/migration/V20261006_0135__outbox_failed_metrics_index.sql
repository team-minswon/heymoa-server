SET LOCAL lock_timeout = '5s';
SET LOCAL statement_timeout = '5s';

CREATE INDEX idx_outbox_events_failed
    ON outbox_events (event_type)
    WHERE status = 'FAILED';
