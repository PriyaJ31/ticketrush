-- Transactional outbox: an event is written in the SAME transaction as the data change it describes, so the
-- two succeed or fail together. A background worker later copies unpublished rows to a Redis Stream.
CREATE TABLE outbox (
    id             BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    aggregate_type VARCHAR(50) NOT NULL,
    aggregate_id   BIGINT      NOT NULL,
    event_type     VARCHAR(50) NOT NULL,
    payload        JSONB       NOT NULL,
    created_at     TIMESTAMPTZ NOT NULL DEFAULT now(),
    -- NULL until the worker has put the event on the stream.
    published_at   TIMESTAMPTZ
);

-- Partial index: contains only unpublished rows, so the worker's query stays fast however many
-- already-published rows accumulate.
CREATE INDEX idx_outbox_unpublished ON outbox (id) WHERE published_at IS NULL;
