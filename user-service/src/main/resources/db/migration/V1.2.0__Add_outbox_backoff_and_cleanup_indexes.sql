-- Upgrades the DPP-6 pilot table in place. Pending rows and event IDs are untouched.
-- next_attempt_at: per-row retry backoff. suppressed_at: terminal outcome for events the owning service chose not to send.
ALTER TABLE outbox_events
    ADD COLUMN next_attempt_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    ADD COLUMN suppressed_at TIMESTAMPTZ;

DROP INDEX idx_outbox_events_pending;
CREATE INDEX idx_outbox_events_pending
    ON outbox_events (next_attempt_at, id)
    WHERE published_at IS NULL AND suppressed_at IS NULL;

CREATE INDEX idx_outbox_events_published
    ON outbox_events (published_at)
    WHERE published_at IS NOT NULL;

CREATE INDEX idx_outbox_events_suppressed
    ON outbox_events (suppressed_at)
    WHERE suppressed_at IS NOT NULL;
