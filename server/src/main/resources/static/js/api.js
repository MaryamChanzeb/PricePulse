// Price Pulse dashboard: shared helpers for every page (API calls, login session, formatting).
// Security rules used everywhere: text from the server is inserted with textContent (never innerHTML),
// and only http(s) addresses are used as links.

const PP = (function () {
  'use strict';

  const TOKEN_KEY = 'pricepulse.token';
  const USER_KEY = 'pricepulse.user';
  const HANDOVER_KEY = 'pricepulse.handover'; // set by the extension when it opens the dashboard (login.js)

  // Verdict -> word and colour (SDS 9). Same words as the extension badge.
  const VERDICTS = {
    GENUINE:                { label: 'Genuine Deal',        css: 'pp-verdict-genuine' },
    INFLATED_ORIGINAL:      { label: 'Inflated Discount',   css: 'pp-verdict-inflated' },
    PRICE_HIKE_BEFORE_SALE: { label: 'Inflated Discount',   css: 'pp-verdict-inflated' },
    PERPETUAL_SALE:         { label: 'Permanent Sale',      css: 'pp-verdict-perpetual' },
    NOT_ENOUGH_DATA:        { label: 'Tracking started - not enough history yet', css: 'pp-verdict-nodata' }
  };

  class ApiError extends Error {
    constructor(status, message) {
      super(message);
      this.status = status;
    }
  }

  // ---------- login session (token in this browser only) ----------

  // One browser can hold a shopper login and an admin login side by side, each under its own keys. Before, both used
  // the same keys: when the extension opened the shopper dashboard, its login replaced the admin's, and the admin page
  // that was still open got "Access denied for your role" (bug B13).
  const ADMIN_PREFIX = 'pricepulse.admin.';
  const onAdminPage = /\/admin\.html$/.test(window.location.pathname);

  function keysFor(role) {
    return role === 'ADMIN'
      ? { token: ADMIN_PREFIX + 'token', user: ADMIN_PREFIX + 'user' }
      : { token: TOKEN_KEY, user: USER_KEY };
  }

  function pageRole() {
    return onAdminPage ? 'ADMIN' : 'SHOPPER';
  }

  function readSession(role) {
    const keys = keysFor(role);
    try {
      const user = JSON.parse(localStorage.getItem(keys.user) || 'null');
      const token = localStorage.getItem(keys.token);
      if (token && user && user.role === role) {
        return { token: token, user: user };
      }
    } catch (broken) {
      // unreadable: the same as not logged in
    }
    return { token: null, user: null };
  }

  // The login this page uses: the admin's on admin.html, the shopper's everywhere else. role (optional) asks for one.
  function session(role) {
    return readSession(role || pageRole());
  }

  function saveSession(auth) {
    const keys = keysFor(auth.role);
    localStorage.setItem(keys.token, auth.token);
    localStorage.setItem(keys.user, JSON.stringify({
      name: auth.name, email: auth.email, role: auth.role, dashboardPath: auth.dashboardPath
    }));
  }

  function clearSession() {
    const keys = keysFor(pageRole());
    localStorage.removeItem(keys.token);
    localStorage.removeItem(keys.user);
  }

  // An admin who logged in before the keys were split stays logged in: move that login to the admin keys.
  (function moveOldAdminLogin() {
    const old = { token: localStorage.getItem(TOKEN_KEY), user: localStorage.getItem(USER_KEY) };
    try {
      if (old.token && old.user && JSON.parse(old.user).role === 'ADMIN') {
        localStorage.setItem(ADMIN_PREFIX + 'token', old.token);
        localStorage.setItem(ADMIN_PREFIX + 'user', old.user);
        localStorage.removeItem(TOKEN_KEY);
        localStorage.removeItem(USER_KEY);
      }
    } catch (broken) {
      // unreadable: ignored, the user logs in again
    }
  })();

  function logout() {
    clearSession();
    window.location.href = onAdminPage ? 'login.html?next=admin.html' : 'index.html';
  }

  // The login page, told which page to come back to (for example dashboard.html#alerts).
  function loginAddress() {
    const page = window.location.pathname.split('/').pop() + window.location.search + window.location.hash;
    if (onAdminPage) {
      return 'login.html?next=admin.html';
    }
    return /^(dashboard|product)\.html/.test(page) ? 'login.html?next=' + encodeURIComponent(page) : 'login.html';
  }

  // Sends the user to the login page if this browser has no login for the role ('SHOPPER' or 'ADMIN').
  function requireLogin(role) {
    const current = session(role);
    if (!current.token) {
      window.location.replace(loginAddress());
      return null;
    }
    return current;
  }

  // ---------- API ----------

  // Calls /api + path. Resolves with the JSON answer; rejects with an ApiError that has a readable message.
  async function api(path, options) {
    const settings = options || {};
    const headers = { 'Accept': 'application/json' };
    if (settings.body !== undefined) {
      headers['Content-Type'] = 'application/json';
    }
    if (settings.auth !== false) {
      const token = session().token;
      if (token) {
        headers['Authorization'] = 'Bearer ' + token;
      }
    }
    let response;
    try {
      response = await fetch('/api' + path, {
        method: settings.method || 'GET',
        headers: headers,
        body: settings.body === undefined ? undefined : JSON.stringify(settings.body)
      });
    } catch (networkError) {
      throw new ApiError(0, 'The Price Pulse server cannot be reached. Please try again.');
    }
    const text = await response.text();
    let data = null;
    try {
      data = text ? JSON.parse(text) : null;
    } catch (notJson) {
      data = null;
    }
    if (!response.ok) {
      if (response.status === 401 && settings.auth !== false) {
        clearSession(); // token expired (24 hours) or invalid
        window.location.href = 'login.html?expired=1' + (onAdminPage ? '&next=admin.html' : '');
      }
      throw new ApiError(response.status, (data && data.message) || ('Request failed (' + response.status + ')'));
    }
    return data;
  }

  // ---------- small DOM and format helpers ----------

  function el(tag, className, text) {
    const element = document.createElement(tag);
    if (className) {
      element.className = className;
    }
    if (text !== undefined && text !== null) {
      element.textContent = text;
    }
    return element;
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

  function verdictBadge(verdict) {
    const info = verdictInfo(verdict);
    return el('span', 'pp-verdict ' + info.css, info.label);
  }

  function safeUrl(url) {
    return typeof url === 'string' && /^https?:\/\//i.test(url) ? url : null;
  }

  function timeAgo(isoText) {
    if (!isoText) {
      return 'never';
    }
    const minutes = Math.round((Date.now() - new Date(isoText).getTime()) / 60000);
    if (minutes < 1) { return 'just now'; }
    if (minutes < 60) { return minutes + ' minute' + (minutes === 1 ? '' : 's') + ' ago'; }
    const hours = Math.round(minutes / 60);
    if (hours < 24) { return hours + ' hour' + (hours === 1 ? '' : 's') + ' ago'; }
    const days = Math.round(hours / 24);
    return days + ' day' + (days === 1 ? '' : 's') + ' ago';
  }

  // Shows a dismissable Bootstrap alert inside the given container (text only).
  function showAlert(container, message, type) {
    container.replaceChildren();
    if (!message) {
      return;
    }
    const box = el('div', 'alert alert-' + (type || 'danger') + ' d-flex justify-content-between align-items-start');
    box.setAttribute('role', 'alert');
    box.appendChild(el('span', null, message));
    const close = el('button', 'btn-close ms-2');
    close.type = 'button';
    close.setAttribute('aria-label', 'Close');
    close.addEventListener('click', () => container.replaceChildren());
    box.appendChild(close);
    container.appendChild(box);
  }

  // Busy button: spinner, disabled, aria-busy (css .is-busy). busy(button, false) restores it.
  function busy(button, on) {
    if (!button) {
      return;
    }
    button.disabled = on;
    button.classList.toggle('is-busy', on);
    button.setAttribute('aria-busy', String(on));
  }

  // Slide-in toast in the bottom corner (#toast-area). type: success, info, warning or danger.
  function toast(message, type, title) {
    const area = document.getElementById('toast-area');
    if (!area) {
      return;
    }
    const box = el('div', 'pp-toast pp-toast-' + (type || 'success'));
    box.setAttribute('role', type === 'danger' ? 'alert' : 'status');
    const body = el('div', 'flex-grow-1');
    if (title) {
      body.appendChild(el('strong', 'd-block', title));
    }
    body.appendChild(el('span', null, message));
    const close = el('button', 'btn-close btn-close-sm ms-2');
    close.type = 'button';
    close.setAttribute('aria-label', 'Close');
    box.append(body, close);
    area.appendChild(box);
    const hide = () => {
      box.classList.add('leaving');
      setTimeout(() => box.remove(), 220);
    };
    close.addEventListener('click', hide);
    setTimeout(hide, 6000);
  }

  // CSV download made in the browser. Cells that a spreadsheet would run as a formula (=, +, -, @) get a ' first.
  function downloadCsv(fileName, rows) {
    const cell = (value) => {
      let text = value === null || value === undefined ? '' : String(value);
      if (/^[=+\-@\t\r]/.test(text)) {
        text = "'" + text;
      }
      return /[",\n\r]/.test(text) ? '"' + text.replace(/"/g, '""') + '"' : text;
    };
    const csv = rows.map((row) => row.map(cell).join(',')).join('\r\n');
    const link = el('a');
    link.href = URL.createObjectURL(new Blob(['\ufeff' + csv], { type: 'text/csv;charset=utf-8' }));
    link.download = fileName;
    document.body.appendChild(link);
    link.click();
    setTimeout(() => {
      URL.revokeObjectURL(link.href);
      link.remove();
    }, 0);
  }

  // Confidence of a verdict (HIGH / MEDIUM / EARLY), with the signals as a tooltip and for screen readers.
  const CONFIDENCE = {
    HIGH: { label: 'High confidence', css: 'pp-conf-high' },
    MEDIUM: { label: 'Medium confidence', css: 'pp-conf-medium' },
    EARLY: { label: 'Early tracking', css: 'pp-conf-early' }
  };

  function confidenceBadge(confidence) {
    if (!confidence || !CONFIDENCE[confidence.level]) {
      return null;
    }
    const info = CONFIDENCE[confidence.level];
    const badge = el('span', 'pp-conf ' + info.css, info.label);
    const signals = (confidence.signals || []).join(' ');
    if (signals) {
      badge.title = signals;
      badge.setAttribute('aria-label', info.label + '. ' + signals);
    }
    return badge;
  }

  // "Verified Deal Card": a short text about the verdict that the shopper can share or paste anywhere.
  async function shareDeal(deal) {
    const lines = [
      'Price Pulse check: ' + verdictInfo(deal.verdict).label,
      deal.title + ' at ' + deal.storeName + ': ' + rupees(deal.price)
    ];
    if (deal.realDiscountPct !== null && deal.realDiscountPct !== undefined) {
      lines.push('Real discount: ' + percent(deal.realDiscountPct) + ' vs the 30-day median'
        + (deal.claimedDiscountPct !== null && deal.claimedDiscountPct !== undefined
          ? ' (store claims ' + percent(deal.claimedDiscountPct) + ')' : ''));
    }
    if (deal.confidence && CONFIDENCE[deal.confidence.level]) {
      lines.push(CONFIDENCE[deal.confidence.level].label + ', checked ' + new Date().toLocaleDateString('en-GB'));
    }
    const url = safeUrl(deal.url);
    const text = lines.join('\n');
    if (navigator.share) {
      try {
        await navigator.share({ title: 'Price Pulse deal check', text: text, url: url || undefined });
        return 'shared';
      } catch (cancelled) {
        if (cancelled && cancelled.name === 'AbortError') {
          return 'cancelled';
        }
      }
    }
    await navigator.clipboard.writeText(url ? text + '\n' + url : text);
    return 'copied';
  }

  // Fills the navbar user name and wires the Log out button (pages with a navbar).
  function setupNavbar(current) {
    const name = document.getElementById('nav-user-name');
    if (name) {
      name.textContent = current.user.name;
    }
    const logoutButton = document.getElementById('nav-logout');
    if (logoutButton) {
      logoutButton.addEventListener('click', logout);
    }
    navIndicator();
  }

  // Floating pill navbar: a pill slides behind the active link (desktop). It follows the "active" class, which
  // the dashboard changes when its section changes. Without it (phone menu, no JS) the active link has its own pill.
  function navIndicator() {
    const list = document.querySelector('.pp-navbar .navbar-nav');
    if (!list) {
      return;
    }
    const pill = el('span', 'pp-nav-indicator');
    pill.setAttribute('aria-hidden', 'true');
    list.prepend(pill);
    list.classList.add('has-indicator');
    const move = () => {
      const active = list.querySelector('.nav-link.active');
      if (!active || active.offsetWidth === 0) {
        pill.style.opacity = '0';
        return;
      }
      const listBox = list.getBoundingClientRect();
      const box = active.getBoundingClientRect();
      pill.style.opacity = '1';
      pill.style.width = box.width + 'px';
      pill.style.height = box.height + 'px';
      pill.style.transform = 'translate(' + (box.left - listBox.left) + 'px, ' + (box.top - listBox.top) + 'px)';
    };
    new MutationObserver(move).observe(list, { subtree: true, attributes: true, attributeFilter: ['class'] });
    window.addEventListener('resize', move);
    if (document.fonts && document.fonts.ready) {
      document.fonts.ready.then(move);
    }
    move();
  }

  return {
    ApiError, api, session, saveSession, clearSession, logout, requireLogin, HANDOVER_KEY,
    el, rupees, percent, verdictInfo, verdictBadge, safeUrl, timeAgo, showAlert, setupNavbar,
    busy, toast, downloadCsv, confidenceBadge, shareDeal
  };
})();
