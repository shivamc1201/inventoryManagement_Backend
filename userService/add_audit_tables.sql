-- Audit log tables. Run once by hand on each database BEFORE deploying the backend that writes audit events.
-- Safe to run again. The application also needs add_user_session_columns.sql (run before this one).
--
-- Until this script has run, the backend logs an error and skips audit writes; it does not fail the business action.
-- After it has run, an audit write that fails also fails the business action (so no change goes unrecorded).

CREATE TABLE IF NOT EXISTS audit_event (
    id               BIGSERIAL PRIMARY KEY,
    occurred_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    request_id       UUID         NOT NULL,
    actor_type       VARCHAR(20)  NOT NULL,   -- USER, SALESPERSON, SYSTEM, ANONYMOUS
    actor_id         BIGINT,
    actor_username   VARCHAR(100),
    actor_name       VARCHAR(150),
    actor_role       VARCHAR(50),
    session_id       BIGINT,
    ip_address       VARCHAR(45),
    user_agent       VARCHAR(500),
    http_method      VARCHAR(8),
    route            VARCHAR(200),
    module           VARCHAR(40)  NOT NULL,
    action           VARCHAR(40)  NOT NULL,
    event_type       VARCHAR(80)  NOT NULL,
    status           VARCHAR(10)  NOT NULL,   -- SUCCESS, FAILED, DENIED
    severity         VARCHAR(10)  NOT NULL,   -- INFO, SENSITIVE, CRITICAL
    privileged       BOOLEAN      NOT NULL DEFAULT false,
    entity_type      VARCHAR(60),
    entity_id        VARCHAR(60),
    entity_label     VARCHAR(200),
    distributor_id   BIGINT,
    description      VARCHAR(500) NOT NULL,
    comments         TEXT,
    failure_reason   VARCHAR(300)
);

CREATE TABLE IF NOT EXISTS audit_entity_change (
    id           BIGSERIAL PRIMARY KEY,
    event_id     BIGINT      NOT NULL REFERENCES audit_event (id),
    entity_type  VARCHAR(60) NOT NULL,
    entity_id    VARCHAR(60) NOT NULL,
    change_type  VARCHAR(12) NOT NULL,        -- CREATE, UPDATE, SOFT_DELETE, DELETE
    changes      JSONB       NOT NULL         -- [{"field","old","new","masked"}]
);

CREATE INDEX IF NOT EXISTS ix_ae_time     ON audit_event (occurred_at DESC, id DESC);
CREATE INDEX IF NOT EXISTS ix_ae_actor    ON audit_event (actor_type, actor_id, occurred_at DESC);
CREATE INDEX IF NOT EXISTS ix_ae_module   ON audit_event (module, occurred_at DESC);
CREATE INDEX IF NOT EXISTS ix_ae_action   ON audit_event (action, occurred_at DESC);
CREATE INDEX IF NOT EXISTS ix_ae_entity   ON audit_event (entity_type, entity_id, occurred_at DESC);
CREATE INDEX IF NOT EXISTS ix_ae_ip       ON audit_event (ip_address, occurred_at DESC);
CREATE INDEX IF NOT EXISTS ix_ae_request  ON audit_event (request_id);
CREATE INDEX IF NOT EXISTS ix_ae_critical ON audit_event (occurred_at DESC) WHERE severity = 'CRITICAL';
CREATE INDEX IF NOT EXISTS ix_ae_failed   ON audit_event (occurred_at DESC) WHERE status <> 'SUCCESS';
CREATE INDEX IF NOT EXISTS ix_aec_event   ON audit_entity_change (event_id);
CREATE INDEX IF NOT EXISTS ix_aec_entity  ON audit_entity_change (entity_type, entity_id, event_id DESC);

-- Global search. Needs the pg_trgm extension; if your database user cannot create it, this block is skipped.
DO $$
BEGIN
    CREATE EXTENSION IF NOT EXISTS pg_trgm;
    CREATE INDEX IF NOT EXISTS ix_ae_trgm_description ON audit_event USING gin (description gin_trgm_ops);
    CREATE INDEX IF NOT EXISTS ix_ae_trgm_username    ON audit_event USING gin (actor_username gin_trgm_ops);
    CREATE INDEX IF NOT EXISTS ix_ae_trgm_label       ON audit_event USING gin (entity_label gin_trgm_ops);
EXCEPTION WHEN OTHERS THEN
    RAISE NOTICE 'pg_trgm search indexes skipped: %', SQLERRM;
END $$;

-- Immutability: nothing may update, delete or truncate audit rows.
-- This stops application bugs and ordinary users. It does not stop someone with owner access to the database.
CREATE OR REPLACE FUNCTION audit_reject_change() RETURNS trigger AS $$
BEGIN
    RAISE EXCEPTION 'audit tables are append-only (% on %)', TG_OP, TG_TABLE_NAME;
END;
$$ LANGUAGE plpgsql;

DROP TRIGGER IF EXISTS trg_audit_event_no_change ON audit_event;
CREATE TRIGGER trg_audit_event_no_change
    BEFORE UPDATE OR DELETE ON audit_event
    FOR EACH ROW EXECUTE FUNCTION audit_reject_change();

DROP TRIGGER IF EXISTS trg_audit_event_no_truncate ON audit_event;
CREATE TRIGGER trg_audit_event_no_truncate
    BEFORE TRUNCATE ON audit_event
    FOR EACH STATEMENT EXECUTE FUNCTION audit_reject_change();

DROP TRIGGER IF EXISTS trg_audit_change_no_change ON audit_entity_change;
CREATE TRIGGER trg_audit_change_no_change
    BEFORE UPDATE OR DELETE ON audit_entity_change
    FOR EACH ROW EXECUTE FUNCTION audit_reject_change();

DROP TRIGGER IF EXISTS trg_audit_change_no_truncate ON audit_entity_change;
CREATE TRIGGER trg_audit_change_no_truncate
    BEFORE TRUNCATE ON audit_entity_change
    FOR EACH STATEMENT EXECUTE FUNCTION audit_reject_change();

-- The new AUDIT_LOGS feature. Hibernate puts a CHECK (feature IN (...)) on enum columns when it first creates
-- the table, and ddl-auto=update never widens it, so granting AUDIT_LOGS would be refused. Drop that check;
-- the application only ever writes values from its Features enum. Only a CHECK on the feature column alone is dropped.
DO $$
DECLARE
    c record;
BEGIN
    FOR c IN
        SELECT c.conname FROM pg_constraint c
        WHERE c.conrelid = 'role_feature_permissions'::regclass
          AND c.contype = 'c'
          AND c.conkey = ARRAY[(SELECT attnum FROM pg_attribute
                                WHERE attrelid = c.conrelid AND attname = 'feature')]::smallint[]
    LOOP
        EXECUTE format('ALTER TABLE role_feature_permissions DROP CONSTRAINT %I', c.conname);
        RAISE NOTICE 'dropped check constraint %', c.conname;
    END LOOP;
EXCEPTION WHEN undefined_table THEN
    RAISE NOTICE 'role_feature_permissions does not exist yet; nothing to drop';
END $$;
