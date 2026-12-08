-- Transactional outbox for preference events (DPP-9). Same table as section 5.1 of design/outbox-reuse-decision.md.
CREATE TABLE outbox_events (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    event_id UUID NOT NULL UNIQUE,
    event_type VARCHAR(100) NOT NULL,
    occurred_at TIMESTAMPTZ NOT NULL,
    version VARCHAR(20) NOT NULL,
    source VARCHAR(100) NOT NULL,
    correlation_id VARCHAR(100),
    payload JSONB NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    published_at TIMESTAMPTZ,
    attempts INT NOT NULL DEFAULT 0,
    last_attempt_at TIMESTAMPTZ,
    next_attempt_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    suppressed_at TIMESTAMPTZ,
    last_error VARCHAR(200)
);

CREATE INDEX idx_outbox_events_pending
    ON outbox_events (next_attempt_at, id)
    WHERE published_at IS NULL AND suppressed_at IS NULL;

CREATE INDEX idx_outbox_events_published
    ON outbox_events (published_at)
    WHERE published_at IS NOT NULL;

CREATE INDEX idx_outbox_events_suppressed
    ON outbox_events (suppressed_at)
    WHERE suppressed_at IS NOT NULL;
