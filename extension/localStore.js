// Price Pulse local store: this browser's own data, kept in a SQLite database inside the extension.
//
// SQLite runs in the browser as WebAssembly (sql.js, vendor/sqljs/). Each account has its own database file
// ("pricepulse-local-<hash of the e-mail>.sqlite", or "pricepulse-local-guest.sqlite" while logged out), so two
// people who use the same browser profile never see each other's history, watchlist or settings. The file is
// kept in the browser's storage (IndexedDB "pricepulse-sqlite") and written back a moment after each change.
//
// Tables of one account:
//   products     every product page and product card the extension read on a turned-on shop
//   points       the prices of each product over time (the local history cache)
//   watch_items  the shopper's price alerts as the server last sent them, so they can be shown offline
//   preferences  this account's settings in this browser (name -> JSON value)
//
// The shared history of all shoppers stays on the server (PostgreSQL on Supabase); nothing in this store is sent
// anywhere. tracker.js keeps it up to date in the background.
//
// Loaded by background.js with importScripts() after vendor/sqljs/sql-wasm.js; only the background worker opens it.

const PPLocal = (() => {
  'use strict';

  const SCHEMA_VERSION = 1;
  const MAX_PRODUCTS = 3000;              // oldest products (by last visit) are removed above this
  const MAX_POINTS_PER_PRODUCT = 120;
  const SAME_PRICE_MS = 6 * 3600 * 1000;  // the same price again within 6 hours is one visit, not a new point (as FR-12)
  const SAME_CHECK_MS = 20 * 3600 * 1000; // a background check with the same price: one point a day
  const SAVE_DELAY_MS = 300;              // changes made close together are written to the file once

  const FILES_DB = 'pricepulse-sqlite';   // IndexedDB database that holds one SQLite file per account
  const FILES_STORE = 'files';

  const SCHEMA = `
    CREATE TABLE IF NOT EXISTS products (
      key         TEXT PRIMARY KEY,
      url         TEXT NOT NULL,
      host        TEXT NOT NULL,
      title       TEXT,
      image_url   TEXT,
      currency    TEXT,
      first_seen  INTEGER NOT NULL,
      last_seen   INTEGER NOT NULL,
      last_price  REAL,
      last_was    REAL,
      visits      INTEGER NOT NULL DEFAULT 0,
      product_id  INTEGER,
      verdict     TEXT,
      checked_at  INTEGER
    );
    CREATE INDEX IF NOT EXISTS products_last_seen ON products (last_seen);
    CREATE TABLE IF NOT EXISTS points (
      id      INTEGER PRIMARY KEY AUTOINCREMENT,
      key     TEXT NOT NULL REFERENCES products (key),
      price   REAL NOT NULL CHECK (price > 0),
      was     REAL,
      at      INTEGER NOT NULL,
      source  TEXT NOT NULL
    );
    CREATE INDEX IF NOT EXISTS points_by_key ON points (key, at);
    CREATE TABLE IF NOT EXISTS watch_items (
      item_id       INTEGER PRIMARY KEY,
      product_id    INTEGER,
      target_price  REAL,
      data          TEXT NOT NULL,
      saved_at      INTEGER NOT NULL
    );
    CREATE TABLE IF NOT EXISTS preferences (
      name        TEXT PRIMARY KEY,
      value       TEXT NOT NULL,
      updated_at  INTEGER NOT NULL
    );`;

  let sqlPromise = null;                  // the SQLite engine, loaded once
  let open = { name: null, promise: null };

  function engine() {
    if (!sqlPromise) {
      sqlPromise = initSqlJs({ locateFile: (file) => chrome.runtime.getURL('vendor/sqljs/' + file) });
    }
    return sqlPromise;
  }

  async function databaseName() {
    const stored = await chrome.storage.local.get('session');
    const email = stored.session && stored.session.email ? String(stored.session.email).trim().toLowerCase() : '';
    if (!email) {
      return 'pricepulse-local-guest';
    }
    const digest = await crypto.subtle.digest('SHA-256', new TextEncoder().encode(email));
    const hex = Array.from(new Uint8Array(digest), (b) => b.toString(16).padStart(2, '0')).join('');
    return 'pricepulse-local-' + hex.slice(0, 16);
  }

  // ---------- the database files (IndexedDB holds the bytes of each SQLite file) ----------

  function request(req) {
    return new Promise((resolve, reject) => {
      req.onsuccess = () => resolve(req.result);
      req.onerror = () => reject(req.error);
    });
  }

  function filesDatabase() {
    const req = indexedDB.open(FILES_DB, 1);
    req.onupgradeneeded = () => req.result.createObjectStore(FILES_STORE);
    return request(req);
  }

  async function readFile(name) {
    const files = await filesDatabase();
    try {
      return await request(files.transaction(FILES_STORE, 'readonly').objectStore(FILES_STORE).get(name + '.sqlite'));
    } finally {
      files.close();
    }
  }

  async function writeFile(name, bytes) {
    const files = await filesDatabase();
    try {
      const tx = files.transaction(FILES_STORE, 'readwrite');
      tx.objectStore(FILES_STORE).put(bytes, name + '.sqlite');
      await new Promise((resolve, reject) => {
        tx.oncomplete = resolve;
        tx.onerror = () => reject(tx.error);
        tx.onabort = () => reject(tx.error);
      });
    } finally {
      files.close();
    }
  }

  async function openDatabase(name) {
    const SQL = await engine();
    const bytes = await readFile(name);
    const database = { name: name, sql: bytes ? new SQL.Database(new Uint8Array(bytes)) : new SQL.Database(), timer: null };
    database.sql.run(SCHEMA);
    database.sql.run('PRAGMA user_version = ' + SCHEMA_VERSION);
    if (!bytes) {
      await importOldHistory(database, name);
      await saveNow(database);
    }
    return database;
  }

  // The database of the account that is logged in now (opened once; when the account changes, the old one is
  // written to its file and closed).
  async function db() {
    const name = await databaseName();
    if (open.name !== name) {
      const previous = open.promise;
      open = { name: name, promise: openDatabase(name) };
      if (previous) {
        previous.then(async (old) => {
          await saveNow(old);
          old.sql.close();
        }).catch(() => {});
      }
    }
    return open.promise;
  }

  async function saveNow(database) {
    if (database.timer) {
      clearTimeout(database.timer);
      database.timer = null;
    }
    await writeFile(database.name, database.sql.export());
  }

  function saveSoon(database) {
    if (database.timer) {
      clearTimeout(database.timer);
    }
    database.timer = setTimeout(() => {
      database.timer = null;
      writeFile(database.name, database.sql.export()).catch(() => {});
    }, SAVE_DELAY_MS);
  }

  // Writes any pending change at once (used before the account changes).
  async function flush() {
    if (open.promise) {
      const database = await open.promise;
      if (database.timer) {
        await saveNow(database);
      }
    }
  }

  // Versions before SQLite kept the history in an IndexedDB database with the same name. Its products and prices
  // are copied once into the new SQLite file, then the old database is deleted.
  async function importOldHistory(database, name) {
    if (!indexedDB.databases || !(await indexedDB.databases()).some((info) => info.name === name)) {
      return;
    }
    const old = await request(indexedDB.open(name));
    try {
      if (old.objectStoreNames.contains('products') && old.objectStoreNames.contains('points')) {
        const tx = old.transaction(['products', 'points'], 'readonly');
        const [products, points] = await Promise.all([
          request(tx.objectStore('products').getAll()), request(tx.objectStore('points').getAll())]);
        transaction(database, () => {
          for (const p of products) {
            database.sql.run(`INSERT OR REPLACE INTO products (key, url, host, title, image_url, currency, first_seen,
                last_seen, last_price, last_was, visits, product_id, verdict, checked_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`,
              [p.key, p.url || p.key, p.host || hostOf(p.key), p.title || null, p.imageUrl || null, p.currency || null,
                p.firstSeen || p.lastSeen || Date.now(), p.lastSeen || Date.now(), num(p.lastPrice), num(p.lastWas),
                p.visits || 0, p.productId || null, p.verdict || null, p.checkedAt || null]);
          }
          for (const point of points) {
            if (Number(point.price) > 0) {
              database.sql.run('INSERT INTO points (key, price, was, at, source) VALUES (?, ?, ?, ?, ?)',
                [point.key, Number(point.price), num(point.was), point.at, point.source || 'card']);
            }
          }
        });
      }
    } finally {
      old.close();
    }
    await request(indexedDB.deleteDatabase(name)).catch(() => {});
  }

  // ---------- small SQL helpers ----------

  function num(value) {
    return value === null || value === undefined || !Number.isFinite(Number(value)) ? null : Number(value);
  }

  function hostOf(key) {
    try {
      return new URL(key).host;
    } catch (notAUrl) {
      return '';
    }
  }

  function rows(database, sql, params) {
    const statement = database.sql.prepare(sql);
    try {
      statement.bind(params || []);
      const result = [];
      while (statement.step()) {
        result.push(statement.getAsObject());
      }
      return result;
    } finally {
      statement.free();
    }
  }

  function row(database, sql, params) {
    return rows(database, sql, params)[0] || null;
  }

  // Runs work() in one SQLite transaction and schedules the file to be written.
  function transaction(database, work) {
    database.sql.run('BEGIN');
    try {
      const result = work();
      database.sql.run('COMMIT');
      return result;
    } catch (error) {
      database.sql.run('ROLLBACK');
      throw error;
    } finally {
      saveSoon(database);
    }
  }

  // Row of the products table -> the object shape the rest of the extension uses.
  function productOf(r) {
    return r && {
      key: r.key, url: r.url, host: r.host, title: r.title, imageUrl: r.image_url, currency: r.currency,
      firstSeen: r.first_seen, lastSeen: r.last_seen, lastPrice: r.last_price, lastWas: r.last_was,
      visits: r.visits, productId: r.product_id, verdict: r.verdict, checkedAt: r.checked_at
    };
  }

  function pointOf(r) {
    return { id: r.id, key: r.key, price: r.price, was: r.was, at: r.at, source: r.source };
  }

  // "https://www.shop.pk/collections/men/products/shirt/?v=1" -> "https://www.shop.pk/products/shirt"
  // (a card's link and the product page itself must give the same key)
  function keyOf(pageUrl) {
    try {
      const url = new URL(pageUrl);
      const path = url.pathname.replace(/\/+$/, '').replace(/^\/collections\/[^/]+(?=\/products\/)/, '');
      return url.protocol + '//' + url.host.toLowerCase() + path;
    } catch (notAUrl) {
      return null;
    }
  }

  function lastPoint(database, key) {
    const r = row(database, 'SELECT * FROM points WHERE key = ? ORDER BY at DESC, id DESC LIMIT 1', [key]);
    return r ? pointOf(r) : null;
  }

  function trimPoints(database, key) {
    database.sql.run(`DELETE FROM points WHERE key = ? AND id NOT IN
        (SELECT id FROM points WHERE key = ? ORDER BY at DESC, id DESC LIMIT ?)`, [key, key, MAX_POINTS_PER_PRODUCT]);
  }

  // ---------- local price history ----------

  // entries: [{ url, title, imageUrl, currency, price, was, source: 'page' | 'card' }]; at = now.
  // Returns the keys that were saved.
  async function record(entries) {
    const database = await db();
    const now = Date.now();
    const keys = transaction(database, () => {
      const saved = [];
      for (const entry of entries) {
        const key = keyOf(entry.url);
        const price = Number(entry.price);
        if (!key || !Number.isFinite(price) || price <= 0) {
          continue;
        }
        const was = Number(entry.was) > price ? Number(entry.was) : null;
        database.sql.run(`INSERT INTO products (key, url, host, title, image_url, currency, first_seen, last_seen,
              last_price, last_was, visits)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 1)
            ON CONFLICT (key) DO UPDATE SET
              title = COALESCE(excluded.title, title), image_url = COALESCE(excluded.image_url, image_url),
              currency = COALESCE(excluded.currency, currency), last_seen = excluded.last_seen,
              last_price = excluded.last_price, last_was = excluded.last_was, visits = visits + 1`,
          [key, key, new URL(key).host, entry.title || null, entry.imageUrl || null, entry.currency || null,
            now, now, price, was]);
        const last = lastPoint(database, key);
        const samePrice = last && last.price === price && last.was === was && now - last.at < SAME_PRICE_MS;
        if (!samePrice) {
          database.sql.run('INSERT INTO points (key, price, was, at, source) VALUES (?, ?, ?, ?, ?)',
            [key, price, was, now, entry.source || 'card']);
          trimPoints(database, key);
        }
        saved.push(key);
      }
      pruneProducts(database);
      return saved;
    });
    return keys;
  }

  // Remembers the server's product id and verdict for a key, so the history can also be asked from the server.
  async function link(url, info) {
    const key = keyOf(url);
    if (!key) {
      return;
    }
    const database = await db();
    transaction(database, () => {
      database.sql.run(`UPDATE products SET product_id = COALESCE(?, product_id), verdict = COALESCE(?, verdict)
          WHERE key = ?`, [info.productId || null, info.verdict || null, key]);
    });
  }

  // ---------- background tracking (tracker.js) ----------
  // checkedAt: when the price was last checked without the shopper. It never counts as a visit.

  // Products to read from their own page, longest-waiting first. Logged in: only those the server does not know.
  async function dueProducts(before, loggedIn) {
    const database = await db();
    return rows(database, `SELECT * FROM products
        WHERE MAX(COALESCE(checked_at, 0), last_seen) < ? AND (? = 0 OR product_id IS NULL)
        ORDER BY MAX(COALESCE(checked_at, 0), last_seen)`, [before, loggedIn ? 1 : 0]).map(productOf);
  }

  async function linkedProducts(limit) {
    const database = await db();
    return rows(database, `SELECT * FROM products WHERE product_id IS NOT NULL
        ORDER BY COALESCE(checked_at, 0) LIMIT ?`, [limit]).map(productOf);
  }

  async function markChecked(key) {
    const database = await db();
    transaction(database, () => {
      database.sql.run('UPDATE products SET checked_at = ? WHERE key = ?', [Date.now(), key]);
    });
  }

  // check: { price, was, at, source, verdict }. Saved as a point only when it is newer than the last one and either the
  // price changed or a day went by. Returns true when a point was added.
  async function addChecked(key, check) {
    const database = await db();
    return transaction(database, () => {
      if (!row(database, 'SELECT key FROM products WHERE key = ?', [key])) {
        return false;
      }
      database.sql.run('UPDATE products SET checked_at = ?, verdict = COALESCE(?, verdict) WHERE key = ?',
        [Date.now(), check.verdict || null, key]);
      const last = lastPoint(database, key);
      // a check without the browser can miss the crossed-out price: at the same price the sale is still on
      const was = check.was > check.price ? check.was : (last && last.price === check.price ? last.was : null);
      const newer = Number.isFinite(check.at) && check.price > 0 && (!last || check.at > last.at);
      if (newer && (!last || last.price !== check.price || last.was !== was || check.at - last.at >= SAME_CHECK_MS)) {
        database.sql.run('INSERT INTO points (key, price, was, at, source) VALUES (?, ?, ?, ?, ?)',
          [key, check.price, was, check.at, check.source]);
        database.sql.run('UPDATE products SET last_price = ?, last_was = ? WHERE key = ?', [check.price, was, key]);
        trimPoints(database, key);
        return true;
      }
      return false;
    });
  }

  function summarise(product, points) {
    if (!product) {
      return null;
    }
    const prices = points.map((p) => p.price);
    return {
      key: product.key, title: product.title, host: product.host, currency: product.currency,
      productId: product.productId || null, verdict: product.verdict || null,
      visits: product.visits || 0, firstSeen: product.firstSeen, lastSeen: product.lastSeen,
      lastPrice: product.lastPrice, lastWas: product.lastWas,
      count: points.length,
      lowest: prices.length ? Math.min(...prices) : null,
      highest: prices.length ? Math.max(...prices) : null
    };
  }

  function historyIn(database, key) {
    const product = productOf(row(database, 'SELECT * FROM products WHERE key = ?', [key]));
    if (!product) {
      return null;
    }
    const points = rows(database, 'SELECT * FROM points WHERE key = ? ORDER BY at, id', [key]).map(pointOf);
    return { summary: summarise(product, points), points: points };
  }

  // { summary, points (oldest first) } of one product, or null when it was never seen in this browser.
  async function history(url) {
    const key = keyOf(url);
    if (!key) {
      return null;
    }
    return historyIn(await db(), key);
  }

  async function summaries(urls) {
    const database = await db();
    const result = {};
    for (const url of urls) {
      const key = keyOf(url);
      const found = key ? historyIn(database, key) : null;
      if (found) {
        result[url] = found.summary;
      }
    }
    return result;
  }

  async function stats() {
    const database = await db();
    const count = (table) => row(database, 'SELECT COUNT(*) AS n FROM ' + table).n;
    return {
      engine: 'SQLite ' + row(database, 'SELECT sqlite_version() AS v').v,
      products: count('products'), points: count('points'), watchItems: count('watch_items')
    };
  }

  // Above MAX_PRODUCTS, the products seen longest ago are removed with their points (inside the caller's transaction).
  function pruneProducts(database) {
    const extra = row(database, 'SELECT COUNT(*) AS n FROM products').n - MAX_PRODUCTS;
    if (extra <= 0) {
      return;
    }
    const old = 'SELECT key FROM products ORDER BY last_seen LIMIT ?';
    database.sql.run('DELETE FROM points WHERE key IN (' + old + ')', [extra]);
    database.sql.run('DELETE FROM products WHERE key IN (' + old + ')', [extra]);
  }

  // ---------- watched items (copy of the server's watchlist for this account) ----------

  function saveItem(database, item, now) {
    database.sql.run(`INSERT OR REPLACE INTO watch_items (item_id, product_id, target_price, data, saved_at)
        VALUES (?, ?, ?, ?, ?)`, [item.id, item.productId || null, num(item.targetPrice), JSON.stringify(item), now]);
  }

  // The server's whole list replaces the copy.
  async function saveWatchlist(items) {
    const database = await db();
    const now = Date.now();
    transaction(database, () => {
      database.sql.run('DELETE FROM watch_items');
      for (const item of items || []) {
        if (item && item.id !== undefined && item.id !== null) {
          saveItem(database, item, now);
        }
      }
    });
  }

  async function saveWatchItem(item) {
    if (!item || item.id === undefined || item.id === null) {
      return;
    }
    const database = await db();
    transaction(database, () => saveItem(database, item, Date.now()));
  }

  async function removeWatchItem(itemId) {
    const database = await db();
    transaction(database, () => database.sql.run('DELETE FROM watch_items WHERE item_id = ?', [Number(itemId)]));
  }

  // { items, savedAt } of the last copy, newest item first.
  async function watchlist() {
    const database = await db();
    const found = rows(database, 'SELECT data, saved_at FROM watch_items ORDER BY item_id DESC');
    return {
      items: found.map((r) => JSON.parse(r.data)),
      savedAt: found.length ? Math.max(...found.map((r) => r.saved_at)) : null
    };
  }

  // ---------- preferences of this account in this browser ----------

  async function getPreference(name, fallback) {
    const database = await db();
    const found = row(database, 'SELECT value FROM preferences WHERE name = ?', [name]);
    return found ? JSON.parse(found.value) : (fallback === undefined ? null : fallback);
  }

  async function setPreference(name, value) {
    const database = await db();
    transaction(database, () => {
      database.sql.run('INSERT OR REPLACE INTO preferences (name, value, updated_at) VALUES (?, ?, ?)',
        [name, JSON.stringify(value), Date.now()]);
    });
  }

  async function removePreference(name) {
    const database = await db();
    transaction(database, () => database.sql.run('DELETE FROM preferences WHERE name = ?', [name]));
  }

  return {
    dueProducts: dueProducts, linkedProducts: linkedProducts, markChecked: markChecked, addChecked: addChecked,
    keyOf: keyOf, record: record, link: link, history: history, summaries: summaries, stats: stats,
    saveWatchlist: saveWatchlist, saveWatchItem: saveWatchItem, removeWatchItem: removeWatchItem, watchlist: watchlist,
    getPreference: getPreference, setPreference: setPreference, removePreference: removePreference,
    flush: flush, databaseName: databaseName };
})();
