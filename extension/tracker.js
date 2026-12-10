// Price Pulse background tracking: keeps this browser's price history growing while the shopper does nothing.
//
// A Chrome alarm starts a short run every 3 hours while Chrome is open (a missed one runs after the next start):
//  1. Logged in: the server re-reads every product the shopper scrolled past by itself, so the newest prices and
//     verdicts are only copied from it ("sync").
//  2. Products the server does not know (seen while logged out): the extension reads the public page itself, about
//     once a day, a few pages per run, only on shops it has permission for, and without the shopper's cookies.
//     These prices stay in this browser.
//
// Loaded by background.js with importScripts(); uses PPLocal, apiRequest, readSession and readDisabledSites.

const PPTracker = (() => {
  'use strict';

  const ALARM = 'price-pulse-track';
  const EVERY_MINUTES = 180;
  const DUE_MS = 20 * 3600 * 1000;   // a page is read about once a day
  const MAX_PAGES = 15;              // pages read per run
  const PAUSE_MS = 1500;
  const PAGE_TIMEOUT_MS = 8000;
  const MAX_PAGE_CHARS = 3000000;
  const SYNC_SIZE = 100;             // the server answers for at most 100 products at once
  const MAX_SYNC_REQUESTS = 5;
  const MAX_CHANGE = 0.6;            // a jump of more than 60% is probably another variant or a reading mistake (FR-13)

  let running = false;

  async function ensureAlarm() {
    if (!(await chrome.alarms.get(ALARM))) { // creating it again would restart the 3 hours at every wake-up
      await chrome.alarms.create(ALARM, { delayInMinutes: 2, periodInMinutes: EVERY_MINUTES });
    }
  }

  // ---------- reading a page without a document (a service worker has no DOM) ----------

  function amount(value) {
    const number = Number(String(value === null || value === undefined ? '' : value).replace(/,/g, '').trim());
    return Number.isFinite(number) && number > 0 ? number : null;
  }

  function findProduct(node) {
    if (Array.isArray(node)) {
      for (const item of node) {
        const found = findProduct(item);
        if (found) {
          return found;
        }
      }
      return null;
    }
    if (!node || typeof node !== 'object') {
      return null;
    }
    if (node['@graph']) {
      return findProduct(node['@graph']);
    }
    return [].concat(node['@type'] || []).some((type) => /(^|\/)Product$/i.test(String(type))) ? node : null;
  }

  function metaContent(html, name) {
    for (const tag of html.match(/<meta\b[^>]*>/gi) || []) {
      if (new RegExp('(?:property|name)\\s*=\\s*["\']' + name + '["\']', 'i').test(tag)) {
        const content = tag.match(/content\s*=\s*["']([^"']*)["']/i);
        return content ? content[1] : null;
      }
    }
    return null;
  }

  // { price, currency } from the page's product data (schema.org ld+json, else the price meta tags), or null.
  function readPrice(html) {
    for (const match of html.matchAll(/<script\b[^>]*application\/ld\+json[^>]*>([\s\S]*?)<\/script>/gi)) {
      let product = null;
      try {
        product = findProduct(JSON.parse(match[1]));
      } catch (notJson) {
        continue;
      }
      const offer = product && [].concat(product.offers || [])[0];
      const price = offer ? amount(offer.price !== undefined ? offer.price : offer.lowPrice) : null;
      if (price) {
        return { price: price, currency: offer.priceCurrency || null };
      }
    }
    const price = amount(metaContent(html, 'product:price:amount') || metaContent(html, 'og:price:amount'));
    return price ? { price: price,
      currency: metaContent(html, 'product:price:currency') || metaContent(html, 'og:price:currency') } : null;
  }

  async function fetchPage(url) {
    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), PAGE_TIMEOUT_MS);
    try {
      const response = await fetch(url, { credentials: 'omit', signal: controller.signal });
      if (!response.ok) {
        return { status: response.status, html: null };
      }
      return { status: response.status, html: (await response.text()).slice(0, MAX_PAGE_CHARS) };
    } catch (unreachable) {
      return { status: 0, html: null };
    } finally {
      clearTimeout(timer);
    }
  }

  async function readPages(loggedIn) {
    const due = await PPLocal.dueProducts(Date.now() - DUE_MS, loggedIn);
    const turnedOff = new Set(await readDisabledSites()); // the shopper turned these sites off in the popup
    const busyShops = new Set();
    let read = 0;
    let saved = 0;
    for (const product of due) {
      if (read >= MAX_PAGES) {
        break;
      }
      const page = new URL(product.url);
      if (busyShops.has(page.host) || turnedOff.has(page.hostname.toLowerCase())) {
        continue;
      }
      if (read > 0) {
        await new Promise((resolve) => setTimeout(resolve, PAUSE_MS));
      }
      read++;
      const answer = await fetchPage(product.url);
      if (answer.status === 429 || answer.status === 503) {
        busyShops.add(page.host); // the shop asks for less: stop for this run
      }
      const found = answer.html ? readPrice(answer.html) : null;
      const sameCurrency = found && (!found.currency || !product.currency || found.currency === product.currency);
      const believable = found && Math.abs(found.price - product.lastPrice) <= product.lastPrice * MAX_CHANGE;
      if (sameCurrency && believable) {
        await PPLocal.addChecked(product.key, { price: found.price, was: null, at: Date.now(), source: 'background' });
        saved++;
      } else {
        await PPLocal.markChecked(product.key); // not readable: try again tomorrow
      }
    }
    return { read: read, saved: saved };
  }

  // ---------- copying what the server tracked ----------

  async function sync() {
    const linked = await PPLocal.linkedProducts(SYNC_SIZE * MAX_SYNC_REQUESTS);
    let saved = 0;
    for (let start = 0; start < linked.length; start += SYNC_SIZE) {
      const part = linked.slice(start, start + SYNC_SIZE);
      const reply = await apiRequest('/products/latest?ids=' + [...new Set(part.map((p) => p.productId))].join(','), { auth: true });
      if (!reply.ok || !Array.isArray(reply.data)) {
        break; // offline or logged out: the next run tries again
      }
      const byId = new Map(reply.data.map((latest) => [latest.productId, latest]));
      for (const product of part) {
        const latest = byId.get(product.productId);
        if (!latest) {
          await PPLocal.markChecked(product.key);
          continue;
        }
        if (await PPLocal.addChecked(product.key, { price: Number(latest.price), at: new Date(latest.observedAt).getTime(),
          was: latest.claimedOriginalPrice ? Number(latest.claimedOriginalPrice) : null, source: 'server',
          verdict: latest.verdict })) {
          saved++;
        }
      }
    }
    return { products: linked.length, saved: saved };
  }

  async function run() {
    if (running) {
      return null;
    }
    running = true;
    try {
      const session = await readSession();
      const loggedIn = !!(session && session.token);
      return { synced: loggedIn ? await sync() : null, pages: await readPages(loggedIn) };
    } catch (failed) {
      console.warn('Price Pulse background tracking', failed);
      return null;
    } finally {
      running = false;
    }
  }

  return { ALARM: ALARM, ensureAlarm: ensureAlarm, run: run, readPrice: readPrice };
})();
