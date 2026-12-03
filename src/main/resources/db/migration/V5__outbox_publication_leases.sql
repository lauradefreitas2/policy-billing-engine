ALTER TABLE outbox_events DROP CONSTRAINT chk_outbox_events_status;
ALTER TABLE outbox_events ADD CONSTRAINT chk_outbox_events_status
    CHECK (status IN ('PENDING', 'RETRY', 'PUBLISHING', 'PUBLISHED', 'DEAD'));
ALTER TABLE outbox_events ADD COLUMN lease_token UUID;
ALTER TABLE outbox_events ADD COLUMN leased_until TIMESTAMP WITH TIME ZONE;
ALTER TABLE outbox_events ADD CONSTRAINT chk_outbox_lease
    CHECK ((status = 'PUBLISHING' AND lease_token IS NOT NULL AND leased_until IS NOT NULL)
        OR (status <> 'PUBLISHING' AND lease_token IS NULL AND leased_until IS NULL));
CREATE INDEX idx_outbox_expired_leases ON outbox_events (leased_until)
    WHERE status = 'PUBLISHING';
