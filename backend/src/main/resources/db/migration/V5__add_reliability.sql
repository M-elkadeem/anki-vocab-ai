ALTER TABLE cards
    -- Failures in a row. The pause before the next try grows with them.
    ADD COLUMN failed_attempts integer NOT NULL DEFAULT 0,
    -- Empty if the card is not tried again automatically.
    ADD COLUMN next_retry_at   timestamptz;

CREATE INDEX ix_cards_retry ON cards (next_retry_at) WHERE status = 'FAILED' AND next_retry_at IS NOT NULL;

-- Requests that carried an Idempotency-Key, with their answers. A repeated request gets the stored answer.
CREATE TABLE idempotency_keys (
    user_id      bigint       NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    key          varchar(100) NOT NULL,
    -- A fingerprint of the request, because the same key must not be used for something else.
    request_hash varchar(64)  NOT NULL,
    -- Empty while the first request is still being processed.
    response     text,
    created_at   timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT pk_idempotency_keys PRIMARY KEY (user_id, key)
);
CREATE INDEX ix_idempotency_created ON idempotency_keys (created_at);
