-- Devices and revoked sessions.
--
-- Tokens are stateless JWTs, so signing out is a client-side act. This table
-- gives us the one thing that needs server state: the ability to revoke a
-- session before it expires (master instruction §64).

CREATE TABLE IF NOT EXISTS devices (
    id           UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id      UUID NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    model        TEXT,
    android_sdk  INTEGER,
    app_version  TEXT,
    last_seen_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_at   TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS devices_user_idx ON devices (user_id, last_seen_at DESC);

CREATE TABLE IF NOT EXISTS revoked_sessions (
    token_id   TEXT PRIMARY KEY,
    user_id    UUID NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    revoked_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    expires_at TIMESTAMPTZ NOT NULL
);

CREATE INDEX IF NOT EXISTS revoked_sessions_expiry_idx ON revoked_sessions (expires_at);
