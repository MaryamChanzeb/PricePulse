// Price Pulse popup. It never calls the server itself: it asks background.js with messages.
// All text goes into the page with textContent, never innerHTML (product titles come from store pages).

const VIEW_IDS = ['view-loading', 'view-offline', 'view-login', 'view-account'];
const PANELS = { page: 'panel-page', watchlist: 'panel-watchlist', alerts: 'panel-alerts' };
const PASSWORD_RULE = /^(?=.*\d).{8,}$/; // FR-01: at least 8 characters and one digit
const EMAIL_SHAPE = /^[^@\s]+@[^@\s]+\.[^@\s]+$/;
const MAX_ALERTS_SHOWN = 10;

// The dashboard is on the same server the extension talks to (API_ORIGIN comes from config.js).
document.getElementById('dashboard-link').href = API_ORIGIN + '/dashboard.html#watchlist';

// Verdict -> word and colour class (SDS 9). Same mapping as the badge on the page.
const VERDICTS = {
  GENUINE:                { label: 'Genuine Deal',        css: 'pp-verdict-genuine' },
  INFLATED_ORIGINAL:      { label: 'Inflated Discount',   css: 'pp-verdict-inflated' },
  PRICE_HIKE_BEFORE_SALE: { label: 'Inflated Discount',   css: 'pp-verdict-inflated' },
  PERPETUAL_SALE:         { label: 'Permanent Sale',      css: 'pp-verdict-perpetual' },
  NOT_ENOUGH_DATA:        { label: 'Tracking started - not enough history yet', css: 'pp-verdict-nodata' }
};

// Cold start: early, LOW-confidence look at the discount while history is short.
const EARLY = {
  LOOKS_SUSPICIOUS:    { words: 'Discount looks suspicious',        css: 'pp-verdict-early-suspicious' },
  LOOKS_FAIR:          { words: 'Discount looks fair so far',       css: 'pp-verdict-early-fair' },
  NO_DISCOUNT_CLAIMED: { words: 'No discount claimed on this page', css: 'pp-verdict-nodata' }
};

let currentProductId = null;

function byId(id) {
  return document.getElementById(id);
}

function showView(viewId) {
  for (const id of VIEW_IDS) {
    byId(id).hidden = (id !== viewId);
  }
  hideError();
}

function showError(text) {
  const box = byId('popup-error');
  box.textContent = text;
  box.hidden = false;
}

function hideError() {
  const box = byId('popup-error');
  box.textContent = '';
  box.hidden = true;
}

function rupees(value) {
  if (value === null || value === undefined) {
    return '-';
  }
  return 'Rs ' + Number(value).toLocaleString('en-US', { maximumFractionDigits: 2 });
}

function percent(value) {
  return Math.round(Number(value)) + '%';
}

function verdictInfo(verdict) {
  return VERDICTS[verdict] || VERDICTS.NOT_ENOUGH_DATA;
}

// Only real web addresses become links (a "javascript:" address would be a security hole).
function safeUrl(url) {
  return typeof url === 'string' && /^https?:\/\//i.test(url) ? url : null;
}

// Sends a message to background.js and always resolves with a reply object.
function sendToBackground(message) {
  return new Promise((resolve) => {
    chrome.runtime.sendMessage(message, (reply) => {
      if (chrome.runtime.lastError || !reply) {
        resolve({ ok: false, error: 'invalid', message: 'Price Pulse could not start. Reload the extension.' });
        return;
      }
      resolve(reply);
    });
  });
}

// Shared handling of a failed reply: offline view, back to login, or a message.
function handleFailure(reply) {
  if (reply.error === 'offline') {
    showView('view-offline');
  } else if (reply.error === 'auth') {
    showView('view-login');
    showLoginTab('login');
    showError(reply.message);
  } else {
    showError(reply.message);
  }
}

// ---------- start-up ----------

async function init() {
  showView('view-loading');

  const ping = await sendToBackground({ type: 'PING' });
  if (!ping.ok) {
    if (ping.error === 'offline') {
      showView('view-offline'); // FR-42
    } else {
      showView('view-login');
      showError(ping.message);
    }
    return;
  }

  const session = await sendToBackground({ type: 'GET_SESSION' });
  if (session.ok && session.data.loggedIn) {
    await showAccount(session.data);
  } else {
    showView('view-login'); // FR-09: ask to log in before anything is sent
    showLoginTab('login');
  }
}

// ---------- log in / sign up ----------

function showLoginTab(name) {
  const loginActive = (name === 'login');
  byId('tab-login').setAttribute('aria-selected', String(loginActive));
  byId('tab-signup').setAttribute('aria-selected', String(!loginActive));
  byId('form-login').hidden = !loginActive;
  byId('form-signup').hidden = loginActive;
  hideError();
}

function setBusy(form, busy) {
  for (const element of form.elements) {
    element.disabled = busy;
  }
}

async function handleAuthReply(reply) {
  if (reply.ok) {
    await showAccount(reply.data);
    return;
  }
  if (reply.error === 'offline') {
    showView('view-offline');
    return;
  }
  showError(reply.message); // e.g. "Invalid email or password" or "This email is already registered"
}

async function onLoginSubmit(event) {
  event.preventDefault();
  const form = byId('form-login');
  const email = byId('login-email').value.trim();
  const password = byId('login-password').value;
  if (!email || !password) {
    showError('Enter your email and password.');
    return;
  }
  hideError();
  setBusy(form, true);
  const reply = await sendToBackground({ type: 'LOGIN', email: email, password: password });
  setBusy(form, false);
  await handleAuthReply(reply);
}

async function onSignupSubmit(event) {
  event.preventDefault();
  const form = byId('form-signup');
  const name = byId('signup-name').value.trim();
  const email = byId('signup-email').value.trim();
  const password = byId('signup-password').value;

  // Same checks as the server, so the shopper gets the message at once. The server checks again.
  if (!name) {
    showError('Name is required');
    return;
  }
  if (!EMAIL_SHAPE.test(email)) {
    showError('Enter a valid email address');
    return;
  }
  if (!PASSWORD_RULE.test(password)) {
    showError('Password must have at least 8 characters and at least one digit');
    return;
  }
  hideError();
  setBusy(form, true);
  const reply = await sendToBackground({ type: 'SIGNUP', name: name, email: email, password: password });
  setBusy(form, false);
  await handleAuthReply(reply);
}

function linkShowPassword(checkboxId, inputId) {
  byId(checkboxId).addEventListener('change', (event) => {
    byId(inputId).type = event.target.checked ? 'text' : 'password';
  });
}

async function onLogout() {
  await sendToBackground({ type: 'LOGOUT' });
  await init();
}

// ---------- logged in ----------

async function showAccount(user) {
  byId('account-name').textContent = user.name || '';
  byId('account-email').textContent = user.email || '';
  showView('view-account');
  showPanel('page');
  await Promise.all([loadPageVerdict(), refreshUnreadCount()]);
}

function showPanel(name) {
  for (const key of Object.keys(PANELS)) {
    byId(PANELS[key]).hidden = (key !== name);
    byId('tab-' + key).setAttribute('aria-selected', String(key === name));
  }
  hideError();
  if (name === 'watchlist') {
    loadWatchlist();
  } else if (name === 'alerts') {
    loadAlerts();
  }
}

// The tab the popup was opened on. "activeTab" lets the popup see its address while it is open.
function activeTab() {
  return new Promise((resolve) => {
    chrome.tabs.query({ active: true, currentWindow: true }, (tabs) => {
      resolve(tabs && tabs[0] ? tabs[0] : null);
    });
  });
}

let currentTab = null;
let siteState = null;

// "This page": the verdict content.js got for the current tab (FR-22).
async function loadPageVerdict() {
  currentTab = await activeTab();
  const reply = await sendToBackground({ type: 'GET_PAGE_VERDICT', tabId: currentTab ? currentTab.id : null });
  const result = reply.ok ? reply.data : null;
  if (!result || !result.verdict) {
    currentProductId = null;
    byId('page-empty').hidden = false;
    byId('page-verdict').hidden = true;
    await showSiteState();
    return;
  }
  currentProductId = result.productId;
  const verdict = result.verdict;
  const info = verdictInfo(verdict.verdict);

  byId('page-empty').hidden = true;
  byId('page-verdict').hidden = false;
  byId('page-title').textContent = result.productTitle || '';
  const box = byId('verdict-box');
  box.className = 'pp-verdict ' + info.css;
  box.textContent = info.label;

  const parts = [];
  if (verdict.claimedDiscountPct !== null && verdict.claimedDiscountPct !== undefined) {
    parts.push('Claimed ' + percent(verdict.claimedDiscountPct));
  }
  if (verdict.realDiscountPct !== null && verdict.realDiscountPct !== undefined) {
    parts.push('Real ' + percent(verdict.realDiscountPct));
  }
  // Confidence of a real verdict (HIGH / MEDIUM), from history length, checks, other stores and the claim size.
  const level = verdict.confidence && verdict.verdict !== 'NOT_ENOUGH_DATA' ? verdict.confidence.level : null;
  if (level === 'HIGH' || level === 'MEDIUM') {
    parts.push((level === 'HIGH' ? 'High' : 'Medium') + ' confidence');
    byId('verdict-numbers').title = (verdict.confidence.signals || []).join(' ');
  } else {
    byId('verdict-numbers').removeAttribute('title');
  }
  byId('verdict-numbers').textContent = parts.join(' | ');
  byId('verdict-reason').textContent = verdict.reason || '';

  const early = verdict.verdict === 'NOT_ENOUGH_DATA' ? verdict.earlyTracking : null;
  if (early) {
    const look = EARLY[early.assessment] || EARLY.NO_DISCOUNT_CLAIMED;
    box.className = 'pp-verdict ' + look.css;
    box.textContent = 'Tracking automatically: day ' + early.day;
    parts.unshift(look.words + ' (confidence: Low)');
    parts.push(early.progress);
    byId('verdict-numbers').textContent = parts.join(' | ');
    byId('verdict-reason').textContent = early.reason;
  }
  const watchTrack = byId('btn-watch-track');
  watchTrack.hidden = false;
  watchTrack.disabled = false;
  watchTrack.textContent = 'Set price alert (5% below)';
  if (verdict.saleStory) {
    byId('verdict-reason').textContent = verdict.saleStory.summary;
  }
  byId('watch-result').hidden = true;
  loadInsights(result.productId, result.verdict);
}

// ---------- 30-day summary and other stores ----------

async function loadInsights(productId) {
  const box = byId('insights');
  box.hidden = true;
  const reply = await sendToBackground({ type: 'GET_PRODUCT_INSIGHTS', productId: productId });
  if (!reply.ok) {
    return; // the verdict is still shown; the extra details are optional
  }
  const points = reply.data.history.points || [];
  const prices = points.map((point) => Number(point.price));
  drawTrend(prices);
  if (prices.length === 0) {
    byId('insight-summary').textContent = 'No accepted prices in the last 30 days yet.';
  } else {
    byId('insight-summary').textContent = 'Lowest ' + rupees(Math.min(...prices)) + ' | Highest ' +
      rupees(Math.max(...prices)) + ' | ' + prices.length + ' price' + (prices.length === 1 ? '' : 's') + ' recorded';
  }

  const list = byId('compare-list');
  list.replaceChildren();
  const others = reply.data.compare || [];
  byId('compare-title').hidden = others.length === 0;
  const pagePrice = prices.length > 0 ? prices[prices.length - 1] : null;
  for (const other of others) {
    const li = document.createElement('li');
    const url = safeUrl(other.url);
    const name = document.createElement(url ? 'a' : 'span');
    name.className = 'pp-item-title';
    name.textContent = other.storeName + ': ' + rupees(other.latestPrice);
    if (url) {
      name.href = url;
      name.target = '_blank';
      name.rel = 'noopener';
    }
    li.appendChild(name);
    if (pagePrice !== null && Number(other.latestPrice) < pagePrice) {
      const cheaper = document.createElement('span');
      cheaper.className = 'pp-cheaper';
      cheaper.textContent = '  cheaper';
      li.appendChild(cheaper);
    }
    const title = document.createElement('div');
    title.className = 'pp-item-meta';
    title.textContent = other.title;
    li.appendChild(title);
    list.appendChild(li);
  }
  box.hidden = false;
}

// A small line of the 30-day prices (SVG built with DOM methods, no innerHTML).
function drawTrend(prices) {
  const svg = byId('trend');
  svg.replaceChildren();
  svg.style.display = prices.length < 2 ? 'none' : 'block';
  if (prices.length < 2) {
    return;
  }
  const width = 292;
  const height = 44;
  const min = Math.min(...prices);
  const max = Math.max(...prices);
  const range = max - min || 1;
  const coordinates = prices.map((price, index) => {
    const x = 4 + (index * (width - 8)) / (prices.length - 1);
    const y = height - 4 - ((price - min) * (height - 8)) / range;
    return x.toFixed(1) + ',' + y.toFixed(1);
  });
  const line = document.createElementNS('http://www.w3.org/2000/svg', 'polyline');
  line.setAttribute('points', coordinates.join(' '));
  line.setAttribute('fill', 'none');
  line.setAttribute('stroke', '#0F766E');
  line.setAttribute('stroke-width', '2');
  svg.appendChild(line);
}

// ---------- any shop: turn Price Pulse on or off for the current site ----------

async function showSiteState() {
  const message = byId('site-message');
  const on = byId('btn-site-on');
  const off = byId('btn-site-off');
  const hint = byId('site-hint');
  on.hidden = true;
  off.hidden = true;
  hint.hidden = true;
  byId('all-shops-box').hidden = true;
  byId('btn-all-off').hidden = true;
  siteState = null;
  if (!currentTab || !currentTab.url) {
    message.textContent = "Open a shop's product page to see its verdict.";
    return;
  }
  const reply = await sendToBackground({ type: 'GET_SITE_STATUS', url: currentTab.url });
  if (!reply.ok) {
    message.textContent = reply.message;
    return;
  }
  siteState = reply.data;
  if (siteState.builtIn) {
    message.textContent = 'Open a product page on this shop to see its verdict.';
  } else if (!siteState.supportedPage) {
    message.textContent = "Open a shop's product page to see its verdict.";
  } else if (siteState.enabled) {
    message.textContent = 'Price Pulse is on for ' + (siteState.allShops ? 'all shops' : siteState.host) +
      '. Open a product page here. If no badge appears, Price Pulse could not find one clear price on this page.';
    off.hidden = siteState.allShops; // a single site cannot be turned off while "all shops" is on
  } else {
    message.textContent = 'Price Pulse is off for ' + siteState.host + '. Turn it on to check discounts on this shop.';
    on.hidden = false;
    hint.hidden = false;
  }
  byId('all-shops-box').hidden = !!siteState.allShops || siteState.builtIn || !siteState.supportedPage;
  byId('btn-all-off').hidden = !siteState.allShops;
}

// "Turn on for all shops": one Chrome question for all https websites.
function onAllShopsOn() {
  const tab = currentTab;
  chrome.permissions.request({ origins: ['https://*/*', 'http://*/*'] }, async (granted) => {
    if (chrome.runtime.lastError || !granted) {
      showError('Price Pulse was not turned on for all shops: permission was not given.');
      return;
    }
    const reply = await sendToBackground({ type: 'ENABLE_ALL_SHOPS', url: tab ? tab.url : null, tabId: tab ? tab.id : null });
    if (!reply.ok) {
      showError(reply.message);
      return;
    }
    byId('site-message').textContent = 'Turned on for all shops. Checking this page...';
    byId('all-shops-box').hidden = true;
    byId('btn-site-on').hidden = true;
    byId('site-hint').hidden = true;
    setTimeout(loadPageVerdict, 3000);
  });
}

async function onAllShopsOff() {
  const reply = await sendToBackground({ type: 'DISABLE_ALL_SHOPS' });
  if (!reply.ok) {
    showError(reply.message);
    return;
  }
  await showSiteState();
}

// Must ask Chrome straight away inside the click (Chrome only shows the question after a user action).
function onSiteOn() {
  if (!siteState || !siteState.pattern) {
    return;
  }
  const tab = currentTab;
  chrome.permissions.request({ origins: [siteState.pattern] }, async (granted) => {
    if (chrome.runtime.lastError || !granted) {
      showError('Price Pulse was not turned on: permission was not given.');
      return;
    }
    const reply = await sendToBackground({ type: 'ENABLE_SITE', url: tab.url, tabId: tab.id });
    if (!reply.ok) {
      showError(reply.message);
      return;
    }
    byId('site-message').textContent = 'Turned on. Checking this page...';
    byId('btn-site-on').hidden = true;
    byId('site-hint').hidden = true;
    setTimeout(loadPageVerdict, 3000);
  });
}

async function onSiteOff() {
  if (!currentTab) {
    return;
  }
  const reply = await sendToBackground({ type: 'DISABLE_SITE', url: currentTab.url });
  if (!reply.ok) {
    showError(reply.message);
    return;
  }
  await showSiteState();
}

// FR-24: Watch button.
async function onWatchSubmit(event) {
  event.preventDefault();
  const target = Number(byId('watch-target').value);
  if (!currentProductId) {
    showError('Open a product page first.');
    return;
  }
  if (!Number.isFinite(target) || target <= 0) {
    showError('Target price must be greater than zero');
    return;
  }
  hideError();
  const form = byId('form-watch');
  setBusy(form, true);
  const reply = await sendToBackground({ type: 'WATCH', productId: currentProductId, targetPrice: target });
  setBusy(form, false);
  if (reply.ok) {
    const result = byId('watch-result');
    result.textContent = 'Watching. You will get one alert when the price is at or below ' + rupees(target) + '.';
    result.hidden = false;
    byId('watch-target').value = '';
  } else {
    handleFailure(reply); // e.g. "Already in your watchlist" or "Watchlist limit reached (20)"
  }
}

// Cold start: one click watches the product (target 5% below the current price, set by background.js).
async function onWatchTrack() {
  if (!currentProductId) {
    showError('Open a product page first.');
    return;
  }
  hideError();
  const button = byId('btn-watch-track');
  button.disabled = true;
  const reply = await sendToBackground({ type: 'WATCH_TRACK', productId: currentProductId });
  if (reply.ok) {
    const result = byId('watch-result');
    result.textContent = 'Alert set: you are told once when the price is at or below ' +
      rupees(reply.data.targetPrice) + '.';
    result.hidden = false;
    button.hidden = true;
  } else {
    button.disabled = false;
    handleFailure(reply); // e.g. "Already in your watchlist"
  }
}

// ---------- watchlist summary (FR-33): the full watchlist is on the web dashboard ----------

async function loadWatchlist() {
  byId('watchlist-stats').hidden = true;
  byId('watchlist-reached').hidden = true;
  byId('watchlist-summary').textContent = 'Loading...';
  const reply = await sendToBackground({ type: 'GET_WATCHLIST' });
  if (!reply.ok) {
    byId('watchlist-summary').textContent = '';
    handleFailure(reply);
    return;
  }
  const items = reply.data || [];
  if (items.length === 0) {
    byId('watchlist-summary').textContent =
      'No price alerts yet. Products you see are tracked anyway; set an alert on a product page.';
    return;
  }
  const reached = items.filter((item) => item.currentPrice !== null && Number(item.currentPrice) <= Number(item.targetPrice));
  byId('watchlist-summary').textContent = '';
  byId('stat-watching').textContent = String(items.length);
  byId('stat-reached').textContent = String(reached.length);
  byId('stat-early').textContent = String(items.filter((item) => item.verdict === 'NOT_ENOUGH_DATA').length);
  byId('watchlist-stats').hidden = false;
  if (reached.length > 0) {
    byId('watchlist-reached').textContent = reached.length === 1
      ? reached[0].title + ' is at or below your target.'
      : reached.length + ' products are at or below your target.';
    byId('watchlist-reached').hidden = false;
  }
}

// Opens the web dashboard in a new tab on one section; background.js passes the login along.
async function openDashboard(section) {
  const reply = await sendToBackground({ type: 'OPEN_DASHBOARD', section: section });
  if (!reply.ok) {
    handleFailure(reply);
    return;
  }
  window.close();
}

// ---------- notifications (FR-31, FR-32) ----------

async function refreshUnreadCount() {
  const reply = await sendToBackground({ type: 'REFRESH_BADGE' });
  const badge = byId('alerts-count');
  const count = reply.ok && reply.data ? reply.data.count : 0;
  badge.textContent = String(count);
  badge.hidden = count === 0;
}

async function loadAlerts() {
  const list = byId('alert-items');
  list.replaceChildren();
  const reply = await sendToBackground({ type: 'GET_NOTIFICATIONS' });
  if (!reply.ok) {
    handleFailure(reply);
    return;
  }
  const notifications = (reply.data || []).slice(0, MAX_ALERTS_SHOWN);
  byId('alerts-empty').hidden = notifications.length > 0;
  for (const notification of notifications) {
    list.appendChild(alertElement(notification));
  }
}

function alertElement(notification) {
  const li = document.createElement('li');
  const text = document.createElement('div');
  text.textContent = notification.message;
  if (!notification.read) {
    text.className = 'pp-unread';
  }
  const when = document.createElement('div');
  when.className = 'pp-item-meta';
  when.textContent = new Date(notification.createdAt).toLocaleString();
  li.append(text, when);

  if (!notification.read) {
    const button = document.createElement('button');
    button.type = 'button';
    button.className = 'pp-small-button';
    button.textContent = 'Mark as read';
    button.addEventListener('click', async () => {
      button.disabled = true;
      const reply = await sendToBackground({ type: 'MARK_READ', notificationId: notification.id });
      if (reply.ok) {
        await Promise.all([loadAlerts(), refreshUnreadCount()]);
      } else {
        button.disabled = false;
        handleFailure(reply);
      }
    });
    li.appendChild(button);
  }
  return li;
}

document.addEventListener('DOMContentLoaded', () => {
  byId('btn-retry').addEventListener('click', init);
  byId('btn-logout').addEventListener('click', onLogout);
  byId('tab-login').addEventListener('click', () => showLoginTab('login'));
  byId('tab-signup').addEventListener('click', () => showLoginTab('signup'));
  byId('form-login').addEventListener('submit', onLoginSubmit);
  byId('form-signup').addEventListener('submit', onSignupSubmit);
  byId('form-watch').addEventListener('submit', onWatchSubmit);
  byId('btn-watch-track').addEventListener('click', onWatchTrack);
  byId('tab-page').addEventListener('click', () => showPanel('page'));
  byId('tab-watchlist').addEventListener('click', () => showPanel('watchlist'));
  byId('tab-alerts').addEventListener('click', () => showPanel('alerts'));
  byId('btn-open-watchlist').addEventListener('click', () => openDashboard('watchlist'));
  byId('btn-open-alerts').addEventListener('click', () => openDashboard('alerts'));
  byId('dashboard-link').addEventListener('click', (event) => {
    event.preventDefault(); // opened by background.js, which also passes the login along
    openDashboard('watchlist');
  });
  byId('btn-site-on').addEventListener('click', onSiteOn);
  byId('btn-site-off').addEventListener('click', onSiteOff);
  byId('btn-all-on').addEventListener('click', onAllShopsOn);
  byId('btn-all-off').addEventListener('click', onAllShopsOff);
  linkShowPassword('login-show-password', 'login-password');
  linkShowPassword('signup-show-password', 'signup-password');
  init();
});
