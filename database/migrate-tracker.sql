-- =====================================================================
-- Price Pulse - add the automatic price tracker to an EXISTING database.
-- Run once in Supabase > SQL Editor (New query > paste > Run) BEFORE starting the new server.
-- Safe to run again. It keeps all data. (A new database made with schema.sql already has these columns.)
-- =====================================================================

-- Server-made prices have no shopper: user_id may be empty, and "source" says where a price came from.
ALTER TABLE price_observations ALTER COLUMN user_id DROP NOT NULL;
ALTER TABLE price_observations ADD COLUMN IF NOT EXISTS source VARCHAR(20) NOT NULL DEFAULT 'SHOPPER';

ALTER TABLE price_observations DROP CONSTRAINT IF EXISTS ck_observations_source;
ALTER TABLE price_observations ADD CONSTRAINT ck_observations_source
    CHECK (source IN ('SHOPPER', 'TRACKER', 'ARCHIVE'));
ALTER TABLE price_observations DROP CONSTRAINT IF EXISTS ck_observations_shopper;
ALTER TABLE price_observations ADD CONSTRAINT ck_observations_shopper
    CHECK (source <> 'SHOPPER' OR user_id IS NOT NULL);

-- When the server last re-read each product page, and when it last asked the Internet Archive.
ALTER TABLE products ADD COLUMN IF NOT EXISTS last_tracked_at    TIMESTAMPTZ(6) NULL;
ALTER TABLE products ADD COLUMN IF NOT EXISTS archive_checked_at TIMESTAMPTZ(6) NULL;
