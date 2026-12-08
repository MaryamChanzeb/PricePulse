-- =====================================================================
-- Price Pulse - add extension usage time to an EXISTING database (admin dashboard).
-- Run once in Supabase > SQL Editor (New query > paste > Run). Safe to run again. It keeps all data.
-- The server works without this table too: until it exists, the admin dashboard shows usage time as "not tracked yet".
-- (A new database made with schema.sql already has this table.)
-- =====================================================================

CREATE TABLE IF NOT EXISTS extension_usage (
    user_id        BIGINT         NOT NULL,
    day            DATE           NOT NULL,
    active_seconds INTEGER        NOT NULL DEFAULT 0,
    last_seen      TIMESTAMPTZ(6) NOT NULL,
    CONSTRAINT pk_extension_usage PRIMARY KEY (user_id, day),
    CONSTRAINT fk_extension_usage_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE,
    CONSTRAINT ck_extension_usage_seconds CHECK (active_seconds >= 0)
);
CREATE INDEX IF NOT EXISTS ix_extension_usage_last_seen ON extension_usage (last_seen);

-- Same rule as every other table: Supabase's public web API can read and change nothing (NFR-02).
ALTER TABLE extension_usage ENABLE ROW LEVEL SECURITY;
