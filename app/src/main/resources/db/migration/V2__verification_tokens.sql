-- Student verification tokens. Only SHA-256(token) is stored; the token itself exists only in the
-- QR code. A token belongs to one student in one series and always shows the latest sealed version.
CREATE TABLE verification_token (
    token_hash bytea       PRIMARY KEY CHECK (octet_length(token_hash) = 32),
    series_id  uuid        NOT NULL REFERENCES result_series (id),
    student_id text        NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    revoked_at timestamptz
);

-- At most one active token per student per series.
CREATE UNIQUE INDEX verification_token_active ON verification_token (series_id, student_id)
    WHERE revoked_at IS NULL;

-- Result of comparing the sealed root with the statement published on GitHub during an audit:
-- NULL means the statement could not be fetched.
ALTER TABLE audit_run ADD COLUMN root_matches_github boolean;
