# Price Pulse REST API (v1.0)

Base address: `http://localhost:8080` (or the address of the online server). Every answer is JSON.
Errors always have the same shape: `{"status": 400, "message": "..."}` (`GlobalExceptionHandler`).

Log in first and send the token with every call: `Authorization: Bearer <token>` (valid 24 hours).

| Role | Meaning |
|------|---------|
| Public | no token needed |
| Shopper | token of a SHOPPER account |
| Admin | token of the ADMIN account |

## Health and login

| Method | Path | Role | What it does |
|--------|------|------|--------------|
| GET | `/api/health` | Public | `{"status":"UP","database":"UP","version":"1.0.0","checkedAt":...}`; **503** with `"DOWN"` when the database does not answer within 2 s |
| POST | `/api/auth/signup` | Public | `{name, email, password}` (8+ characters, one digit) → `{token, name, email, role, dashboardPath}` |
| POST | `/api/auth/login` | Public | `{email, password}` → same as sign-up; 401 "Invalid email or password" |

## Prices and verdicts (Shopper)

| Method | Path | What it does |
|--------|------|--------------|
| POST | `/api/observations` | Records the price the extension read (`url, sku, title, imageUrl, price, claimedOriginalPrice, discountBadgeShown, currency`). Price must be > 0; a change of more than 60% is held for the admin (FLAGGED). Answers with the verdict |
| POST | `/api/observations/cards` | Records up to 40 product cards of one shop page (`pageUrl`, `cards`); one request per second. Answers with each card's product id and verdict |
| GET | `/api/products/{id}/verdict` | Latest verdict with `reason`, `realDiscountPct`, `claimedDiscountPct`, `earlyTracking` (`checks`, `day`, `progress`; only while there is no verdict), `confidence` and `saleStory` |
| GET | `/api/products/latest?ids=3,8` | Newest accepted price and verdict of up to 100 products (the extension's background sync) |
| GET | `/api/products/{id}/history?days=30\|90` | Accepted prices oldest first (for the chart), accepted and flagged counts, last seen |
| GET | `/api/products/{id}/compare` | The same product at other stores (title words at least 50% shared), cheapest first, at most 5 |
| GET | `/api/products/search?q=&store=&verdict=&sort=` | Tracked products with their latest price and verdict. `q`: title words (2+ letters) or a pasted page address; `store`: store name; `verdict`: `GENUINE`, `INFLATED`, `PERPETUAL` or `EARLY`; `sort`: `newest` (default), `lowest`, `highest`. At most 60 results |

`saleStory` (null when no sale is on or no earlier price is known) = `{earlierPrice, earlierAt, peakPrice, peakAt, salePrice, saleSince,
claimedPrice, claimedPct, realPct, summary}`. `peakPrice` is null when the price was not raised before the sale; `realPct` is
measured against `earlierPrice` and is negative when the sale price is higher.

`confidence` = `{"level": "HIGH" | "MEDIUM" | "EARLY", "signals": ["Long history: 50 days of prices.", ...]}`.
Points: 30+ days of history = 2 (7+ days = 1), 5+ price checks = 1, other stores agree = 1 (disagree = -1),
a Genuine verdict on a claimed discount of 50% or more = -1. 3 or more points is HIGH, otherwise MEDIUM;
a product without enough history is EARLY (`rules/VerdictConfidence`).

## Sample Store (made-up shop "Zaydan Men & Footwear")

| Method | Path | Role | What it does |
|--------|------|------|--------------|
| GET | `/api/sample-store` | Public | Products with price, "was" price, stage (`REGULAR`, `RAISED`, `SALE`), verdict and `saleStory`; the sale's name and date; `version` changes with every admin change |
| POST | `/api/admin/sample-store/raise` | Admin | Step 1. `{sku, price}`; no `sku` = every product, no `price` = the prepared price |
| POST | `/api/admin/sample-store/sale` | Admin | Step 2. `{sku, label, date, genuine, price, raiseFirst}`; `raiseFirst` does step 1 as well |
| POST | `/api/admin/sample-store/reset` | Admin | Back to three weeks of regular prices. Removes only this store's prices, verdicts and notifications |

## Watchlist and alerts (Shopper)

| Method | Path | What it does |
|--------|------|--------------|
| POST | `/api/watchlist` | `{productId, targetPrice}`; at most 20 products; 409 if already watched |
| POST | `/api/watchlist/by-link` | `{url, targetPrice?}`; the server reads the public page, saves the price and watches the product (target 5% below when empty); 422 if no price can be read |
| GET | `/api/watchlist` | Cards: current and target price, alert armed, verdict, 30-day lowest/highest, trend points, price checks, days tracked |
| PUT | `/api/watchlist/{id}` | `{targetPrice}`; the alert is armed again |
| DELETE | `/api/watchlist/{id}` | Stops watching |
| GET | `/api/notifications` | Newest first |
| GET | `/api/notifications/unread-count` | `{count}` |
| GET | `/api/notifications/stream` | Server-Sent Events: `unread-count` and `notification` events (live dashboard) |
| PUT | `/api/notifications/{id}/read` | Marks one as read |
| PUT | `/api/notifications/read-all` | Marks all as read → `{marked}` |
| GET | `/api/notifications/email-status` | `{enabled: true, mode: "SMTP" \| "LOG", delivering, from, address}`: SMTP = really sent from `from` (default `pricepulse.pk@gmail.com`); LOG = no mail password, each e-mail is written to the server log |
| POST | `/api/notifications/email-test` | Sends a test e-mail to the caller's own address → `{delivered, mode, from, address}`; 400 if one was sent in the last minute (for checking the mail setup; the dashboard has no button for it) |

A target alert is sent **once** when the price reaches the target and is armed again when the price goes back above it.
A drop of 20% or more in one step sends a percentage-drop alert.
Watchers are also told when a product gets its first real verdict, and when more history changes the outcome
(Genuine Deal, Inflated Discount, Permanent Sale); an outcome a watcher was already told is not repeated.
Each of these alerts is also e-mailed to the shopper's account address from `pricepulse.pk@gmail.com` (`AlertEmailService`); without `MAIL_PASSWORD` the e-mail is written to the server log instead.

## Admin

| Method | Path | What it does |
|--------|------|--------------|
| GET | `/api/admin/flagged` | Prices held by the 60% check |
| PUT | `/api/admin/observations/{id}` | `{decision: "APPROVE" \| "REJECT"}` |
| GET, POST | `/api/admin/stores` | List stores / add a store `{name, domain, currency}` |
| PUT | `/api/admin/stores/{id}` | `{supported: true \| false}` |
| GET | `/api/admin/summary` | Prices and verdicts per store |
| GET | `/api/admin/overview` | KPI cards: `shoppers`, `activeExtensionUsers` (sent a price in `activeDays` = 30 days), `trackedProducts`, `observations`, `flaggedWaiting`, `supportedStores`, `stores` |
| GET | `/api/admin/extension-users` | Shoppers with `maskedEmail`, `lastActivity` (latest price sent or product watched), `pricesSent`, `watching`, `status` (`ACTIVE` 7 days, `IDLE` 30 days, `INACTIVE`, `NO_ACTIVITY`); most recent first, at most 200 |
| POST | `/api/admin/tracker/run` | Runs the automatic price collection now |
| POST | `/api/admin/products/{id}/archive-lookup` | Looks for older prices in the Internet Archive |
| POST | `/api/admin/products/{id}/reanalyse` | Works the verdict out again from the current history |
| POST | `/api/admin/stores/{id}/discover` | Reads more products of a store from its sitemap |

## Quick check with curl

```bash
curl http://localhost:8080/api/health
TOKEN=$(curl -s -X POST http://localhost:8080/api/auth/login -H "Content-Type: application/json" \
  -d '{"email":"you@example.com","password":"YourPassword1"}' | sed 's/.*"token":"\([^"]*\)".*/\1/')
curl -H "Authorization: Bearer $TOKEN" "http://localhost:8080/api/products/search?q=earbuds&sort=lowest"
```
