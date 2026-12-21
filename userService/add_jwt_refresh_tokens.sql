-- Refresh tokens for JWT sign-in.
-- Run once by hand on each database BEFORE deploying the backend that issues JWTs. Safe to run again.
-- Order: add_user_session_columns.sql, then this file. (add_audit_tables.sql is independent.)
--
-- Check first (passwords will be stored as 60-character BCrypt hashes, so every password column must hold 60+):
--   SELECT table_name, column_name, character_maximum_length FROM information_schema.columns
--   WHERE column_name = 'password' AND table_schema = current_schema();

CREATE TABLE IF NOT EXISTS auth_refresh_token (
    id             BIGSERIAL PRIMARY KEY,
    session_id     BIGINT      NOT NULL REFERENCES user_sessions (id) ON DELETE CASCADE,
    token_hash     VARCHAR(64) NOT NULL,          -- SHA-256 of the token; the token itself is never stored
    family_id      VARCHAR(64) NOT NULL,          -- every token of one login shares it
    issued_at      TIMESTAMPTZ NOT NULL,
    expires_at     TIMESTAMPTZ NOT NULL,
    last_used_at   TIMESTAMPTZ,                   -- when it was exchanged for the next one
    revoked_at     TIMESTAMPTZ,
    revoke_reason  VARCHAR(30),
    replaced_by_id BIGINT REFERENCES auth_refresh_token (id) ON DELETE SET NULL,
    created_at     TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at     TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE UNIQUE INDEX IF NOT EXISTS ux_auth_refresh_token_hash ON auth_refresh_token (token_hash);
CREATE INDEX IF NOT EXISTS ix_auth_refresh_token_session ON auth_refresh_token (session_id);
CREATE INDEX IF NOT EXISTS ix_auth_refresh_token_family  ON auth_refresh_token (family_id);
CREATE INDEX IF NOT EXISTS ix_auth_refresh_token_expiry  ON auth_refresh_token (expires_at);

-- Sessions opened with the earlier opaque tokens cannot be used by the new code (they have no refresh token).
-- End them so they do not show as open. Sessions that have a refresh token are left alone, so re-running is harmless.
UPDATE user_sessions s
   SET active = FALSE, ended_at = now(), end_reason = 'TOKEN_FORMAT'
 WHERE s.active = TRUE
   AND NOT EXISTS (SELECT 1 FROM auth_refresh_token r WHERE r.session_id = s.id);
