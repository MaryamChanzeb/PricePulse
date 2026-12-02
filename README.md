# Price Pulse

A Chrome extension and web dashboard that tells online shoppers in Pakistan whether a store discount is real, and alerts them when a product reaches their target price.

SEL-311 Software Construction, Lab Group Project, Bahria University Islamabad (H11), BSE-5 Morning.
Instructor: Engr. Saad Mazhar Khan

## Members
- Maryam Chanzeb (09-131242-044)
- Zahra Latif (09-131242-092)

## What it does
- Reads the price on a shop's product page (Daraz built in; any other shop after you turn it on in the popup) and shows a verdict next to the price: **Genuine Deal**, **Inflated Discount** (inflated "was" price, or price raised before the sale), **Permanent Sale**, or, for a new product, **Early Tracking** (progress towards 3 checks over 7 days, a low-confidence first look at the discount, prices at other stores, and a one-click **Watch Price & Track**).
- Keeps a shared price history built from what shoppers see, with checks against wrong prices (more than 60% change is held for an admin).
- Lets shoppers watch products with a target price and sends **one** alert per price drop, live on the dashboard and as a number on the extension icon.

## Technology
Java 17, Spring Boot 3.5, Spring Data JPA, Spring Security (BCrypt, JWT), PostgreSQL on Supabase, JUnit 5, Mockito.
Chrome Extension (Manifest V3, plain JavaScript). Dashboard: HTML, CSS, JavaScript, Bootstrap 5, Chart.js.

## Folder structure
- `server/` Spring Boot application: `controller`, `service`, `repository`, `model`, `rules`, `exception`, `security`, `config`, `dto`; the dashboard and the Sample Store test pages are in `src/main/resources/static/`
- `extension/` Chrome extension: `manifest.json`, `background.js`, `content.js`, `adapters/`, `popup.*`
- `database/` `schema.sql`, `seed.sql`, `seed_sample_history.sql` (labelled SAMPLE DATA for the Sample Store)
- `docs/` proposal, SRS, SDS, wireframes, test table, refactoring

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
 Server: security filter (token + role) -> controller -> services -> repositories -> PostgreSQL (Supabase)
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
1. **Database (PostgreSQL on Supabase)** - create a project on supabase.com. In the project open **SQL Editor**,
   and run, one at a time and in this order, the contents of `database/schema.sql`, `database/seed.sql` and
   `database/seed_sample_history.sql` (New query > paste > Run). `schema.sql` deletes existing data.
   It also switches on Row Level Security, so Supabase's public web API cannot read the tables.
   Optional: also run `database/seed-data.sql` (safe to run again; it only adds missing rows). It adds a second
   test store, "Sample Store 2", so comparing stores and the early check work at once.
2. **Settings** - copy `server/src/main/resources/application-example.properties` to `application-local.properties`
   (same folder, never committed) and fill in: the Supabase **Session pooler** JDBC address (without the
   `?user=...&password=...` part, plus `?sslmode=require`), the user `postgres.<project id>`, the database password,
   a JWT secret (32+ random characters), and an admin email and password (8+ characters with a digit).
   Environment variables work too: `SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME`, `SPRING_DATASOURCE_PASSWORD`
   (or the short names `DB_URL`, `DB_USER`, `DB_PASSWORD`), plus `JWT_SECRET`, `ADMIN_EMAIL`, `ADMIN_PASSWORD`.
   Secrets are never written in a committed file.
3. **VS Code** - install "Extension Pack for Java" and open the `PricePulse` folder.

### Every time
1. Make sure you have internet and the Supabase project is active (a free project pauses after a week
   without use: open the Supabase dashboard and press **Restore**).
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
| A real Daraz product page | "Early Tracking 1/3 checks" on the first visit (no history yet), with a first, low-confidence look at the discount |
| Sample Store **Bluetooth Speaker Mini** (after `seed-data.sql`) | Orange "Early Tracking": discount looks suspicious, "1 of 3 checks • Day 1 of 7", "Also at Sample Store 2: Rs 3,099" |
| Sample Store **Power Bank 10000mAh** (after `seed-data.sql`) | Green "Early Tracking": discount looks fair so far |
| Click **Watch Price & Track** on the badge or in the popup | "Watching - alert at ..." (target 5% below the price); one more alert when the product has enough history |
| Any other shop's product page: popup > This page > **Turn on for this site** (or **Turn on for all shops**) > Allow | Badge under the price within a few seconds; pages that build the price late are waited for (up to 8 s) |
| Popup on a product page | Verdict, "Last 30 days" lowest / highest with a trend line, and "Other stores" with the same product's price |
| Extension popup on a product page > Watch with a target above the price | "Watching..." and the product on http://localhost:8080/dashboard.html |
| A second account records a price at or below your target | Alert pops up on the open dashboard within seconds; icon number within a minute |
| Log in on http://localhost:8080/ with the ADMIN_EMAIL / ADMIN_PASSWORD account | Admin panel: flagged prices (approve/reject), stores (add, enable, disable), summary |
| Stop the server, open the popup | "Price Pulse is offline"; store pages keep working |
| Tests: `mvn test` in `server/` | All tests pass |

Note: the same account visiting the same product again within 6 hours is ignored on purpose (FR-12),
so use a second account (for example a second Chrome profile) to trigger an alert.

## Documents
- Proposal, requirements, design and wireframes: `docs/` (PDF files)
- Test table: `docs/test-table.md` - refactoring before and after: `docs/refactoring-before.md`, `docs/refactoring.md`
- Weekly progress: `PROGRESS_LOG.md`

## Screenshots
Taken on the Sample Store test pages (SAMPLE DATA) with a local test database.

| | |
|---|---|
| ![Genuine Deal badge](docs/screenshots/badge-genuine.png) Genuine Deal | ![Inflated Discount badge](docs/screenshots/badge-inflated.png) Inflated Discount |
| ![Permanent Sale badge](docs/screenshots/badge-perpetual.png) Permanent Sale | ![Early Tracking badge](docs/screenshots/badge-early.png) Early Tracking on a new product |
| ![Popup](docs/screenshots/popup.png) Popup: verdict, last 30 days, other stores, Watch | ![Popup offline](docs/screenshots/popup-offline.png) Popup when the server is stopped (FR-42) |
| ![Dashboard](docs/screenshots/dashboard.png) Dashboard watchlist | ![Product page](docs/screenshots/product.png) Product page: price chart and verdict |
| ![Admin panel](docs/screenshots/admin.png) Admin: flagged prices, stores, summary | |
