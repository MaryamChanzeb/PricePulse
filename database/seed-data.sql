-- =====================================================================
-- SAMPLE DATA - NOT REAL PRICES.   (PostgreSQL / Supabase)
-- Optional, and safe to run more than once: it only ADDS rows that are missing
-- and never deletes or changes anything. Run after seed.sql (and normally after
-- seed_sample_history.sql).
--
-- Adds a second test store, "Sample Store 2 (test pages)" (domain 127.0.0.1:8080),
-- with several days of prices for products that are also on the first Sample Store.
-- So cross-store comparison and the early check work immediately:
--
--   Sample Store page        What Price Pulse shows
--   speaker-mini.html        Early Tracking 1/3 - discount looks suspicious
--                            ("was" Rs 7,999, but Sample Store 2 sells it for Rs 3,099)
--   power-bank-10k.html      Early Tracking 1/3 - discount looks fair so far
--                            (other store's Rs 3,950-3,999 supports "was" Rs 3,999)
--   desk-lamp.html           Early Tracking, "Cheaper at Sample Store 2: Rs 1,450"
--   earbuds-pro.html,        Popup > "Other stores" lists Sample Store 2
--   smart-watch-x2.html
-- Times are relative to now(), so the history is always "recent".
-- =====================================================================

-- The placeholder owner of sample observations (cannot log in: the hash is not a BCrypt hash).
INSERT INTO users (name, email, password_hash, role, created_at)
VALUES ('SAMPLE DATA (not a real account)', 'sample-data@pricepulse.local', 'DISABLED-NO-LOGIN', 'SHOPPER', now())
ON CONFLICT DO NOTHING;

INSERT INTO stores (name, domain, currency, is_supported)
VALUES ('Sample Store 2 (test pages)', '127.0.0.1:8080', 'PKR', TRUE)
ON CONFLICT DO NOTHING;

INSERT INTO products (store_id, store_sku, title, url, image_url, created_at)
SELECT s.id, v.sku, v.title, v.url, NULL, now() - INTERVAL '14 days'
FROM stores s,
     (VALUES ('earbuds-pro',    'Wireless Earbuds Pro',   'http://127.0.0.1:8080/sample-store/earbuds-pro.html'),
             ('smart-watch-x2', 'Smart Watch X2',         'http://127.0.0.1:8080/sample-store/smart-watch-x2.html'),
             ('desk-lamp',      'Desk Lamp',              'http://127.0.0.1:8080/sample-store/desk-lamp.html'),
             ('speaker-mini',   'Bluetooth Speaker Mini', 'http://127.0.0.1:8080/sample-store/speaker-mini.html'),
             ('power-bank-10k', 'Power Bank 10000mAh',    'http://127.0.0.1:8080/sample-store/power-bank-10k.html'))
       AS v (sku, title, url)
WHERE s.domain = '127.0.0.1:8080'
ON CONFLICT DO NOTHING;

-- Prices are added only for a product that has none yet, so running the script again adds nothing.
INSERT INTO price_observations (product_id, user_id, price, claimed_original_price, discount_badge_shown, status, observed_at)
SELECT p.id, u.id, v.price, v.claimed, v.badge, 'ACCEPTED', now() - (v.days_ago * INTERVAL '1 day')
FROM (VALUES
    ('earbuds-pro',    3450.00, NULL::NUMERIC, FALSE, 9), ('earbuds-pro',    3399.00, NULL, FALSE, 5),
    ('earbuds-pro',    3399.00, NULL,          FALSE, 1),
    ('smart-watch-x2', 6249.00, NULL,          FALSE, 8), ('smart-watch-x2', 6199.00, NULL, FALSE, 4),
    ('smart-watch-x2', 6199.00, NULL,          FALSE, 1),
    ('desk-lamp',      1450.00, NULL,          FALSE, 6), ('desk-lamp',      1450.00, NULL, FALSE, 2),
    ('speaker-mini',   3099.00, NULL,          FALSE, 12), ('speaker-mini',  3149.00, NULL, FALSE, 7),
    ('speaker-mini',   3099.00, NULL,          FALSE, 2),
    ('power-bank-10k', 3999.00, NULL,          FALSE, 10), ('power-bank-10k', 3950.00, NULL, FALSE, 6),
    ('power-bank-10k', 3999.00, NULL,          FALSE, 2)
) AS v (sku, price, claimed, badge, days_ago)
JOIN stores s   ON s.domain = '127.0.0.1:8080'
JOIN products p ON p.store_id = s.id AND p.store_sku = v.sku
JOIN users u    ON u.email = 'sample-data@pricepulse.local'
WHERE NOT EXISTS (SELECT 1 FROM price_observations o WHERE o.product_id = p.id);
