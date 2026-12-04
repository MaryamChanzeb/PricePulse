-- =====================================================================
-- SAMPLE DATA - NOT REAL PRICES.   (PostgreSQL / Supabase)
-- Older test prices for five REAL products, so their verdicts can be tested today instead of after
-- 7 days of visits. Each product gets a made-up history that leads to one verdict type.
--
-- Before: open each product page once with the extension (the product must already exist).
-- Run:    Supabase > SQL Editor > paste > Run. Safe to run again: it first removes its own earlier rows.
-- After:  the admin presses "work the verdict out again" for each product:
--           POST /api/admin/products/{id}/reanalyse
--         (or simply visit the page again more than 6 hours later, or from a second account).
--
-- All rows belong to the placeholder account sample-data@pricepulse.local (nobody can log in with it),
-- so they are easy to tell apart and to remove (see the end of this file).
--
-- Product (page price / "was" price)                     -> expected verdict
--   Daraz   Levi's Men's Bomber Jacket   (Rs 9,093 / 12,990) -> INFLATED_ORIGINAL       ("was" never charged)
--   Sapphire PESTS26V1029                (Rs 6,072 / 7,590)  -> GENUINE                 (sold at 7,590 for weeks)
--   Sapphire TEDYS26V1013                (Rs 2,632 / 3,290)  -> GENUINE
--   Sapphire 3PESGS26V693                (Rs 4,613 / 6,590)  -> PRICE_HIKE_BEFORE_SALE  (4,550 raised to 6,590)
--   Sapphire U3PDYS26V961                (Rs 3,432 / 4,290)  -> PERPETUAL_SALE          (on "sale" for 38 days)
-- The rules and their thresholds: README "How the verdict works" and server/src/main/resources/application.properties.
-- =====================================================================

-- The placeholder account (already there when seed_sample_history.sql was run).
INSERT INTO users (name, email, password_hash, role, created_at)
SELECT 'SAMPLE DATA (not a real account)', 'sample-data@pricepulse.local', 'DISABLED-NO-LOGIN', 'SHOPPER', now()
WHERE NOT EXISTS (SELECT 1 FROM users WHERE email = 'sample-data@pricepulse.local');

-- The five products, found by shop and product code.
DROP TABLE IF EXISTS test_products;
CREATE TEMP TABLE test_products AS
SELECT p.id, v.code
FROM (VALUES ('daraz.pk',             '924369476-3980731365',                                    'levis'),
             ('pk.sapphireonline.pk', 'page:/collections/unstitched/products/PESTS26V1029.html', 'genuine-1'),
             ('pk.sapphireonline.pk', 'page:/collections/unstitched/products/TEDYS26V1013.html', 'genuine-2'),
             ('pk.sapphireonline.pk', 'page:/collections/unstitched/products/3PESGS26V693.html', 'hike'),
             ('pk.sapphireonline.pk', 'page:/collections/unstitched/products/U3PDYS26V961.html', 'perpetual'))
       AS v (domain, sku, code)
JOIN stores s   ON s.domain = v.domain
JOIN products p ON p.store_id = s.id AND p.store_sku = v.sku;

-- Remove this script's earlier rows (verdicts first: they point at the observations).
DELETE FROM discount_verdicts
WHERE observation_id IN (SELECT o.id FROM price_observations o
                         JOIN users u ON u.id = o.user_id AND u.email = 'sample-data@pricepulse.local'
                         WHERE o.product_id IN (SELECT id FROM test_products));
DELETE FROM price_observations
WHERE product_id IN (SELECT id FROM test_products)
  AND user_id = (SELECT id FROM users WHERE email = 'sample-data@pricepulse.local');

-- The made-up history. days_ago is counted back from the moment the script runs.
INSERT INTO price_observations (product_id, user_id, price, claimed_original_price, discount_badge_shown,
                                status, source, observed_at)
SELECT t.id, u.id, v.price, v.claimed, v.badge, 'ACCEPTED', 'SHOPPER', now() - (v.days_ago * INTERVAL '1 day')
FROM (VALUES
    -- INFLATED_ORIGINAL: always about Rs 9,100-9,300, never near the claimed "was" Rs 12,990
    -- (12,990 is more than 10% above the highest real price of the last 60 days).
    ('levis', 9199.00, NULL::NUMERIC, FALSE, 35), ('levis', 9299.00, NULL, FALSE, 28),
    ('levis', 9150.00, NULL, FALSE, 21),          ('levis', 9199.00, NULL, FALSE, 14),
    ('levis', 9250.00, NULL, FALSE, 7),           ('levis', 9199.00, NULL, FALSE, 3),
    -- GENUINE: sold at the full Rs 7,590 for five weeks, no sale; today's Rs 6,072 is a real 20% drop.
    ('genuine-1', 7590.00, NULL, FALSE, 35), ('genuine-1', 7590.00, NULL, FALSE, 28),
    ('genuine-1', 7590.00, NULL, FALSE, 21), ('genuine-1', 7590.00, NULL, FALSE, 14),
    ('genuine-1', 7590.00, NULL, FALSE, 7),  ('genuine-1', 7590.00, NULL, FALSE, 3),
    ('genuine-2', 3290.00, NULL, FALSE, 30), ('genuine-2', 3290.00, NULL, FALSE, 20),
    ('genuine-2', 3290.00, NULL, FALSE, 10), ('genuine-2', 3290.00, NULL, FALSE, 4),
    -- PRICE_HIKE_BEFORE_SALE: Rs 4,550 for weeks, raised to Rs 6,590 twelve days ago (+45%),
    -- then "reduced" to Rs 4,613 - still above the price before the rise.
    ('hike', 4550.00, NULL, FALSE, 40), ('hike', 4550.00, NULL, FALSE, 34),
    ('hike', 4550.00, NULL, FALSE, 28), ('hike', 4550.00, NULL, FALSE, 22),
    ('hike', 4550.00, NULL, FALSE, 17), ('hike', 6590.00, NULL, FALSE, 12),
    ('hike', 6590.00, NULL, FALSE, 8),  ('hike', 6590.00, NULL, FALSE, 4),
    -- PERPETUAL_SALE: Rs 4,290 once, then the same "sale" price Rs 3,432 with the badge every time for 38 days.
    ('perpetual', 4290.00, NULL,    FALSE, 45), ('perpetual', 3432.00, 4290.00, TRUE, 38),
    ('perpetual', 3432.00, 4290.00, TRUE, 32),  ('perpetual', 3432.00, 4290.00, TRUE, 26),
    ('perpetual', 3432.00, 4290.00, TRUE, 20),  ('perpetual', 3432.00, 4290.00, TRUE, 14),
    ('perpetual', 3432.00, 4290.00, TRUE, 8),   ('perpetual', 3432.00, 4290.00, TRUE, 3)
) AS v (code, price, claimed, badge, days_ago)
JOIN test_products t ON t.code = v.code
JOIN users u ON u.email = 'sample-data@pricepulse.local';

-- What was found and added (a product missing here was not visited yet).
SELECT t.code, t.id AS product_id, count(o.id) AS test_prices_added
FROM test_products t
LEFT JOIN price_observations o ON o.product_id = t.id
     AND o.user_id = (SELECT id FROM users WHERE email = 'sample-data@pricepulse.local')
GROUP BY t.code, t.id
ORDER BY t.id;

-- To remove the test history again, run the two DELETE statements above (with the CREATE TEMP TABLE first),
-- then press "reanalyse" for each product.
