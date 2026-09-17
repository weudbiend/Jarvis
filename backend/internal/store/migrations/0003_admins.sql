-- Admin accounts for the operator panel.
--
-- Separate from `users`: an operator is not a JARVIS user, and the two must not
-- share a login surface or a token type.

CREATE TABLE IF NOT EXISTS admins (
    id                  UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    username            TEXT NOT NULL UNIQUE,
    password_hash       TEXT NOT NULL,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    -- Every password change invalidates sessions issued before it.
    password_changed_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    last_login_at       TIMESTAMPTZ
);
