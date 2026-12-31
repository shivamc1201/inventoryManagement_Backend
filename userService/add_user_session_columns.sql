-- Login sessions for staff and salesperson accounts.
-- Run once by hand on each database BEFORE deploying the backend that issues sessions. Safe to run again.
-- Check first: SELECT count(*) FROM user_sessions;   (nothing has written to this table before)

CREATE TABLE IF NOT EXISTS user_sessions (
    id            BIGSERIAL PRIMARY KEY,
    user_id       BIGINT NOT NULL,
    session_token VARCHAR(500) NOT NULL,
    device_info   VARCHAR(255),
    ip_address    VARCHAR(45),
    login_time    TIMESTAMPTZ NOT NULL,
    last_activity TIMESTAMPTZ,
    active        BOOLEAN NOT NULL DEFAULT TRUE
);

-- user_id now holds a users.id OR a sales_persons.id (see account_type), so the old link to users must go.
ALTER TABLE user_sessions DROP CONSTRAINT IF EXISTS fk_user_sessions_user_id;

ALTER TABLE user_sessions
    ADD COLUMN IF NOT EXISTS account_type VARCHAR(20),
    ADD COLUMN IF NOT EXISTS app_version  VARCHAR(30),
    ADD COLUMN IF NOT EXISTS expires_at   TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS ended_at     TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS end_reason   VARCHAR(30);

ALTER TABLE user_sessions
    ALTER COLUMN login_time    TYPE TIMESTAMPTZ,
    ALTER COLUMN last_activity TYPE TIMESTAMPTZ;

CREATE UNIQUE INDEX IF NOT EXISTS ux_user_sessions_token ON user_sessions (session_token);
CREATE INDEX IF NOT EXISTS ix_user_sessions_account ON user_sessions (account_type, user_id) WHERE active;
