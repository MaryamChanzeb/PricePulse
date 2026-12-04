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

  function session() {
    try {
      return {
        token: localStorage.getItem(TOKEN_KEY),
        user: JSON.parse(localStorage.getItem(USER_KEY) || 'null')
      };
    } catch (broken) {
      return { token: null, user: null };
    }
  }

  function saveSession(auth) {
    localStorage.setItem(TOKEN_KEY, auth.token);
    localStorage.setItem(USER_KEY, JSON.stringify({
      name: auth.name, email: auth.email, role: auth.role, dashboardPath: auth.dashboardPath
    }));
  }

  function clearSession() {
    localStorage.removeItem(TOKEN_KEY);
    localStorage.removeItem(USER_KEY);
  }

  function logout() {
    clearSession();
    window.location.href = 'login.html';
  }

  // Sends the user to the login page if there is no token. role: 'SHOPPER' or 'ADMIN' (optional).
  // The login page, told which page to come back to (for example dashboard.html#alerts).
  function loginAddress() {
    const page = window.location.pathname.split('/').pop() + window.location.search + window.location.hash;
    return /^(dashboard|product)\.html/.test(page) ? 'login.html?next=' + encodeURIComponent(page) : 'login.html';
  }

  function requireLogin(role) {
    const current = session();
    if (!current.token || !current.user) {
      window.location.replace(loginAddress());
      return null;
    }
    if (role && current.user.role !== role) {
      window.location.replace(current.user.dashboardPath || 'login.html');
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
        window.location.href = 'login.html?expired=1';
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
  }

  return {
    ApiError, api, session, saveSession, clearSession, logout, requireLogin, HANDOVER_KEY,
    el, rupees, percent, verdictInfo, verdictBadge, safeUrl, timeAgo, showAlert, setupNavbar
  };
})();
