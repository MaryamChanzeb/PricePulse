-- =====================================================================
-- SAMPLE DATA - NOT REAL PRICES.   (PostgreSQL)
-- Price history for the five products of the local Sample Store
-- (http://localhost:8080/sample-store/), so that every verdict type can be
-- shown before real history exists (SRS section 6, "Early data"). Run after seed.sql.
-- Times are relative to now(), so the history is always "recent" whenever the script is run.
--
-- Expected verdict when the extension visits each Sample Store page:
--   earbuds-pro     -> GENUINE                 (page: Rs 3,499, was Rs 4,199)
--   smart-watch-x2  -> INFLATED_ORIGINAL       (page: Rs 5,999, was Rs 9,999)
--   air-fryer-5l    -> PRICE_HIKE_BEFORE_SALE  (page: Rs 9,999, was Rs 11,499)
--   backpack-30l    -> PERPETUAL_SALE          (page: Rs 2,100, was Rs 2,299)
--   desk-lamp       -> NOT_ENOUGH_DATA         (page: Rs 1,500)
-- =====================================================================

-- A placeholder account that owns the sample observations. Its password_hash
-- is not a BCrypt hash, so nobody can ever log in with it.
INSERT INTO users (name, email, password_hash, role, created_at)
VALUES ('SAMPLE DATA (not a real account)', 'sample-data@pricepulse.local', 'DISABLED-NO-LOGIN', 'SHOPPER', now());

INSERT INTO products (store_id, store_sku, title, url, image_url, created_at)
SELECT s.id, v.sku, v.title, v.url, NULL, now() - v.age
FROM stores s,
     (VALUES ('earbuds-pro',    'Wireless Earbuds Pro', 'http://localhost:8080/sample-store/earbuds-pro.html',    INTERVAL '50 days'),
             ('smart-watch-x2', 'Smart Watch X2',       'http://localhost:8080/sample-store/smart-watch-x2.html', INTERVAL '50 days'),
             ('air-fryer-5l',   'Air Fryer 5L',         'http://localhost:8080/sample-store/air-fryer-5l.html',   INTERVAL '50 days'),
             ('backpack-30l',   'Backpack 30L',         'http://localhost:8080/sample-store/backpack-30l.html',   INTERVAL '44 days'),
             ('desk-lamp',      'Desk Lamp',            'http://localhost:8080/sample-store/desk-lamp.html',      INTERVAL '2 days'))
       AS v (sku, title, url, age)
WHERE s.domain = 'localhost:8080';

INSERT INTO price_observations (product_id, user_id, price, claimed_original_price, discount_badge_shown, status, observed_at)
SELECT p.id, u.id, v.price, v.claimed, v.badge, 'ACCEPTED', now() - (v.days_ago * INTERVAL '1 day')
FROM (VALUES
    -- GENUINE: steady price around Rs 4,200, rarely on sale. Today's Rs 3,499 is a real ~17% drop.
    ('earbuds-pro', 4199.00, NULL::NUMERIC, FALSE, 50), ('earbuds-pro', 4250.00, NULL, FALSE, 46),
    ('earbuds-pro', 4199.00, NULL, FALSE, 42),          ('earbuds-pro', 4299.00, NULL, FALSE, 38),
    ('earbuds-pro', 4199.00, NULL, FALSE, 34),          ('earbuds-pro', 4150.00, NULL, FALSE, 30),
    ('earbuds-pro', 4199.00, NULL, FALSE, 26),          ('earbuds-pro', 4250.00, 4500.00, TRUE, 22),
    ('earbuds-pro', 4199.00, NULL, FALSE, 18),          ('earbuds-pro', 4199.00, NULL, FALSE, 14),
    ('earbuds-pro', 4150.00, NULL, FALSE, 10),          ('earbuds-pro', 4199.00, NULL, FALSE, 6),
    ('earbuds-pro', 4199.00, NULL, FALSE, 2),
    -- INFLATED_ORIGINAL: never sold above Rs 6,299, but the page claims "was Rs 9,999" (more than 10% above).
    ('smart-watch-x2', 6199.00, NULL, FALSE, 50), ('smart-watch-x2', 6299.00, NULL, FALSE, 45),
    ('smart-watch-x2', 6249.00, NULL, FALSE, 40), ('smart-watch-x2', 6199.00, NULL, FALSE, 35),
    ('smart-watch-x2', 6299.00, NULL, FALSE, 30), ('smart-watch-x2', 6249.00, NULL, FALSE, 25),
    ('smart-watch-x2', 6199.00, NULL, FALSE, 20), ('smart-watch-x2', 6249.00, NULL, FALSE, 15),
    ('smart-watch-x2', 6299.00, NULL, FALSE, 10), ('smart-watch-x2', 6249.00, NULL, FALSE, 5),
    ('smart-watch-x2', 6249.00, NULL, FALSE, 2),
    -- PRICE_HIKE_BEFORE_SALE: Rs ~9,500 for weeks, raised to ~Rs 11,500 twelve days ago,
    -- then "reduced" to Rs 9,999 - still above the price before the rise.
    ('air-fryer-5l',  9499.00, NULL, FALSE, 50), ('air-fryer-5l',  9499.00, NULL, FALSE, 45),
    ('air-fryer-5l',  9550.00, NULL, FALSE, 40), ('air-fryer-5l',  9499.00, NULL, FALSE, 35),
    ('air-fryer-5l',  9499.00, NULL, FALSE, 30), ('air-fryer-5l',  9499.00, NULL, FALSE, 25),
    ('air-fryer-5l',  9450.00, NULL, FALSE, 20), ('air-fryer-5l',  9499.00, NULL, FALSE, 16),
    ('air-fryer-5l', 11499.00, NULL, FALSE, 12), ('air-fryer-5l', 11499.00, NULL, FALSE, 9),
    ('air-fryer-5l', 11550.00, NULL, FALSE, 6),  ('air-fryer-5l', 11499.00, NULL, FALSE, 3),
    -- PERPETUAL_SALE: the "sale" badge is shown almost every time for 44 days (10 of 11).
    ('backpack-30l', 2100.00, 2299.00, TRUE, 44), ('backpack-30l', 2100.00, 2299.00, TRUE, 40),
    ('backpack-30l', 2100.00, 2299.00, TRUE, 36), ('backpack-30l', 2100.00, 2299.00, TRUE, 32),
    ('backpack-30l', 2100.00, 2299.00, TRUE, 28), ('backpack-30l', 2150.00, NULL,    FALSE, 24),
    ('backpack-30l', 2100.00, 2299.00, TRUE, 20), ('backpack-30l', 2100.00, 2299.00, TRUE, 16),
    ('backpack-30l', 2100.00, 2299.00, TRUE, 12), ('backpack-30l', 2100.00, 2299.00, TRUE, 8),
    ('backpack-30l', 2100.00, 2299.00, TRUE, 4),
    -- NOT_ENOUGH_DATA: only one earlier observation, two days ago.
    ('desk-lamp', 1500.00, NULL, FALSE, 2)
) AS v (sku, price, claimed, badge, days_ago)
JOIN stores s   ON s.domain = 'localhost:8080'
JOIN products p ON p.store_id = s.id AND p.store_sku = v.sku
JOIN users u    ON u.email = 'sample-data@pricepulse.local';
