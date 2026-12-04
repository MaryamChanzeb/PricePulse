// Price Pulse background service worker (SDS 3.4).
// This is the ONLY part of the extension that talks to the server and holds the login token.
// popup.js and content.js send it messages; every reply has one of two shapes:
//   { ok: true,  data: ... }
//   { ok: false, error: 'offline' | 'auth' | 'invalid', message: 'text for the user' }

importScripts('config.js'); // defines API_ORIGIN, the server address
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
  ensureUnreadAlarm();
  await refreshUnreadBadge();
  return success({ loggedIn: true, email: data.email, name: data.name, role: data.role });
}

// FR-07, FR-09, FR-22: content.js read a product page; send it to the server and return the verdict.
// Nothing is sent while the shopper is logged out.
async function handleObserve(message, sender) {
  const session = await readSession();
  if (!session || !session.token) {
    return failure('auth', 'Please log in to Price Pulse.');
  }
  const observation = message.observation;
  if (!observation || !observation.url || !observation.sku || !observation.price) {
    return failure('invalid', 'Could not read this page.');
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
  }
  return reply;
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

// "Watch Price & Track": one click from the badge or the popup. Watches the product with a target 5% below the
// current price. The shopper then gets one alert when the price drops to the target (or 20% at once), and one
// when Price Pulse has collected enough history for a real verdict.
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
    return success({ count: count });
  }
  if (reply.error === 'auth') {
    await chrome.action.setBadgeText({ text: '' });
  }
  return reply; // offline: keep the last number
}

// The service worker is stopped when idle, so a live stream cannot stay open here (SDS 7).
// Instead an alarm wakes it once a minute to ask for the unread count.
function ensureUnreadAlarm() {
  chrome.alarms.create(UNREAD_ALARM, { periodInMinutes: 1 });
}

chrome.runtime.onInstalled.addListener(() => {
  ensureUnreadAlarm();
  refreshUnreadBadge();
});
chrome.runtime.onStartup.addListener(() => {
  ensureUnreadAlarm();
  refreshUnreadBadge();
});
chrome.alarms.onAlarm.addListener((alarm) => {
  if (alarm.name === UNREAD_ALARM) {
    refreshUnreadBadge();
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

// ---------- any shop: sites the shopper turned on ----------
// Daraz and the Sample Store are built in (manifest.json). For any other shop the shopper presses
// "Turn on for this site" in the popup; Chrome asks permission for THAT site only, and the reading
// scripts are then added to it. Nothing runs on sites the shopper did not turn on (FR-08, NFR-03).

const SITES_KEY = 'enabledSites';
const SITE_SCRIPT_ID = 'price-pulse-sites';
const ALL_SHOPS = 'https://*/*';      // "Turn on for all shops": every web page; only product pages are ever sent
const ALL_SHOPS_HTTP = 'http://*/*';  // the few shops without https
const CONTENT_FILES = ['adapters/BaseAdapter.js', 'adapters/DarazAdapter.js', 'adapters/SampleStoreAdapter.js',
  'adapters/GenericAdapter.js', 'content.js'];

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

const HANDLERS = {
  PING: handlePing,
  GET_SESSION: handleGetSession,
  LOGIN: handleLogin,
  SIGNUP: handleSignup,
  LOGOUT: handleLogout,
  OBSERVE: handleObserve,
  GET_PAGE_VERDICT: handleGetPageVerdict,
  GET_PRODUCT_INSIGHTS: handleGetProductInsights,
  WATCH: handleWatch,
  WATCH_TRACK: handleWatchTrack,
  GET_WATCHLIST: handleGetWatchlist,
  REMOVE_WATCH: handleRemoveWatch,
  GET_NOTIFICATIONS: handleGetNotifications,
  MARK_READ: handleMarkRead,
  REFRESH_BADGE: handleRefreshBadge,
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
