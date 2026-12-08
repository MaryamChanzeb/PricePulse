// Price Pulse local store: this browser's own price history, kept in IndexedDB inside the extension.
//
// Every product page and product card the extension reads on a turned-on shop is saved here first, whether or not
// the shopper is logged in, presses Watch, or the product is on sale. When the product is seen again, its history
// is shown at once from here, before the server answers. The shared history of all shoppers stays on the server
// (PostgreSQL on Supabase); nothing in this store is sent anywhere. tracker.js keeps it up to date in the background.
//
// Each account has its own database ("pricepulse-local-<hash of the e-mail>", or "pricepulse-local-guest" while
// logged out), so two people who use the same browser profile never see each other's history.
//
// Loaded by background.js with importScripts(); only the background worker opens the database.

const PPLocal = (() => {
  'use strict';

  const VERSION = 1;
  const MAX_PRODUCTS = 3000;              // oldest products (by last visit) are removed above this
  const MAX_POINTS_PER_PRODUCT = 120;
  const SAME_PRICE_MS = 6 * 3600 * 1000;  // the same price again within 6 hours is one visit, not a new point (as FR-12)

  const SAME_CHECK_MS = 20 * 3600 * 1000; // a background check with the same price: one point a day

  let open = { name: null, promise: null };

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

  function openDatabase(name) {
    return new Promise((resolve, reject) => {
      const request = indexedDB.open(name, VERSION);
      request.onupgradeneeded = () => {
        const db = request.result;
        const products = db.createObjectStore('products', { keyPath: 'key' });
        products.createIndex('lastSeen', 'lastSeen');
        const points = db.createObjectStore('points', { keyPath: 'id', autoIncrement: true });
        points.createIndex('byKey', ['key', 'at']);
      };
      request.onsuccess = () => resolve(request.result);
      request.onerror = () => reject(request.error);
    });
  }

  // The database of the account that is logged in now (opened once, reopened when the account changes).
  async function db() {
    const name = await databaseName();
    if (open.name !== name) {
      if (open.promise) {
        open.promise.then((old) => old.close()).catch(() => {});
      }
      open = { name: name, promise: openDatabase(name) };
    }
    return open.promise;
  }

  function done(request) {
    return new Promise((resolve, reject) => {
      request.onsuccess = () => resolve(request.result);
      request.onerror = () => reject(request.error);
    });
  }

  function finished(tx) {
    return new Promise((resolve, reject) => {
      tx.oncomplete = () => resolve();
      tx.onerror = () => reject(tx.error);
      tx.onabort = () => reject(tx.error);
    });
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

  function lastPoint(pointsStore, key) {
    const range = IDBKeyRange.bound([key, 0], [key, Number.MAX_SAFE_INTEGER]);
    return done(pointsStore.index('byKey').openCursor(range, 'prev')).then((cursor) => (cursor ? cursor.value : null));
  }

  async function trimPoints(pointsStore, key) {
    const range = IDBKeyRange.bound([key, 0], [key, Number.MAX_SAFE_INTEGER]);
    const count = await done(pointsStore.index('byKey').count(range));
    let extra = count - MAX_POINTS_PER_PRODUCT;
    if (extra <= 0) {
      return;
    }
    await new Promise((resolve) => {
      const request = pointsStore.index('byKey').openCursor(range);
      request.onsuccess = () => {
        const cursor = request.result;
        if (!cursor || extra <= 0) {
          resolve();
          return;
        }
        cursor.delete();
        extra--;
        cursor.continue();
      };
      request.onerror = () => resolve();
    });
  }

  // entries: [{ url, title, imageUrl, currency, price, was, source: 'page' | 'card' }]; at = now.
  // Returns the keys that were saved.
  async function record(entries) {
    const database = await db();
    const tx = database.transaction(['products', 'points'], 'readwrite');
    const products = tx.objectStore('products');
    const points = tx.objectStore('points');
    const now = Date.now();
    const keys = [];
    for (const entry of entries) {
      const key = keyOf(entry.url);
      const price = Number(entry.price);
      if (!key || !Number.isFinite(price) || price <= 0) {
        continue;
      }
      const was = Number(entry.was) > price ? Number(entry.was) : null;
      const product = (await done(products.get(key))) || { key: key, firstSeen: now, visits: 0 };
      product.url = key;
      product.host = new URL(key).host;
      product.title = entry.title || product.title || null;
      product.imageUrl = entry.imageUrl || product.imageUrl || null;
      product.currency = entry.currency || product.currency || null;
      product.lastSeen = now;
      product.lastPrice = price;
      product.lastWas = was;
      product.visits = (product.visits || 0) + 1;
      products.put(product);
      const last = await lastPoint(points, key);
      const samePrice = last && last.price === price && last.was === was && now - last.at < SAME_PRICE_MS;
      if (!samePrice) {
        points.add({ key: key, price: price, was: was, at: now, source: entry.source || 'card' });
        await trimPoints(points, key);
      }
      keys.push(key);
    }
    await finished(tx);
    pruneProducts().catch(() => {});
    return keys;
  }

  // Remembers the server's product id and verdict for a key, so the history can also be asked from the server.
  async function link(url, info) {
    const key = keyOf(url);
    if (!key) {
      return;
    }
    const database = await db();
    const tx = database.transaction('products', 'readwrite');
    const products = tx.objectStore('products');
    const product = await done(products.get(key));
    if (product) {
      if (info.productId) {
        product.productId = info.productId;
      }
      if (info.verdict) {
        product.verdict = info.verdict;
      }
      products.put(product);
    }
    await finished(tx);
  }

  // ---------- background tracking (tracker.js) ----------
  // checkedAt: when the price was last checked without the shopper. It never counts as a visit.

  async function allProducts() {
    const database = await db();
    return done(database.transaction('products', 'readonly').objectStore('products').getAll());
  }

  // Products to read from their own page, longest-waiting first. Logged in: only those the server does not know.
  async function dueProducts(before, loggedIn) {
    const waitingSince = (product) => Math.max(product.checkedAt || 0, product.lastSeen || 0);
    return (await allProducts())
      .filter((product) => waitingSince(product) < before && !(loggedIn && product.productId))
      .sort((a, b) => waitingSince(a) - waitingSince(b));
  }

  async function linkedProducts(limit) {
    return (await allProducts()).filter((product) => product.productId)
      .sort((a, b) => (a.checkedAt || 0) - (b.checkedAt || 0)).slice(0, limit);
  }

  async function markChecked(key) {
    const database = await db();
    const tx = database.transaction('products', 'readwrite');
    const product = await done(tx.objectStore('products').get(key));
    if (product) {
      product.checkedAt = Date.now();
      tx.objectStore('products').put(product);
    }
    await finished(tx);
  }

  // check: { price, was, at, source, verdict }. Saved as a point only when it is newer than the last one and either the
  // price changed or a day went by. Returns true when a point was added.
  async function addChecked(key, check) {
    const database = await db();
    const tx = database.transaction(['products', 'points'], 'readwrite');
    const products = tx.objectStore('products');
    const points = tx.objectStore('points');
    const product = await done(products.get(key));
    let added = false;
    if (product) {
      product.checkedAt = Date.now();
      if (check.verdict) {
        product.verdict = check.verdict;
      }
      const last = await lastPoint(points, key);
      // a check without the browser can miss the crossed-out price: at the same price the sale is still on
      const was = check.was > check.price ? check.was : (last && last.price === check.price ? last.was : null);
      const newer = Number.isFinite(check.at) && check.price > 0 && (!last || check.at > last.at);
      if (newer && (!last || last.price !== check.price || last.was !== was || check.at - last.at >= SAME_CHECK_MS)) {
        points.add({ key: key, price: check.price, was: was, at: check.at, source: check.source });
        product.lastPrice = check.price;
        product.lastWas = was;
        await trimPoints(points, key);
        added = true;
      }
      products.put(product);
    }
    await finished(tx);
    return added;
  }

  async function pointsOf(database, key) {
    const tx = database.transaction('points', 'readonly');
    const range = IDBKeyRange.bound([key, 0], [key, Number.MAX_SAFE_INTEGER]);
    return done(tx.objectStore('points').index('byKey').getAll(range));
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

  // { summary, points (oldest first) } of one product, or null when it was never seen in this browser.
  async function history(url) {
    const key = keyOf(url);
    if (!key) {
      return null;
    }
    const database = await db();
    const product = await done(database.transaction('products', 'readonly').objectStore('products').get(key));
    if (!product) {
      return null;
    }
    const points = await pointsOf(database, key);
    return { summary: summarise(product, points), points: points };
  }

  async function summaries(urls) {
    const result = {};
    for (const url of urls) {
      const found = await history(url);
      if (found) {
        result[url] = found.summary;
      }
    }
    return result;
  }

  async function stats() {
    const database = await db();
    const tx = database.transaction(['products', 'points'], 'readonly');
    return {
      products: await done(tx.objectStore('products').count()),
      points: await done(tx.objectStore('points').count())
    };
  }

  // Above MAX_PRODUCTS, the products seen longest ago are removed with their points.
  async function pruneProducts() {
    const database = await db();
    const count = await done(database.transaction('products', 'readonly').objectStore('products').count());
    let extra = count - MAX_PRODUCTS;
    if (extra <= 0) {
      return;
    }
    const tx = database.transaction(['products', 'points'], 'readwrite');
    const products = tx.objectStore('products');
    const points = tx.objectStore('points');
    await new Promise((resolve) => {
      const request = products.index('lastSeen').openCursor();
      request.onsuccess = () => {
        const cursor = request.result;
        if (!cursor || extra <= 0) {
          resolve();
          return;
        }
        const key = cursor.value.key;
        points.index('byKey').openKeyCursor(IDBKeyRange.bound([key, 0], [key, Number.MAX_SAFE_INTEGER])).onsuccess = (e) => {
          const c = e.target.result;
          if (c) {
            points.delete(c.primaryKey);
            c.continue();
          }
        };
        cursor.delete();
        extra--;
        cursor.continue();
      };
      request.onerror = () => resolve();
    });
    await finished(tx);
  }

  return {
    dueProducts: dueProducts, linkedProducts: linkedProducts, markChecked: markChecked, addChecked: addChecked,
    keyOf: keyOf, record: record, link: link, history: history, summaries: summaries, stats: stats };
})();
