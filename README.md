# Price Pulse

A Chrome extension and web dashboard that tells online shoppers in Pakistan whether a store discount is real, and alerts them when a product reaches their target price.

SEL-311 Software Construction, Lab Group Project, Bahria University Islamabad (H11), BSE-5 Morning.
Instructor: Engr. Saad Mazhar Khan

## Members
- Maryam Chanzeb (09-131242-044)
- Zahra Latif (09-131242-092)

## What it does
- Reads the price on a shop's product page (Daraz built in; any other shop after you turn it on in the popup) and shows a verdict next to the price: **Genuine Deal**, **Inflated Discount** (inflated "was" price, or price raised before the sale), **Permanent Sale**, or **Not enough data yet**.
- Keeps a shared price history built from what shoppers see, with checks against wrong prices (more than 60% change is held for an admin).
- Lets shoppers watch products with a target price and sends **one** alert per price drop, live on the dashboard and as a number on the extension icon.

## Technology
Java 17, Spring Boot 3.5, Spring Data JPA, Spring Security (BCrypt, JWT), MySQL 8, JUnit 5, Mockito.
Chrome Extension (Manifest V3, plain JavaScript). Dashboard: HTML, CSS, JavaScript, Bootstrap 5, Chart.js.

## Folder structure
- `server/` Spring Boot application: `controller`, `service`, `repository`, `model`, `rules`, `exception`, `security`, `config`, `dto`; the dashboard and the Sample Store test pages are in `src/main/resources/static/`
- `extension/` Chrome extension: `manifest.json`, `background.js`, `content.js`, `adapters/`, `popup.*`
- `database/` `schema.sql`, `seed.sql`, `seed_sample_history.sql` (labelled SAMPLE DATA for the Sample Store)
- `docs/` proposal, SRS, SDS, wireframes, test table, bug log, refactoring, changes, contributions

## How it works (workflow)

```
 Shopper opens a product page (daraz.pk, any shop turned on in the popup, or the local Sample Store)
        |
        v
 content.js picks the store adapter - DarazAdapter, SampleStoreAdapter, or GenericAdapter for any other shop
 (all extend BaseAdapter; GenericAdapter reads the standard product data shops publish for search engines)
 and reads: SKU, title, price, crossed-out "was" price, discount badge. Missing value -> "Could not read this page".
        |  message OBSERVE
        v
 background.js (the only part that talks to the server, holds the login token)
        |  POST /api/observations  with  Authorization: Bearer <token>
        v
 Server: security filter (token + role) -> controller -> services -> repositories -> MySQL
   1. check price (FR-10), store supported (FR-11), same user within 6 h = duplicate (FR-12)
   2. new SKU -> create product (FR-14); jump of more than 60% -> FLAGGED for the admin (FR-13)
   3. DiscountAnalysisService: enough data? then run every DiscountRule
        InflatedOriginalPriceRule / PreSaleHikeRule / PerpetualSaleRule -> highest priority wins
   4. save the verdict (FR-23); WatchlistService checks every armed watch item (AlertRule list)
        -> NotificationService saves the alert and pushes it to open dashboards (Server-Sent Events)
        |
        v
 Verdict comes back -> content.js draws the coloured badge next to the price (FR-22)
 Popup shows the same verdict + Watch button; icon shows unread alerts (checked every minute)
 Dashboard shows watchlist, price chart, verdict and live alerts
```

## How to run (Windows)

### One-time setup
1. **Database** - open MySQL Workbench, connect as root and run (choose your own password):
   ```sql
   CREATE DATABASE pricepulse CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
   CREATE USER 'pricepulse_app'@'localhost' IDENTIFIED BY 'your-password';
   GRANT ALL PRIVILEGES ON pricepulse.* TO 'pricepulse_app'@'localhost';
   ```
   Then select the `pricepulse` schema and run, in this order: `database/schema.sql`, `database/seed.sql`,
   `database/seed_sample_history.sql` (File > Open SQL Script, then the lightning button). `schema.sql` deletes existing data.
2. **Settings** - copy `server/src/main/resources/application-example.properties` to `application-local.properties`
   (same folder, never committed) and fill in the database password, a JWT secret (32+ random characters),
   and an admin email and password (8+ characters with a digit). Environment variables `DB_URL`, `DB_USER`,
   `DB_PASSWORD`, `JWT_SECRET`, `ADMIN_EMAIL`, `ADMIN_PASSWORD` work too.
3. **VS Code** - install "Extension Pack for Java" and open the `PricePulse` folder.

### Every time
1. Make sure the MySQL80 service is running.
2. Open `server/src/main/java/com/pricepulse/PricePulseApplication.java` and click **Run** (or `mvn spring-boot:run` in `server/`).
   Wait for `Started PricePulseApplication`.
3. Dashboard: open **http://localhost:8080/** and sign up or log in.
4. Extension: `chrome://extensions` > Developer mode > **Load unpacked** > choose the `extension/` folder
   (press the reload arrow after every change). Pin it and log in from the toolbar icon.

### Check that it works
| Check | What you should see |
|-------|---------------------|
| http://localhost:8080/sample-store/ | List of 5 Sample Store products |
| Open each Sample Store product with the extension logged in | Badge under the price: green Genuine Deal, red Inflated Discount (2 pages), amber Permanent Sale, grey Not enough data yet |
| A real Daraz product page | Grey "Not enough data yet" on the first visit (no history yet) |
| Any other shop's product page: popup > This page > **Turn on for this site** > Allow | Badge under the price, if the shop publishes standard product data; turn it off again from the same tab |
| Extension popup on a product page > Watch with a target above the price | "Watching..." and the product on http://localhost:8080/dashboard.html |
| A second account records a price at or below your target | Alert pops up on the open dashboard within seconds; icon number within a minute |
| Log in on http://localhost:8080/ with the ADMIN_EMAIL / ADMIN_PASSWORD account | Admin panel: flagged prices (approve/reject), stores (add, enable, disable), summary |
| Stop the server, open the popup | "Price Pulse is offline"; store pages keep working |
| Tests: `mvn test` in `server/` | All tests pass |

Note: the same account visiting the same product again within 6 hours is ignored on purpose (FR-12),
so use a second account (for example a second Chrome profile) to trigger an alert.

## Documents
- Requirements and design: `docs/` (SRS, SDS, wireframes), changes since then: `docs/CHANGES.md`
- Test table: `docs/test-table.md` - bug log: `docs/bug-log.md` - refactoring: `docs/refactoring-before.md`
- Who did what: `docs/CONTRIBUTIONS.md` and `PROGRESS_LOG.md`

## Screenshots
(To be added.)
