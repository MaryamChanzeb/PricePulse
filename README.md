# Price Pulse

A Chrome extension and web dashboard that tells online shoppers in Pakistan whether a store discount is real, and alerts them when a product reaches their target price.

SEL-311 Software Construction, Lab Group Project, Bahria University Islamabad (H11), BSE-5 Morning.
Instructor: Engr. Saad Mazhar Khan

## Members
- Maryam Chanzeb (09-131242-044)
- Zahra Latif (09-131242-092)

## What it does
- **Public landing page** at the site's address: what Price Pulse does, the three discount tricks it catches, a before-and-after sale example, a live preview of the sample store and how to install and connect the extension. No login is needed to read it; **Log in / Sign up** and **Get the extension** are in the navbar.
- Reads the price on a shop's product page and on every product card you scroll past (on every shop from the start, Daraz, Shopify shops such as Outfitters, Saya, Sapphire, Ethnic and The Hanger, and shops whose product addresses end in a code and .html such as Khaadi; a shop can be turned off in the popup), with nothing to press, and shows a verdict next to the price: **Genuine Deal**, **Inflated Discount** (inflated "was" price, or price raised before the sale), **Permanent Sale**, or **Tracking** while the history is still short. During a sale it shows the price before the sale, any rise just before it and the sale price.
- Keeps a shared price history built from what shoppers see, with checks against wrong prices (more than 60% change is held for an admin).
- Lets shoppers watch products with a target price and sends **one** alert per price drop, live on the dashboard and as a number on the extension icon.
- Says how sure each verdict is: **High** or **Medium confidence** (from history length, number of checks, other stores' prices and the size of the claimed discount) or **Early Tracking**.
- Dashboard with five views, switched without reloading: **Home** ("Is that discount real?" check, how it works, live market snapshot, workflow), **Watchlist** (filters All / Near target / Triggered / Early tracking, sorting, CSV export), **Compare**, **Alerts** (filters, e-mail status) and **Sample store** (test pages with the verdict each should get). Addresses `dashboard.html#home`, `#watchlist`, `#compare`, `#alerts`, `#store`.
- Dashboard **Compare** view: search every tracked product (or paste a page address), filter by verdict (Genuine Deals, Inflated Discounts, Permanent Sales, Early Tracking) and store, sort by lowest price, and open "Compare stores" with the **Best price** marked.
- **E-mail alerts** from `pricepulse.pk@gmail.com`: when a watched product reaches its target, or its price history settles the verdict (Genuine Deal or Inflated Discount, or a later change between them), the shopper also gets an e-mail with the prices, the 30-day lowest and highest, the verdict and links back to the dashboard. Each outcome is e-mailed once. Without the mail password the server writes each e-mail to its log instead (`[Email Alert -> user from pricepulse.pk@gmail.com]`). Locally, put `pricepulse.mail.password=<app password>` in the git-ignored `server/src/main/resources/application-local.properties`. Note: Render's free plan blocks outgoing SMTP (ports 25, 465, 587), so e-mail from an online server needs a paid Render instance.
- **Admin portal**: a sidebar with **Dashboard** (key figures: shoppers, active today, products viewed, usage time, flagged prices, with charts), **Extension users** (masked address, usage time, last activity, products viewed, status), **Flagged prices** (approve or reject) and the **Sample Store** sale simulator. Stores and the summary per store are still in the admin API (`/api/admin/stores`, `/api/admin/summary`), not in the portal.
- **+ Add by link**: paste a product page's address on the dashboard; the server reads the page and adds it to the watchlist, without the extension.
- Exports the watchlist and a product's price history as CSV, and copies or shares a short "deal card" with the verdict.

## Technology
Java 17, Spring Boot 3.5, Spring Data JPA, Spring Security (BCrypt, JWT), PostgreSQL on Supabase, JUnit 5, Mockito.
Chrome Extension (Manifest V3, plain JavaScript; a local SQLite database per account, run in the browser with sql.js / WebAssembly). Dashboard: HTML, CSS, JavaScript, Bootstrap 5, Chart.js.

## Folder structure
- `server/` Spring Boot application (`Dockerfile` to put it online): `controller`, `service`, `repository`, `model`, `rules`, `exception`, `security`, `config`, `dto`; the dashboard and the Sample Store test pages are in `src/main/resources/static/`
- `extension/` Chrome extension: `config.js` (server address), `manifest.json`, `background.js`, `content.js`, `adapters/`, `popup.*`, `localStore.js` (local SQLite database per account), `tracker.js`, `vendor/sqljs/` (SQLite as WebAssembly, MIT licence)
- `database/` `schema.sql`, `seed.sql`, `seed_sample_history.sql` (labelled SAMPLE DATA for the Sample Store), `migrate-tracker.sql`, `test-history.sql` (SAMPLE DATA for five real products)
- `docs/` proposal, SRS, SDS, wireframes, test table, refactoring, `api.md` (every REST endpoint)

## How it works (workflow)

```
 Shopper opens a product page (any shop, unless the shopper turned that site off in the popup, or the local Sample Store)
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
3. Website: open **http://localhost:8080/** (the public landing page) and press **Log in** or **Sign up**.
4. Extension: `chrome://extensions` > Developer mode > **Load unpacked** > choose the `extension/` folder
   (after an update the popup notices that the background part is older than its own files and reloads the extension once by itself). Chrome asks once, when the extension is added, to let it read the
   sites you visit: Price Pulse is then on for every shop at once, with no question per site. Pin it, then log in on the
   website: the extension is logged in with the same account by itself (or log in from the toolbar icon).

### Check that it works
| Check | What you should see |
|-------|---------------------|
| http://localhost:8080/sample-store/ | List of 5 Sample Store products |
| Open each Sample Store product with the extension logged in | Badge under the price: green Genuine Deal, red Inflated Discount (2 pages), amber Permanent Sale, grey Not enough data yet |
| A real Daraz product page | "Tracking · day 1" on the first visit (no history yet), with a first, low-confidence look at the discount |
| Sample Store **Bluetooth Speaker Mini** (after `seed-data.sql`) | Orange "Early Tracking": discount looks suspicious, "Tracking · day 1", "Also at Sample Store 2: Rs 3,099" |
| Sample Store **Power Bank 10000mAh** (after `seed-data.sql`) | Green "Early Tracking": discount looks fair so far |
| Click **Watch Price & Track** on the badge or in the popup | "Watching - alert at ..." (target 5% below the price); one more alert when the product has enough history |
| Any other shop's product page, no setup | Badge under the price within a few seconds; pages that build the price late are waited for (up to 8 s). Popup > This page > **Turn off for this site** leaves that shop alone |
| A shop's category page, no setup (for example outfitters.com.pk/collections/men-t-shirts, pk.khaadi.com/new-in/, saya.pk/collections/all) | A small **Tracked** badge with a pulse icon in a free corner of each product picture, never over the name, price or the shop's own buttons; each card you scroll past is saved locally and sent to the server; Turn off for this site removes them |
| Popup on a product page | Verdict, "Last 30 days" lowest / highest with a trend line, and "Other stores" with the same product's price |
| Extension popup on a product page > Watch with a target above the price | "Watching..."; popup > **Watchlist** shows a summary; **Open full watchlist** opens http://localhost:8080/dashboard.html#watchlist already logged in |
| Dashboard **Watchlist** | One card per product: now / target / 30-day lowest and highest, trend line with the target dashed (hover a point for its price), verdict or Early Tracking, Price history, Edit target, Compare stores, Remove; chips Near target / Triggered / Early tracking and the sort list change the cards; works on a phone |
| Dashboard **Home**, **Alerts**, **Sample store** | Home: hero check box, market snapshot with verdict counts; Alerts: Unread / Price drops / Verdicts filters and the list of alert kinds; Sample store: 7 test products with the expected verdict |
| A second account records a price at or below your target | Toast on the open dashboard within a second; a Chrome desktop notification and the icon number within 30 seconds (also with the popup closed); the alert is in the dashboard **Alerts** tab (Mark as read, Mark all as read) and the popup Alerts tab |
| Dashboard **Edit target** | Quick choices −5% / −10% / −20% of today's price and a slider; "Target saved" toast |
| Dashboard **Compare** (or type in the "Is that discount real?" box) | Products with price and verdict; chips filter by verdict, store list, sort by lowest price; **Compare stores** shows the same product at other stores with **Best price** |
| Product page | Chart with 30/90 days, lowest (green) and highest (red) points, the claimed "was" price dashed; confidence badge with its reasons; **Share deal card**; **CSV**; other stores with the best price |
| With `MAIL_PASSWORD` set: a watched product reaches the target, or gets its first real verdict | The alert appears on the dashboard and the same alert arrives by e-mail at the account's address (product, store, prices, 30-day lowest/highest, verdict, links); the same verdict is never e-mailed twice |
| Dashboard **Watchlist > + Add by link** with a product page's address | "Added" with the product's card; a page without readable product data gives a clear message |
| http://localhost:8080/api/health | `{"status":"UP","database":"UP","version":"1.0.0",...}` (503 when the database is down) |
| Log in on http://localhost:8080/ with the ADMIN_EMAIL / ADMIN_PASSWORD account | Admin panel: **Check prices now**, flagged prices (approve/reject), stores (add, enable, disable, **Find products**), summary. The admin and a shopper can be logged in at the same time in one browser |
| Stop the server, open the popup | "Price Pulse is offline"; store pages keep working |
| Tests: `mvn test` in `server/` | All tests pass |

Note: the same account visiting the same product again within 6 hours is ignored on purpose (FR-12),
so use a second account (for example a second Chrome profile) to trigger an alert.

## Website and extension

| Page | Who | What it shows |
|------|-----|---------------|
| `/` (landing page) | everyone | What Price Pulse does, an example sale, the live sample store, install steps, extension status |
| `login.html` | everyone | Log in and sign up (`?tab=signup` opens sign-up). A private link explains why the login is needed and returns afterwards |
| `dashboard.html` | shoppers | Home with the extension status, Watchlist, Compare, Alerts, Sample store |
| `admin.html` | admin | Overview, Extension users, Flagged prices, Sample store simulator |
| `/sample-store/zaydan/` | everyone | The made-up shop used to show a fake sale live |

All private data comes from `/api`, which needs a login (shopper) or the admin role. The extension's `site-bridge.js` runs
only on Price Pulse's own pages: it tells the page whether the extension is installed and connected. When a shopper is
logged in on the website and the extension is logged out or uses another account, the page connects it by itself; the
extension first checks the login with the server.

**Compare stores** opens a side panel with Store, Current price, Best price, Match, Last seen and Open, cheapest first.
The server keeps one listing per store (the closest title match, the cheaper one on a tie), and the page drops copies of
the same listing.

**Speed:** the popup shows the saved login and the page's verdict at once and checks the server at the same time. The same
product at the same price seen again within 10 minutes (a reload, the back button) is answered from memory instead of a new
request, and the popup's history and other-store prices for a product are kept for 2 minutes.

## Automatic price collection (tracker)

Besides the prices shoppers send, the server collects prices itself:

- **Every 6 hours** (`ScheduledPriceTrackerService`): reads again the pages of products that someone watches or that
  were seen in the last 30 days (at most 100 per run, one page every 2 s) and records the price as source `TRACKER`.
  A page tried less than 5 hours ago is skipped. The first run starts 5 minutes after the server starts.
- **New shop** (`StoreDiscoveryService`): when a shopper sends the first price of a shop Price Pulse did not know,
  the server reads up to 20 more of that shop's products from its sitemap (robots.txt, else `/sitemap.xml`),
  or from the product links on the page.
- **Past prices** (`ArchiveLookupService`): a new product with fewer than 3 prices is looked up once in the
  Internet Archive (Wayback Machine CDX, copies from the last 60 days). Older prices found there are added with
  the date of the archived copy (source `ARCHIVE`) and the verdict is worked out again.
- Pages are read safely: only public `http`/`https` addresses on ports 80/443 (never a private network),
  each shop's robots.txt is obeyed, at most 3 redirects, 10 s and 3 MB per page.

**Before starting the new server on an existing Supabase database**, run `database/migrate-tracker.sql` once in the
Supabase **SQL Editor** (safe to run again). A fresh `schema.sql` already contains these changes.

Settings (`application.properties`, all `pricepulse.tracker.*`): `enabled`, `interval` (PT6H), `initial-delay`
(PT5M), `max-products-per-run`, `discovery-enabled`, `discovery-max-products` (20), `archive-enabled`,
`archive-lookback-days` (60). `allowed-local-hosts=localhost:8080` lets the tracker read the Sample Store on this
computer; **leave it empty on a public server**.

The first and third of these are also buttons in the admin panel (**Check prices now**, **Find products**). By request, send the admin's token as `Authorization: Bearer <token>`:

| Request | What it does |
|---------|--------------|
| `POST /api/admin/tracker/run` | Runs the 6-hourly tracker now; answers pages checked, prices recorded / flagged / unchanged, problems |
| `POST /api/admin/products/{id}/archive-lookup` | Looks the product up in the Internet Archive again; answers copies found, prices added, new verdict |
| `POST /api/admin/stores/{id}/discover` | Reads up to 20 products of that shop from its sitemap |
| `POST /api/admin/products/{id}/reanalyse` | Works the verdict out again from the current history (after approving a flagged price or loading test history) |

### How to test it
1. Log in and keep the token (PowerShell):
   `$t = (Invoke-RestMethod http://localhost:8080/api/auth/login -Method Post -ContentType 'application/json' -Body '{"email":"<ADMIN_EMAIL>","password":"<ADMIN_PASSWORD>"}').token`
2. **Tracker**: `Invoke-RestMethod http://localhost:8080/api/admin/tracker/run -Method Post -Headers @{Authorization="Bearer $t"}`
   - the Sample Store pages are read and `pagesChecked` is above 0. Run it again at once: `pagesChecked` is 0
   (pages tried less than 5 hours ago are skipped). The automatic run writes `Price tracker: ... pages checked` in the server log.
3. **Wayback lookup**: with the extension on, open a public product page that is new to Price Pulse, for example
   `https://www.allbirds.com/products/mens-wool-runners`. The badge says
   "Early Tracking"; about 10 s later the extension asks again and, if archived copies were found, the verdict
   uses the older prices. The product's page on the dashboard shows the added points. Or press it by hand:
   `Invoke-RestMethod http://localhost:8080/api/admin/products/<id>/archive-lookup -Method Post -Headers @{Authorization="Bearer $t"}`.
4. **New shop**: `Invoke-RestMethod http://localhost:8080/api/admin/stores/<Sample Store id>/discover -Method Post -Headers @{Authorization="Bearer $t"}`
   reads `http://localhost:8080/sitemap.xml` (the 7 Sample Store pages).

Limits: shops that build the price with JavaScript (often Daraz) cannot be read by the server - the extension still
works there; pages with no product data (only a visible price) are not read; not every page is in the Internet Archive.

## Show a fake sale live (Sample Store)

**Zaydan Men & Footwear** is a made-up shop inside Price Pulse: `http://localhost:8080/sample-store/zaydan/`. The server gives its
8 products three weeks of regular prices at the first start (`SAMPLE_STORE_SEED=false` switches this off). No database script is needed.

1. Log in to the extension as a shopper and open a product, for example the Leather Loafers (Rs 6,500). Leave the page open.
2. In a second window log in as admin, open **Sample store** and press **Reset store**, so the history ends yesterday.
3. Press **1. Raise price**: the shop page changes to Rs 8,900 by itself within a few seconds.
4. Press **2. Announce sale**: banner, crossed-out Rs 8,900, now Rs 6,800. The badge says **Inflated Discount**, Rs 6,500 → 8,900 → 6,800.
5. Show **Price history**, the dashboard's **Sample store** view and, if the product is watched, the alert.
6. **Reset store**, choose **Genuine markdown** and press **Run in one click**: Rs 6,500 → 4,800, **Genuine Deal**.

The shop has its own store entry (`zaydan.sample-store`). Its prices use the same rules as every shop but never count in the admin figures,
the Home snapshot, the comparison with real shops or the daily sale e-mail.

## How the verdict works

Tracking needs no click. A product is recorded when its card scrolls into view or its page is opened, on sale or not, and
its history starts with that first price. After that the server re-reads it about once a day (watched products every
6 hours). There is **no minimum number of checks**. A verdict needs:

- **7 days of history** (`min-history-days`), and
- for a product on sale, **a price from before the sale**. A product first seen during its sale has nothing to compare with,
  so it gets a verdict only once such a price is known or after 30 days.

Until then the badge shows "Tracking · day N" with a low-confidence first look. During a sale the badge, the popover, the
product page and the e-mails show the price before the sale, the raised price (if it rose 15% or more in the 14 days before)
and the sale price, next to the discount the store claims.

**Price alerts are optional.** Setting a target only adds an alert. A sale on a product you only looked at is reported in one
e-mail a day at most, with up to 5 products (`SEEN_ALERTS_ENABLED=false` turns this off).

**In the browser** (`extension/localStore.js`, `extension/tracker.js`): the extension keeps a local SQLite database for each account (`pricepulse-local-<hash of the e-mail>.sqlite`, or `pricepulse-local-guest.sqlite` while logged out), so two people on one browser profile never see each other's data. It has four tables: `products` and `points` (the local price history, at most 120 prices per product and 3,000 products), `watch_items` (a copy of your price alerts, shown in the popup when the server is offline) and `preferences` (this account's settings, such as which alerts were already shown). SQLite runs as WebAssembly (sql.js 1.13, in `extension/vendor/sqljs/`), and the file is kept in the browser's storage. Nothing in it is sent to the server; a history from an older version is moved in once. Every 3 hours while Chrome is open, the extension copies the newest prices from
the server. Products seen while logged out are read by the extension itself, up to 15 pages per run, without cookies, only on
shops you did not turn off.

With enough history every rule runs; when several match, the first in this list wins:

| Verdict | When |
|---------|------|
| Inflated Discount | the crossed-out "was" price is more than 10% above the highest real price of the last 60 days, or the sale price is not lower than the price before the sale |
| Price Hike Before Sale | the price rose by 15% or more in the 14 days before the sale, and the sale price is not lower than before the rise |
| Permanent Sale | tracked for 30+ days, 5+ prices in the last 30 days, and the sale badge on 80% or more of them |
| Genuine Deal | none of the above (the answer also says how far the price is below its 30-day median) |

All thresholds are in `application.properties` (`pricepulse.rules.*`).

### Testing verdicts without waiting 7 days
- The **Sample Store** (`seed_sample_history.sql`) already has history for every verdict type.
- `database/test-history.sql` (SAMPLE DATA) adds made-up older prices to five real products (one Daraz, four
  Sapphire), one per verdict type. Visit the products once with the extension, run the script in the Supabase
  SQL Editor, then let the admin work the verdicts out again:
  `Invoke-RestMethod http://localhost:8080/api/admin/products/<id>/reanalyse -Method Post -Headers @{Authorization="Bearer $t"}`.
  The rows belong to the placeholder account `sample-data@pricepulse.local` and the script explains how to remove them.

## Putting it online

The server runs anywhere that runs a Docker image (Render, Railway, Fly.io); the database stays on Supabase.

1. **Server** - create a web service from this repository with root directory `server/` (it uses `server/Dockerfile`).
   Set these environment variables on the host (never in a file):

   | Variable | Value |
   |----------|-------|
   | `DB_URL` | Supabase > Connect > **Session pooler** JDBC address, plus `?sslmode=require` |
   | `DB_USER` | `postgres.<project id>` |
   | `DB_PASSWORD` | the database password |
   | `JWT_SECRET` | 32+ random characters (a new one, not the local one) |
   | `ADMIN_EMAIL`, `ADMIN_PASSWORD`, `ADMIN_NAME` | the admin account created at the first start |
   | `TRACKER_ALLOWED_LOCAL_HOSTS` | empty (there is no local Sample Store online) |
   | `MAIL_PASSWORD` | the Gmail **app password** of `pricepulse.pk@gmail.com`; e-mail alerts are then really sent. Without it each alert e-mail is written to the server log. `MAIL_HOST`, `MAIL_PORT`, `MAIL_USERNAME`, `MAIL_FROM` default to `smtp.gmail.com`, `587`, `pricepulse.pk@gmail.com`, `pricepulse.pk@gmail.com` and only need setting for another mail server |
   | `APP_URL` | the server's own address, used for the links in e-mails |

   Every variable is listed in `.env.example` (example values only).

   `PORT` is set by the host. The image never contains `application-local.properties`.
2. **Extension** - in `extension/config.js` set `API_ORIGIN` to the server's address (for example
   `https://price-pulse.onrender.com`), in `extension/manifest.json` replace every
   `http://localhost:8080` (`host_permissions`, the Sample Store entry, the excluded Price Pulse site and the `site-bridge.js`
   entry of `content_scripts`) with the same address (this lets the website see and connect the extension), and reload the extension. The popup's "Open dashboard" link follows `API_ORIGIN`.
3. **Check** - open `<address>/api/health` (should say `"database":"UP"`; set it as the host's health check path),
   then the address itself (dashboard), log in from the popup, open a product page.

Free hosts put the server to sleep after some minutes without visits; the first request then takes up to a minute,
and the 6-hourly tracker only runs while the server is awake.

## Documents
- Proposal, requirements, design and wireframes: `docs/` (PDF files). `PricePulse SRS v2.pdf` and `PricePulse SDS v2.pdf` describe the final version and list every change with its reason
- High-fidelity prototype: open `docs/prototype/index.html` in a browser (five clickable screens)
- Test table: `docs/test-table.md` - refactoring before and after: `docs/refactoring-before.md`, `docs/refactoring.md`
- REST API: `docs/api.md`
- Weekly progress: `PROGRESS_LOG.md`

## Screenshots
Taken on the Sample Store test pages (SAMPLE DATA) with a local test database.

| | |
|---|---|
| ![Landing page](docs/screenshots/landing.png) Public landing page, no login needed | ![Sample Store during a sale](docs/screenshots/sample-store-sale.png) Sample Store during a sale |
| ![Genuine Deal badge](docs/screenshots/badge-genuine.png) Genuine Deal | ![Inflated Discount badge](docs/screenshots/badge-inflated.png) Inflated Discount |
| ![Permanent Sale badge](docs/screenshots/badge-perpetual.png) Permanent Sale | ![Price before the sale](docs/screenshots/badge-popover.png) Popover: the price before the sale, the raised price and the sale price |
| ![Popup](docs/screenshots/popup.png) Popup: verdict, last 30 days, other stores, Watch | ![Popup offline](docs/screenshots/popup-offline.png) Popup when the server is stopped (FR-42) |
| ![Dashboard](docs/screenshots/dashboard.png) Dashboard: watchlist cards | ![Dashboard alerts](docs/screenshots/dashboard-alerts.png) Dashboard: alerts feed |
| ![Watchlist card on a phone](docs/screenshots/dashboard-phone-card.png) Dashboard on a phone | ![Product page](docs/screenshots/product.png) Product page: chart with lowest/highest, verdict with confidence, best price |
| ![Popup watchlist summary](docs/screenshots/popup-watchlist.png) Popup: watchlist summary | ![Popup alerts](docs/screenshots/popup-alerts.png) Popup: alerts |
| ![Home](docs/screenshots/dashboard-home.png) Dashboard: Home | ![Compare tab](docs/screenshots/dashboard-compare.png) Dashboard: Compare tab with filters |
| ![Admin dashboard](docs/screenshots/admin.png) Admin portal: key figures | ![Extension users](docs/screenshots/admin-users.png) Admin portal: extension users with usage time |
| ![Sale simulator](docs/screenshots/admin-sample-store.png) Admin portal: Sample Store sale simulator | ![Tracking on a real shop](docs/screenshots/badge-outfitters.png) Tracking without a click on a real shop (Outfitters) |
