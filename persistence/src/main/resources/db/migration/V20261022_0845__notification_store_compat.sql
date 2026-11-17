SET LOCAL lock_timeout = '5s';

ALTER TABLE notifications
    ADD COLUMN payload    JSONB,
    ADD COLUMN dedupe_key VARCHAR(100),
    DROP CONSTRAINT ck_notifications_type,
    ADD CONSTRAINT ck_notifications_payload_size CHECK (payload IS NULL OR octet_length(payload::text) <= 4096),
    ADD CONSTRAINT uk_notifications_user_dedupe_key UNIQUE (user_id, dedupe_key);

CREATE INDEX idx_notifications_user_unread ON notifications (user_id) WHERE read_at IS NULL;
