// Price Pulse background service worker (SDS 3.4).
// This is the ONLY part of the extension that talks to the server and holds the login token.
// popup.js and content.js send it messages; every reply has one of two shapes:
//   { ok: true,  data: ... }
//   { ok: false, error: 'offline' | 'auth' | 'invalid', message: 'text for the user' }

importScripts('config.js', 'localStore.js', 'tracker.js'); // API_ORIGIN; PPLocal (this browser's history); PPTracker
const API_BASE = API_ORIGIN + '/api';
const REQUEST_TIMEOUT_MS = 5000;
const SESSION_KEY = 'session';
const OFFLINE_MESSAGE = 'Price Pulse is offline'; // FR-42

// ---------- reply helpers ----------

function success(data) {
  return { ok: true, data: data === undefined ? null : data };
}

function failure(error, message) {
  return { ok: false, error: error, message: message };
}

// ---------- session (token) storage ----------

async function readSession() {
  const stored = await chrome.storage.local.get(SESSION_KEY);
  return stored[SESSION_KEY] || null;
}

async function saveSession(session) {
  await chrome.storage.local.set({ [SESSION_KEY]: session });
}

async function clearSession() {
  await chrome.storage.local.remove(SESSION_KEY);
}

// ---------- network ----------

// Calls the REST API and turns every outcome into a reply object.
// A network failure or timeout means the server cannot be reached -> 'offline'.
async function apiRequest(path, options) {
  const settings = options || {};
  const headers = { 'Accept': 'application/json' };
  if (settings.body !== undefined) {
    headers['Content-Type'] = 'application/json';
  }
  if (settings.auth) {
    const session = await readSession();
    if (!session || !session.token) {
      return failure('auth', 'Please log in to Price Pulse.');
    }
    headers['Authorization'] = 'Bearer ' + session.token;
  }

  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), REQUEST_TIMEOUT_MS);
  let response;
  try {
    response = await fetch(API_BASE + path, {
      method: settings.method || 'GET',
      headers: headers,
      body: settings.body === undefined ? undefined : JSON.stringify(settings.body),
      signal: controller.signal
    });
  } catch (networkError) {
    return failure('offline', OFFLINE_MESSAGE);
  } finally {
    clearTimeout(timer);
  }

  const body = await readJson(response);
  if (response.ok) {
    return success(body);
  }
  const message = body && body.message ? body.message : 'Request failed (' + response.status + ')';
  if (response.status === 401 && settings.auth) {
    await clearSession(); // token expired or invalid: the user must log in again
    return failure('auth', 'Your session has ended. Please log in again.');
  }
  if (response.status === 401) {
    return failure('auth', message);
  }
  if (response.status >= 500) {
    return failure('offline', message);
  }
  return failure('invalid', message);
}

async function readJson(response) {
  try {
    const text = await response.text();
    return text ? JSON.parse(text) : null;
  } catch (parseError) {
    return null;
  }
}

// ---------- message handlers ----------

// Is the server reachable? Any HTTP answer counts as "online".
async function handlePing() {
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), REQUEST_TIMEOUT_MS);
  try {
    await fetch(API_ORIGIN + '/', { method: 'GET', signal: controller.signal });
    return success({ online: true });
  } catch (networkError) {
    return failure('offline', OFFLINE_MESSAGE);
  } finally {
    clearTimeout(timer);
  }
}

async function handleGetSession() {
  const session = await readSession();
  if (!session) {
    return success({ loggedIn: false });
  }
  return success({ loggedIn: true, email: session.email, name: session.name, role: session.role });
}

async function handleLogout() {
  await clearSession();
  await chrome.storage.local.remove(NOTIFY_KEY);
  await chrome.action.setBadgeText({ text: '' });
  return success({ loggedIn: false });
}

// FR-04, FR-05: log in with email and password; the server answers with a token.
async function handleLogin(message) {
  const email = String(message.email || '').trim();
  const password = String(message.password || '');
  if (!email || !password) {
    return failure('invalid', 'Enter your email and password.');
  }
  const reply = await apiRequest('/auth/login', { method: 'POST', body: { email: email, password: password } });
  return finishLogin(reply);
}

// FR-01 to FR-03: create a shopper account; the server logs the new user in straight away.
async function handleSignup(message) {
  const name = String(message.name || '').trim();
  const email = String(message.email || '').trim();
  const password = String(message.password || '');
  if (!name || !email || !password) {
    return failure('invalid', 'Enter your name, email and password.');
  }
  const reply = await apiRequest('/auth/signup', {
    method: 'POST',
    body: { name: name, email: email, password: password }
  });
  return finishLogin(reply);
}

// Keeps the token only for shoppers: the extension is a shopper tool (SDS 6 roles).
async function finishLogin(reply) {
  if (!reply.ok) {
    return reply;
  }
  const data = reply.data;
  if (!data || !data.token) {
    return failure('invalid', 'Unexpected answer from the Price Pulse server.');
  }
  if (data.role !== 'SHOPPER') {
    return failure('invalid', 'Admin accounts use the web dashboard, not the extension.');
  }
  await saveSession({ token: data.token, email: data.email, name: data.name, role: data.role });
  await startDesktopNotifications();
  ensureUnreadAlarm();
  await refreshUnreadBadge();
  return success({ loggedIn: true, email: data.email, name: data.name, role: data.role });
}

// FR-07, FR-09, FR-22: content.js read a product page; send it to the server and return the verdict.
// The price is always saved in this browser; nothing is sent while the shopper is logged out.
async function handleObserve(message, sender) {
  const observation = message.observation;
  if (!observation || !observation.url || !observation.sku || !observation.price) {
    return failure('invalid', 'Could not read this page.');
  }
  await saveLocally([{ url: observation.url, title: observation.title, imageUrl: observation.imageUrl,
    currency: observation.currency, price: observation.price, was: observation.claimedOriginalPrice, source: 'page' }]);
  const session = await readSession();
  if (!session || !session.token) {
    return failure('auth', 'Please log in to Price Pulse.');
  }
  const reply = await apiRequest('/observations', {
    method: 'POST',
    auth: true,
    body: {
      url: observation.url,
      sku: observation.sku,
      title: observation.title,
      imageUrl: observation.imageUrl,
      price: observation.price,
      claimedOriginalPrice: observation.claimedOriginalPrice,
      discountBadgeShown: observation.discountBadgeShown === true,
      currency: typeof observation.currency === 'string' ? observation.currency : null
    }
  });
  if (reply.ok && sender && sender.tab && sender.tab.id !== undefined) {
    // Remembered per tab (until the browser closes) so the popup can show the same verdict (M5).
    await chrome.storage.session.set({ ['tab-' + sender.tab.id]: reply.data });
    refreshUnreadBadge(); // this price may have reached someone's target: check for new alerts now
  }
  if (reply.ok && reply.data) {
    await linkLocally(observation.url, reply.data.productId, reply.data.verdict && reply.data.verdict.verdict);
  }
  return reply;
}

// ---------- passive tracking: this browser's history and the product cards of shop pages ----------

// A failure of the local store must never stop the server request or the badge.
async function saveLocally(entries) {
  try {
    return await PPLocal.record(entries);
  } catch (localStoreFailed) {
    console.warn('Price Pulse local store', localStoreFailed);
    return [];
  }
}

async function linkLocally(url, productId, verdict) {
  try {
    await PPLocal.link(url, { productId: productId, verdict: verdict });
  } catch (localStoreFailed) {
    // the history is still on the server
  }
}

// content.js found product cards (a collection grid, search results, "you may also like") on a turned-on shop.
// Every card is saved in this browser at once; when the shopper is logged in it is also sent to the server, so the
// product gets a shared price history without anyone pressing Watch, on sale or not.
const MAX_CARDS_PER_REQUEST = 40;

async function handleRecordCards(message) {
  const cards = Array.isArray(message.cards) ? message.cards.slice(0, MAX_CARDS_PER_REQUEST) : [];
  if (!message.pageUrl || cards.length === 0) {
    return failure('invalid', 'No product cards.');
  }
  await saveLocally(cards.map((card) => ({ url: card.url, title: card.title, imageUrl: card.imageUrl,
    currency: card.currency, price: card.price, was: card.was, source: 'card' })));

  const results = {};
  const session = await readSession();
  let sent = false;
  if (session && session.token) {
    const reply = await apiRequest('/observations/cards', {
      method: 'POST', auth: true,
      body: { pageUrl: message.pageUrl, cards: cards.map((card) => ({
        url: card.url, sku: card.sku || null, title: card.title, imageUrl: card.imageUrl || null,
        price: card.price, claimedOriginalPrice: card.was || null, currency: card.currency || null })) }
    });
    if (reply.ok && reply.data && Array.isArray(reply.data.results)) {
      sent = true;
      for (const result of reply.data.results) {
        if (result.url && result.productId) {
          await linkLocally(result.url, result.productId, result.verdict);
        }
      }
    }
  }
  let local = {};
  try {
    local = await PPLocal.summaries(cards.map((card) => card.url));
  } catch (localStoreFailed) {
    local = {};
  }
  for (const card of cards) {
    const summary = local[card.url];
    results[card.url] = summary ? { productId: summary.productId, verdict: summary.verdict, count: summary.count,
      lowest: summary.lowest, highest: summary.highest } : null;
  }
  return success({ sent: sent, loggedIn: !!(session && session.token), results: results });
}

// What this browser already knows about a product page, shown at once while the server is asked.
async function handleLocalSummary(message) {
  try {
    const found = await PPLocal.history(message.url);
    return success(found ? found.summary : null);
  } catch (localStoreFailed) {
    return success(null);
  }
}

// The price history popover: this browser's own points, plus the shared history and verdict from the server.
async function handleGetHistory(message) {
  let local = null;
  try {
    local = await PPLocal.history(message.url);
  } catch (localStoreFailed) {
    local = null;
  }
  const productId = message.productId || (local && local.summary.productId);
  let server = null;
  if (productId) {
    const id = encodeURIComponent(productId);
    const [history, verdict] = await Promise.all([
      apiRequest('/products/' + id + '/history?days=90', { auth: true }),
      apiRequest('/products/' + id + '/verdict', { auth: true })
    ]);
    if (history.ok) {
      server = { history: history.data, verdict: verdict.ok ? verdict.data : null };
    }
  }
  return success({ local: local, productId: productId || null, server: server });
}

async function handleOpenProductHistory(message) {
  const id = Number(message.productId);
  if (!Number.isInteger(id) || id <= 0) {
    return failure('invalid', 'This product has no shared history yet.');
  }
  return openDashboardPage('product.html?id=' + id);
}

async function handleLocalStats() {
  try {
    return success(await PPLocal.stats());
  } catch (localStoreFailed) {
    return success({ products: 0, points: 0 });
  }
}

// ---------- popup data (M5) ----------

function tabKey(tabId) {
  return 'tab-' + tabId;
}

// The verdict content.js received for this tab, so the popup can show the same thing (FR-22).
async function handleGetPageVerdict(message) {
  if (message.tabId === undefined || message.tabId === null) {
    return success(null);
  }
  const stored = await chrome.storage.session.get(tabKey(message.tabId));
  return success(stored[tabKey(message.tabId)] || null);
}

// FR-24: watch the product of the current page with a target price.
async function handleWatch(message) {
  const target = Number(message.targetPrice);
  if (!message.productId) {
    return failure('invalid', 'Open a product page first.');
  }
  if (!Number.isFinite(target) || target <= 0) {
    return failure('invalid', 'Target price must be greater than zero');
  }
  return apiRequest('/watchlist', {
    method: 'POST', auth: true, body: { productId: message.productId, targetPrice: target }
  });
}

// "Set price alert": one click from the badge or the popup, only for an alert at a target 5% below the current price (or
// a drop of 20% at once). Tracking never needs it: every product the shopper sees is tracked.
const WATCH_TRACK_BELOW_PERCENT = 5;

async function handleWatchTrack(message) {
  if (!message.productId) {
    return failure('invalid', 'Open a product page first.');
  }
  let price = Number(message.price);
  if (!Number.isFinite(price) || price <= 0) {
    // The popup may not know the price: use the latest accepted price of the product.
    const history = await apiRequest('/products/' + encodeURIComponent(message.productId) + '/history?days=30', { auth: true });
    if (!history.ok) {
      return history;
    }
    const points = (history.data && history.data.points) || [];
    price = points.length > 0 ? Number(points[points.length - 1].price) : NaN;
  }
  if (!Number.isFinite(price) || price <= 0) {
    return failure('invalid', 'No price has been recorded for this product yet.');
  }
  const target = Math.max(1, Math.floor(price * (100 - WATCH_TRACK_BELOW_PERCENT) / 100));
  const reply = await apiRequest('/watchlist', {
    method: 'POST', auth: true, body: { productId: message.productId, targetPrice: target }
  });
  if (reply.ok) {
    return success({ item: reply.data, targetPrice: target });
  }
  return reply;
}

// Popup "This page": last 30 days of accepted prices and the same product at other stores.
async function handleGetProductInsights(message) {
  if (!message.productId) {
    return failure('invalid', 'No product.');
  }
  const id = encodeURIComponent(message.productId);
  const [history, compare] = await Promise.all([
    apiRequest('/products/' + id + '/history?days=30', { auth: true }),
    apiRequest('/products/' + id + '/compare', { auth: true })
  ]);
  if (!history.ok) {
    return history;
  }
  return success({ history: history.data, compare: compare.ok ? compare.data : [] });
}

async function handleGetWatchlist() {
  return apiRequest('/watchlist', { auth: true });
}

async function handleRemoveWatch(message) {
  return apiRequest('/watchlist/' + encodeURIComponent(message.itemId), { method: 'DELETE', auth: true });
}

async function handleGetNotifications() {
  return apiRequest('/notifications', { auth: true });
}

async function handleMarkRead(message) {
  const reply = await apiRequest('/notifications/' + encodeURIComponent(message.notificationId) + '/read',
    { method: 'PUT', auth: true });
  await refreshUnreadBadge();
  return reply;
}

// ---------- unread count on the toolbar icon (FR-31) ----------

const UNREAD_ALARM = 'price-pulse-unread';

async function refreshUnreadBadge() {
  const session = await readSession();
  if (!session) {
    await chrome.action.setBadgeText({ text: '' });
    return success({ count: 0 });
  }
  const reply = await apiRequest('/notifications/unread-count', { auth: true });
  if (reply.ok) {
    const count = Number(reply.data && reply.data.count) || 0;
    await chrome.action.setBadgeBackgroundColor({ color: '#F59E0B' });
    await chrome.action.setBadgeText({ text: count > 0 ? (count > 99 ? '99+' : String(count)) : '' });
    if (count > 0) {
      await showNewAlerts();
    }
    return success({ count: count });
  }
  if (reply.error === 'auth') {
    await chrome.action.setBadgeText({ text: '' });
  }
  return reply; // offline: keep the last number
}

// The service worker is stopped when idle, so a live stream cannot stay open here (SDS 7).
// Instead an alarm wakes it every 30 seconds to ask for the unread count (and to show new alerts).
function ensureUnreadAlarm() {
  chrome.alarms.create(UNREAD_ALARM, { periodInMinutes: 0.5 }); // 30 s, the shortest Chrome allows
}

chrome.runtime.onInstalled.addListener(() => {
  PPTracker.ensureAlarm();
  ensureUnreadAlarm();
  refreshUnreadBadge();
});
chrome.runtime.onStartup.addListener(() => {
  PPTracker.ensureAlarm();
  ensureUnreadAlarm();
  refreshUnreadBadge();
});
chrome.alarms.onAlarm.addListener((alarm) => {
  if (alarm.name === UNREAD_ALARM) {
    refreshUnreadBadge();
  } else if (alarm.name === PPTracker.ALARM) {
    PPTracker.run();
  }
});

// Forget a tab's verdict when it loads another page or closes, so the popup never shows an old verdict.
chrome.tabs.onUpdated.addListener((tabId, changeInfo) => {
  if (changeInfo.status === 'loading') {
    chrome.storage.session.remove(tabKey(tabId));
  }
});
chrome.tabs.onRemoved.addListener((tabId) => {
  chrome.storage.session.remove(tabKey(tabId));
});

async function handleRefreshBadge() {
  return refreshUnreadBadge();
}

// ---------- desktop notifications for new alerts (FR-30) ----------
// When the unread count is checked (every 30 s, and after each price the shopper sends), new unread alerts are
// also shown as a Chrome notification, so the shopper sees them with the popup closed. Each alert is shown once;
// alerts from before this login are not shown again (they are in the Alerts tab).

const NOTIFY_KEY = 'desktopNotifications'; // { since: login time in ms, shown: [notification ids] }
const MAX_SHOWN_IDS = 200;
const MAX_POPUPS_AT_ONCE = 3;

async function startDesktopNotifications() {
  await chrome.storage.local.set({ [NOTIFY_KEY]: { since: Date.now(), shown: [] } });
}

async function showNewAlerts() {
  const stored = (await chrome.storage.local.get(NOTIFY_KEY))[NOTIFY_KEY];
  if (!stored) {
    await startDesktopNotifications(); // logged in before this version: show alerts from now on
    return;
  }
  const reply = await apiRequest('/notifications', { auth: true });
  if (!reply.ok || !Array.isArray(reply.data)) {
    return;
  }
  const fresh = reply.data.filter((alert) => !alert.read && !stored.shown.includes(alert.id)
    && new Date(alert.createdAt).getTime() >= stored.since - 60000);
  if (fresh.length === 0) {
    return;
  }
  const shown = stored.shown.concat(fresh.map((alert) => alert.id)).slice(-MAX_SHOWN_IDS);
  await chrome.storage.local.set({ [NOTIFY_KEY]: { since: stored.since, shown: shown } });
  if (fresh.length > MAX_POPUPS_AT_ONCE) {
    chrome.notifications.create('pp-alerts-' + Date.now(), {
      type: 'basic', iconUrl: 'icons/icon128.png', title: 'Price Pulse: ' + fresh.length + ' new alerts',
      message: 'Several products changed. Click to see them.', priority: 2
    });
    return;
  }
  for (const alert of fresh) {
    chrome.notifications.create('pp-alert-' + alert.id, {
      type: 'basic', iconUrl: 'icons/icon128.png', title: 'Price Pulse alert',
      message: String(alert.message || '').slice(0, 250),
      contextMessage: String(alert.productTitle || '').slice(0, 80), priority: 2
    });
  }
}

chrome.notifications.onClicked.addListener((notificationId) => {
  chrome.notifications.clear(notificationId);
  if (notificationId.startsWith('pp-alert')) {
    openDashboard('alerts');
  }
});

// ---------- open the web dashboard (popup buttons, notification click) ----------
// The dashboard keeps its own login in the page's storage. So that the shopper is not asked for the password
// again, the extension opens the login page with ?from=extension and writes its session into that page
// (only into a page of the Price Pulse server, API_ORIGIN); login.js then goes on to the wanted section.

const DASHBOARD_SECTIONS = ['watchlist', 'alerts'];

function waitForTabLoaded(tabId) {
  return new Promise((resolve) => {
    const timer = setTimeout(done, 10000);
    function done() {
      clearTimeout(timer);
      chrome.tabs.onUpdated.removeListener(listener);
      resolve();
    }
    function listener(updatedId, changeInfo) {
      if (updatedId === tabId && changeInfo.status === 'complete') {
        done();
      }
    }
    chrome.tabs.onUpdated.addListener(listener);
  });
}

async function openDashboard(section) {
  return openDashboardPage('dashboard.html#' + (DASHBOARD_SECTIONS.includes(section) ? section : 'watchlist'));
}

// page: 'dashboard.html#...' or 'product.html?id=N' (the pages login.html accepts as "next")
async function openDashboardPage(page) {
  const session = await readSession();
  if (!session || !session.token) {
    await chrome.tabs.create({ url: API_ORIGIN + '/login.html?next=' + encodeURIComponent(page) });
    return success({ opened: true, loggedIn: false });
  }
  const tab = await chrome.tabs.create({
    url: API_ORIGIN + '/login.html?from=extension&next=' + encodeURIComponent(page)
  });
  await waitForTabLoaded(tab.id);
  const loaded = await chrome.tabs.get(tab.id).catch(() => null);
  if (!loaded || !loaded.url || !loaded.url.startsWith(API_ORIGIN + '/')) {
    return success({ opened: true, loggedIn: false }); // not our page (any more): hand nothing over
  }
  const user = { name: session.name, email: session.email, role: session.role, dashboardPath: 'dashboard.html' };
  try {
    await chrome.scripting.executeScript({
      target: { tabId: tab.id },
      func: (token, userJson) => {
        localStorage.setItem('pricepulse.token', token);
        localStorage.setItem('pricepulse.user', userJson);
        localStorage.setItem('pricepulse.handover', String(Date.now()));
      },
      args: [session.token, JSON.stringify(user)]
    });
  } catch (notAllowed) {
    // the page shows its normal login form after a few seconds
  }
  return success({ opened: true, loggedIn: true });
}

async function handleOpenDashboard(message) {
  return openDashboard(message && message.section);
}

// ---------- any shop: sites the shopper turned on ----------
// Daraz and the Sample Store are built in (manifest.json). For any other shop the shopper presses
// "Turn on for this site" in the popup; Chrome asks permission for THAT site only, and the reading
// scripts are then added to it. Nothing runs on sites the shopper did not turn on (FR-08, NFR-03).

const SITES_KEY = 'enabledSites';
const SITE_SCRIPT_ID = 'price-pulse-sites';
const ALL_SHOPS = 'https://*/*';      // "Turn on for all shops": every web page; only product pages are ever sent
const ALL_SHOPS_HTTP = 'http://*/*';  // the few shops without https
const CONTENT_FILES = ['adapters/BaseAdapter.js', 'adapters/DarazAdapter.js', 'adapters/SampleStoreAdapter.js',
  'adapters/GenericAdapter.js', 'cards.js', 'content.js'];

// "https://www.outfitters.com.pk/products/x" -> "https://www.outfitters.com.pk/*"
function sitePattern(pageUrl) {
  try {
    const url = new URL(pageUrl);
    if (url.protocol !== 'https:' && url.protocol !== 'http:') {
      return null;
    }
    return url.protocol + '//' + url.hostname + '/*';
  } catch (notAUrl) {
    return null;
  }
}

function isBuiltInSite(pageUrl) {
  try {
    const url = new URL(pageUrl);
    return url.hostname === 'www.daraz.pk' || url.hostname === 'daraz.pk' ||
      (url.hostname === 'localhost' && url.port === '8080');
  } catch (notAUrl) {
    return false;
  }
}

async function readEnabledSites() {
  const stored = await chrome.storage.local.get(SITES_KEY);
  return Array.isArray(stored[SITES_KEY]) ? stored[SITES_KEY] : [];
}

// Registers the reading scripts for every turned-on site that Chrome still has permission for.
async function registerSiteScripts() {
  const sites = await readEnabledSites();
  const allowed = [];
  for (const pattern of sites) {
    if (await chrome.permissions.contains({ origins: [pattern] })) {
      allowed.push(pattern);
    }
  }
  const existing = await chrome.scripting.getRegisteredContentScripts({ ids: [SITE_SCRIPT_ID] });
  if (existing.length > 0) {
    await chrome.scripting.unregisterContentScripts({ ids: [SITE_SCRIPT_ID] });
  }
  if (allowed.length > 0) {
    await chrome.scripting.registerContentScripts([{
      id: SITE_SCRIPT_ID,
      matches: allowed.includes(ALL_SHOPS) ? allowed.filter((p) => p === ALL_SHOPS || p === ALL_SHOPS_HTTP) : allowed,
      // Daraz and the Sample Store already have their built-in script (manifest.json)
      excludeMatches: ['https://www.daraz.pk/*', 'http://localhost/*'],
      js: CONTENT_FILES, runAt: 'document_idle', persistAcrossSessions: true
    }]);
  }
}

async function allShopsOn() {
  const sites = await readEnabledSites();
  return sites.includes(ALL_SHOPS) && await chrome.permissions.contains({ origins: [ALL_SHOPS] });
}

// Called by the popup after Chrome granted "all websites".
async function handleEnableAllShops(message) {
  if (!(await chrome.permissions.contains({ origins: [ALL_SHOPS] }))) {
    return failure('invalid', 'Permission for all shops was not given.');
  }
  const sites = await readEnabledSites();
  for (const pattern of [ALL_SHOPS, ALL_SHOPS_HTTP]) {
    if (!sites.includes(pattern) && await chrome.permissions.contains({ origins: [pattern] })) {
      sites.push(pattern);
    }
  }
  await chrome.storage.local.set({ [SITES_KEY]: sites });
  await registerSiteScripts();
  if (message.tabId !== undefined && message.tabId !== null && message.url && sitePattern(message.url) &&
      !isBuiltInSite(message.url)) {
    const [check] = await chrome.scripting.executeScript({ target: { tabId: message.tabId }, func: () => window.__pricePulseLoaded === true });
    if (!check || check.result !== true) {
      await chrome.scripting.executeScript({ target: { tabId: message.tabId }, files: CONTENT_FILES });
    }
  }
  return success({ allShops: true });
}

async function handleDisableAllShops() {
  const sites = (await readEnabledSites()).filter((site) => site !== ALL_SHOPS && site !== ALL_SHOPS_HTTP);
  await chrome.storage.local.set({ [SITES_KEY]: sites });
  await chrome.permissions.remove({ origins: [ALL_SHOPS, ALL_SHOPS_HTTP] });
  await registerSiteScripts();
  return success({ allShops: false });
}

async function handleGetSiteStatus(message) {
  if (isBuiltInSite(message.url)) {
    return success({ builtIn: true });
  }
  const pattern = sitePattern(message.url);
  if (!pattern) {
    return success({ supportedPage: false });
  }
  const sites = await readEnabledSites();
  const allShops = await allShopsOn();
  const siteOn = sites.includes(pattern) && await chrome.permissions.contains({ origins: [pattern] });
  const httpAllowed = message.url.startsWith('https://') ||
    (sites.includes(ALL_SHOPS_HTTP) && await chrome.permissions.contains({ origins: [ALL_SHOPS_HTTP] }));
  const enabled = siteOn || (allShops && httpAllowed);
  return success({ supportedPage: true, pattern: pattern, host: new URL(message.url).hostname,
    enabled: enabled, allShops: allShops });
}

// Called by the popup AFTER Chrome granted permission for the site (the popup asks, because only a click may ask).
async function handleEnableSite(message) {
  const pattern = sitePattern(message.url);
  if (!pattern || !(await chrome.permissions.contains({ origins: [pattern] }))) {
    return failure('invalid', 'Permission for this site was not given.');
  }
  const sites = await readEnabledSites();
  if (!sites.includes(pattern)) {
    sites.push(pattern);
    await chrome.storage.local.set({ [SITES_KEY]: sites });
  }
  await registerSiteScripts();
  // Read the page that is open right now, without a reload.
  if (message.tabId !== undefined && message.tabId !== null) {
    const [check] = await chrome.scripting.executeScript({
      target: { tabId: message.tabId }, func: () => window.__pricePulseLoaded === true
    });
    if (!check || check.result !== true) {
      await chrome.scripting.executeScript({ target: { tabId: message.tabId }, files: CONTENT_FILES });
    }
  }
  return success({ enabled: true });
}

async function handleDisableSite(message) {
  const pattern = sitePattern(message.url);
  if (!pattern) {
    return failure('invalid', 'This is not a web page.');
  }
  const sites = (await readEnabledSites()).filter((site) => site !== pattern);
  await chrome.storage.local.set({ [SITES_KEY]: sites });
  await chrome.permissions.remove({ origins: [pattern] });
  await registerSiteScripts();
  return success({ enabled: false });
}

chrome.runtime.onInstalled.addListener(() => { registerSiteScripts(); });
chrome.permissions.onRemoved.addListener(() => { registerSiteScripts(); });

// Chrome may close the popup while it shows the permission question, so the site is also
// turned on here, as soon as Chrome reports the new permission.
chrome.permissions.onAdded.addListener(async (added) => {
  const sites = await readEnabledSites();
  let changed = false;
  for (const origin of added.origins || []) {
    if (origin !== API_ORIGIN + '/*' && !sites.includes(origin)) {
      sites.push(origin);
      changed = true;
    }
  }
  if (changed) {
    await chrome.storage.local.set({ [SITES_KEY]: sites });
  }
  await registerSiteScripts();
});

// Usage time for the admin dashboard: a shop tab reports about once a minute while the shopper really uses it.
// Only for a logged-in shopper; nothing is kept when logged out or offline.
async function handleActiveTime(message) {
  const session = await readSession();
  if (!session || !session.token) {
    return success(null);
  }
  const seconds = Math.max(0, Math.min(120, Math.round(Number(message.seconds) || 0)));
  if (seconds === 0) {
    return success(null);
  }
  return apiRequest('/telemetry/heartbeat', { method: 'POST', auth: true, body: { activeSeconds: seconds } });
}

// ---------- the Price Pulse website (site-bridge.js) ----------

// Is the message from one of Price Pulse's own pages? Shops can never use these two requests.
function fromPricePulseSite(sender) {
  return !!(sender && sender.url && sender.url.startsWith(API_ORIGIN + '/'));
}

// The landing page and the dashboard ask: installed? logged in, and as whom? (no token is ever given to the page)
async function handleSiteStatus(message, sender) {
  if (!fromPricePulseSite(sender)) {
    return failure('invalid', 'Not allowed here.');
  }
  const session = await readSession();
  return success({ installed: true, version: chrome.runtime.getManifest().version,
    loggedIn: !!(session && session.token), email: session ? session.email : null });
}

// "Connect to my account" on the website: the page's shopper login becomes the extension's login.
// The token is first checked with the server, so a wrong or expired token is never kept.
async function handleSiteConnect(message, sender) {
  if (!fromPricePulseSite(sender)) {
    return failure('invalid', 'Not allowed here.');
  }
  const user = message.user || {};
  if (typeof message.token !== 'string' || !message.token || user.role !== 'SHOPPER') {
    return failure('invalid', 'Log in with a shopper account first.');
  }
  let response;
  try {
    response = await fetch(API_BASE + '/notifications/unread-count', { headers: { Authorization: 'Bearer ' + message.token } });
  } catch (offline) {
    return failure('offline', OFFLINE_MESSAGE);
  }
  if (!response.ok) {
    return failure('auth', 'Your login has ended. Please log in again.');
  }
  await saveSession({ token: message.token, email: String(user.email || ''), name: String(user.name || ''), role: 'SHOPPER' });
  await startDesktopNotifications();
  ensureUnreadAlarm();
  await refreshUnreadBadge();
  return success({ installed: true, loggedIn: true, email: String(user.email || '') });
}

const HANDLERS = {
  SITE_STATUS: handleSiteStatus,
  SITE_CONNECT: handleSiteConnect,
  ACTIVE_TIME: handleActiveTime,
  PING: handlePing,
  GET_SESSION: handleGetSession,
  LOGIN: handleLogin,
  SIGNUP: handleSignup,
  LOGOUT: handleLogout,
  OBSERVE: handleObserve,
  RECORD_CARDS: handleRecordCards,
  LOCAL_SUMMARY: handleLocalSummary,
  GET_HISTORY: handleGetHistory,
  OPEN_PRODUCT_HISTORY: handleOpenProductHistory,
  LOCAL_STATS: handleLocalStats,
  GET_PAGE_VERDICT: handleGetPageVerdict,
  GET_PRODUCT_INSIGHTS: handleGetProductInsights,
  WATCH: handleWatch,
  WATCH_TRACK: handleWatchTrack,
  GET_WATCHLIST: handleGetWatchlist,
  REMOVE_WATCH: handleRemoveWatch,
  GET_NOTIFICATIONS: handleGetNotifications,
  MARK_READ: handleMarkRead,
  REFRESH_BADGE: handleRefreshBadge,
  OPEN_DASHBOARD: handleOpenDashboard,
  GET_SITE_STATUS: handleGetSiteStatus,
  ENABLE_SITE: handleEnableSite,
  DISABLE_SITE: handleDisableSite,
  ENABLE_ALL_SHOPS: handleEnableAllShops,
  DISABLE_ALL_SHOPS: handleDisableAllShops
};

chrome.runtime.onMessage.addListener((message, sender, sendResponse) => {
  const handler = message && HANDLERS[message.type];
  if (!handler) {
    sendResponse(failure('invalid', 'Unknown request'));
    return false;
  }
  handler(message, sender)
    .then(sendResponse)
    .catch((unexpected) => {
      console.error('Price Pulse background error', unexpected);
      sendResponse(failure('invalid', 'Something went wrong in Price Pulse.'));
    });
  return true; // keep the reply channel open until the async handler finishes
});
