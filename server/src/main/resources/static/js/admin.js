// Admin portal (wireframe Screen 5, extended): KPI cards, extension users, flagged prices (FR-36, FR-37),
// supported stores (FR-38) and the summary per store (FR-39). All text goes in with textContent.
(function () {
  'use strict';

  // Only an admin login opens this page; a shopper is asked for one, and the server also answers 403 (FR-06).
  const current = PP.requireLogin('ADMIN');
  if (!current) {
    return;
  }
  PP.setupNavbar(current);
  const pageAlert = document.getElementById('page-alert');
  const SVG = 'http://www.w3.org/2000/svg';
  const reduceMotion = window.matchMedia('(prefers-reduced-motion: reduce)').matches;

  function cell(text, className) {
    return PP.el('td', className, text);
  }

  function icon(paths) {
    const svg = document.createElementNS(SVG, 'svg');
    svg.setAttribute('viewBox', '0 0 24 24');
    svg.setAttribute('aria-hidden', 'true');
    for (const d of paths) {
      const path = document.createElementNS(SVG, 'path');
      path.setAttribute('d', d);
      svg.appendChild(path);
    }
    return svg;
  }

  // Counts up from 0 to the value (skipped for "reduce motion").
  function countUp(element, value) {
    const target = Number(value) || 0;
    if (reduceMotion || target === 0) {
      element.textContent = target.toLocaleString('en-PK');
      return;
    }
    const start = performance.now();
    const step = (now) => {
      const progress = Math.min(1, (now - start) / 700);
      const eased = 1 - Math.pow(1 - progress, 3);
      element.textContent = Math.round(target * eased).toLocaleString('en-PK');
      if (progress < 1) {
        requestAnimationFrame(step);
      }
    };
    requestAnimationFrame(step);
  }

  // ---------- navbar: active link follows the section in view ----------

  const links = [...document.querySelectorAll('[data-admin-link]')];
  function setActive(name) {
    for (const link of links) {
      const active = link.dataset.adminLink === name;
      link.classList.toggle('active', active);
      if (active) {
        link.setAttribute('aria-current', 'true');
      } else {
        link.removeAttribute('aria-current');
      }
    }
  }
  if ('IntersectionObserver' in window) {
    const observer = new IntersectionObserver((entries) => {
      for (const entry of entries) {
        if (entry.isIntersecting) {
          setActive(entry.target.id);
        }
      }
    }, { rootMargin: '-35% 0px -55% 0px' });
    for (const link of links) {
      const section = document.getElementById(link.dataset.adminLink);
      if (section) {
        observer.observe(section);
      }
    }
  }
  for (const link of links) {
    link.addEventListener('click', () => {
      setActive(link.dataset.adminLink);
      const menu = document.getElementById('nav-menu');
      if (menu && menu.classList.contains('show') && window.bootstrap) {
        window.bootstrap.Collapse.getOrCreateInstance(menu).hide();
      }
    });
  }

  // ---------- KPI cards ----------

  const KPIS = [
    { key: 'shoppers', label: 'Shoppers', note: () => 'registered accounts', paths: ['M16 21v-2a4 4 0 0 0-4-4H6a4 4 0 0 0-4 4v2', 'M9 11a4 4 0 1 0 0-8 4 4 0 0 0 0 8z', 'M22 21v-2a4 4 0 0 0-3-3.87', 'M16 3.13a4 4 0 0 1 0 7.75'] },
    { key: 'activeExtensionUsers', label: 'Active extension users', note: (o) => 'sent a price in ' + o.activeDays + ' days', paths: ['M12 2a10 10 0 1 0 0 20 10 10 0 0 0 0-20z', 'M12 8a4 4 0 1 0 0 8 4 4 0 0 0 0-8z', 'M21.17 8H12', 'M3.95 6.06 8.54 14', 'M10.88 21.94 15.46 14'] },
    { key: 'trackedProducts', label: 'Tracked products', note: () => 'across every store', paths: ['M20.59 13.41 13.42 20.58a2 2 0 0 1-2.83 0L2 12V2h10l8.59 8.59a2 2 0 0 1 0 2.82z', 'M7 7h.01'] },
    { key: 'observations', label: 'Price observations', note: () => 'extension, tracker and archive', paths: ['M3 3v18h18', 'm7 15 4-5 3 3 5-7'] },
    { key: 'flaggedWaiting', label: 'Flagged (>60%)', note: (o) => o.flaggedWaiting ? 'waiting for your decision' : 'nothing to review', alert: true, paths: ['M12 22s8-4 8-10V5l-8-3-8 3v7c0 6 8 10 8 10z', 'M12 8v4', 'M12 16h.01'] },
    { key: 'supportedStores', label: 'Supported stores', note: (o) => 'of ' + o.stores + ' known stores', paths: ['M3 9l1-5h16l1 5', 'M4 9v11h16V9', 'M9 20v-6h6v6'] }
  ];

  async function loadOverview() {
    let overview;
    try {
      overview = await PP.api('/admin/overview');
    } catch (error) {
      if (error.status !== 404) {
        PP.showAlert(pageAlert, error.message);
        return;
      }
      overview = await overviewFromSummary(); // server started from an older build
      if (!overview) {
        return;
      }
    }
    const grid = document.getElementById('kpis');
    grid.replaceChildren(...KPIS.map((kpi, index) => {
      const card = PP.el('article', 'pp-kpi pp-kpi-' + (index % 3) + (kpi.alert && overview[kpi.key] > 0 ? ' pp-kpi-alert' : ''));
      const badge = PP.el('span', 'pp-kpi-icon');
      badge.appendChild(icon(kpi.paths));
      const mark = icon(kpi.paths);
      mark.setAttribute('class', 'pp-kpi-mark');
      const value = PP.el('span', 'pp-kpi-value', '0');
      const text = PP.el('div', 'min-w-0');
      text.append(value, PP.el('span', 'pp-kpi-label', kpi.label), PP.el('small', 'pp-kpi-note', kpi.note(overview)));
      card.append(badge, text, mark);
      if (overview[kpi.key] === null) {
        value.textContent = '—';
        card.title = 'Restart the server from the latest code to see this figure.';
      } else {
        countUp(value, overview[kpi.key]);
      }
      return card;
    }));
    const badge = document.getElementById('nav-flagged-count');
    badge.textContent = String(overview.flaggedWaiting);
    badge.hidden = overview.flaggedWaiting === 0;
  }

  // An older server has no /admin/overview: the same cards from /admin/summary (active users unknown).
  async function overviewFromSummary() {
    let summary;
    try {
      summary = await PP.api('/admin/summary');
    } catch (error) {
      PP.showAlert(pageAlert, error.message);
      return null;
    }
    const sum = (field) => summary.stores.reduce((total, store) => total + Number(store[field] || 0), 0);
    return {
      shoppers: summary.shoppers, activeExtensionUsers: null, activeDays: 30, trackedProducts: sum('products'),
      observations: sum('observations'), flaggedWaiting: summary.flaggedWaiting,
      supportedStores: summary.stores.filter((store) => store.supported).length, stores: summary.stores.length
    };
  }

  // ---------- extension users ----------

  const STATUS = {
    ACTIVE: { label: 'Active', css: 'pp-pill-good' },
    IDLE: { label: 'Idle', css: 'pp-pill-wait' },
    INACTIVE: { label: 'Inactive', css: 'pp-pill-muted' },
    NO_ACTIVITY: { label: 'No activity yet', css: 'pp-pill-muted' }
  };
  let users = [];
  let userFilter = 'all';
  const usersSearch = document.getElementById('users-search');

  function renderUsers() {
    const words = usersSearch.value.trim().toLowerCase();
    const shown = users.filter((user) => (userFilter === 'all' || user.status === userFilter)
      && (!words || user.name.toLowerCase().includes(words) || user.maskedEmail.toLowerCase().includes(words)));
    document.getElementById('users-empty').hidden = users.length > 0;
    document.getElementById('users-wrap').hidden = users.length === 0;
    for (const chip of document.querySelectorAll('#users-chips [data-user-filter]')) {
      let badge = chip.querySelector('.pp-chip-count');
      if (!badge) {
        badge = PP.el('span', 'pp-chip-count');
        chip.appendChild(badge);
      }
      const filter = chip.dataset.userFilter;
      badge.textContent = String(users.filter((user) => filter === 'all' || user.status === filter).length);
    }
    const body = document.getElementById('users-rows');
    if (shown.length === 0) {
      const tr = PP.el('tr');
      const td = cell('No user matches.', 'pp-muted text-center py-3');
      td.colSpan = 6;
      tr.appendChild(td);
      body.replaceChildren(tr);
      return;
    }
    body.replaceChildren(...shown.map((user) => {
      const tr = PP.el('tr');
      const who = cell(null);
      const wrap = PP.el('div', 'd-flex align-items-center gap-2');
      wrap.appendChild(PP.el('span', 'pp-avatar', (user.name || '?').trim().charAt(0).toUpperCase()));
      const names = PP.el('div', 'min-w-0');
      names.append(PP.el('div', 'fw-semibold', user.name), PP.el('small', 'pp-muted', user.maskedEmail));
      wrap.appendChild(names);
      who.appendChild(wrap);
      const role = cell(null);
      role.appendChild(PP.el('span', 'pp-role', user.role === 'SHOPPER' ? 'Shopper' : user.role));
      const last = cell(user.lastActivity ? PP.timeAgo(user.lastActivity) : 'never', 'small');
      if (user.lastActivity) {
        last.title = new Date(user.lastActivity).toLocaleString('en-GB');
      }
      const status = cell(null);
      const info = STATUS[user.status] || STATUS.NO_ACTIVITY;
      status.appendChild(PP.el('span', 'pp-pill ' + info.css, info.label));
      tr.append(who, role, last, cell(String(user.pricesSent), 'text-end fw-semibold'),
        cell(String(user.watching), 'text-end'), status);
      return tr;
    }));
  }

  async function loadUsers() {
    try {
      users = await PP.api('/admin/extension-users');
    } catch (error) {
      const empty = document.getElementById('users-empty');
      empty.textContent = error.status === 404
        ? 'This server was started from an older build without the extension users list. Stop it and start it again '
          + 'from the latest code (for example: cd server, then mvn spring-boot:run) to see this table.'
        : 'Extension users could not load: ' + error.message;
      empty.hidden = false;
      document.getElementById('users-wrap').hidden = true;
      return;
    }
    renderUsers();
  }

  for (const chip of document.querySelectorAll('#users-chips [data-user-filter]')) {
    chip.addEventListener('click', () => {
      userFilter = chip.dataset.userFilter;
      for (const other of document.querySelectorAll('#users-chips [data-user-filter]')) {
        other.setAttribute('aria-pressed', String(other === chip));
      }
      renderUsers();
    });
  }
  usersSearch.addEventListener('input', renderUsers);

  // ---------- flagged prices ----------

  async function loadFlagged() {
    let rows;
    try {
      rows = await PP.api('/admin/flagged');
    } catch (error) {
      PP.showAlert(pageAlert, error.message);
      return;
    }
    document.getElementById('flagged-count').textContent = String(rows.length);
    document.getElementById('flagged-empty').hidden = rows.length > 0;
    document.getElementById('flagged-table').hidden = rows.length === 0;
    const body = document.getElementById('flagged-rows');
    body.replaceChildren();
    for (const row of rows) {
      const tr = PP.el('tr');
      const product = cell(null);
      product.appendChild(PP.el('div', 'fw-semibold', row.productTitle));
      product.appendChild(PP.el('small', 'pp-muted', row.storeName));
      tr.appendChild(product);
      tr.appendChild(cell(row.submittedBy));
      tr.appendChild(cell(PP.rupees(row.price), 'fw-bold'));
      tr.appendChild(cell(PP.rupees(row.lastKnownPrice)));
      tr.appendChild(cell(PP.timeAgo(row.observedAt), 'small'));
      const actions = cell(null);
      const buttons = PP.el('div', 'd-flex gap-2');
      buttons.appendChild(decisionButton(row, 'APPROVE', 'Approve', 'btn-pp'));
      buttons.appendChild(decisionButton(row, 'REJECT', 'Reject', 'btn-quiet-danger'));
      actions.appendChild(buttons);
      tr.appendChild(actions);
      body.appendChild(tr);
    }
  }

  function decisionButton(row, decision, label, style) {
    const button = PP.el('button', 'btn btn-sm ' + style, label);
    button.type = 'button';
    button.setAttribute('aria-label', label + ' price ' + PP.rupees(row.price) + ' for ' + row.productTitle);
    button.addEventListener('click', async () => {
      PP.busy(button, true);
      try {
        await PP.api('/admin/observations/' + encodeURIComponent(row.id), { method: 'PUT', body: { decision: decision } });
        PP.toast(PP.rupees(row.price) + ' for ' + row.productTitle + '.', 'success',
          decision === 'APPROVE' ? 'Price approved' : 'Price rejected');
        await Promise.all([loadFlagged(), loadSummary(), loadOverview()]);
      } catch (error) {
        PP.busy(button, false);
        PP.toast(error.message, 'danger', 'Not saved');
      }
    });
    return button;
  }

  // ---------- stores ----------

  async function loadStores() {
    let stores;
    try {
      stores = await PP.api('/admin/stores');
    } catch (error) {
      PP.showAlert(pageAlert, error.message);
      return;
    }
    const list = document.getElementById('store-list');
    list.replaceChildren(...stores.map((store) => {
      const item = PP.el('li', 'pp-store-row' + (store.supported ? '' : ' pp-store-off'));
      item.dataset.domain = store.domain;
      const mark = PP.el('span', 'pp-avatar pp-avatar-store', (store.name || '?').trim().charAt(0).toUpperCase());
      const names = PP.el('div', 'min-w-0 flex-grow-1');
      names.append(PP.el('div', 'fw-semibold', store.name),
        PP.el('small', 'pp-muted', store.domain + ' • ' + store.currency + ' • ' + store.products + ' products'));
      const state = PP.el('span', 'pp-pill ' + (store.supported ? 'pp-pill-good' : 'pp-pill-muted'),
        store.supported ? 'Enabled' : 'Disabled');
      const toggle = PP.el('button', 'btn btn-sm ' + (store.supported ? 'btn-quiet-danger' : 'btn-glass'),
        store.supported ? 'Disable' : 'Enable');
      toggle.type = 'button';
      toggle.setAttribute('aria-label', (store.supported ? 'Disable ' : 'Enable ') + store.name);
      toggle.addEventListener('click', async () => {
        PP.busy(toggle, true);
        try {
          await PP.api('/admin/stores/' + encodeURIComponent(store.id), { method: 'PUT', body: { supported: !store.supported } });
          PP.toast(store.name + (store.supported ? ' is disabled: its prices are refused.' : ' is enabled again.'), 'success',
            'Store updated');
          await Promise.all([loadStores(), loadSummary(), loadOverview()]);
        } catch (error) {
          PP.busy(toggle, false);
          PP.toast(error.message, 'danger', 'Not saved');
        }
      });
      item.append(mark, names, state);
      if (store.supported) {
        item.append(findProductsButton(store));
      }
      item.append(toggle);
      return item;
    }));
  }

  // Reads up to 20 more products of one shop now (normally done when the shop is first seen).
  function findProductsButton(store) {
    const button = PP.el('button', 'btn btn-sm btn-glass', 'Find products');
    button.type = 'button';
    button.setAttribute('aria-label', 'Find products of ' + store.name);
    button.addEventListener('click', async () => {
      PP.busy(button, true);
      try {
        const result = await PP.api('/admin/stores/' + encodeURIComponent(store.id) + '/discover', { method: 'POST' });
        const saved = result.productsRecorded;
        PP.toast(saved > 0 ? saved + ' product price(s) saved from ' + result.pagesRead + ' page(s).'
          : (result.message || 'No readable product pages were found.'), saved > 0 ? 'success' : 'info', store.name);
        await Promise.all([loadStores(), loadSummary(), loadOverview()]);
      } catch (error) {
        PP.busy(button, false);
        PP.toast(error.message, 'danger', 'Not finished');
      }
    });
    return button;
  }

  // Runs the automatic price tracker now instead of waiting for the next 6-hour run.
  document.getElementById('btn-track').addEventListener('click', async (event) => {
    const button = event.currentTarget;
    PP.busy(button, true);
    try {
      const run = await PP.api('/admin/tracker/run', { method: 'POST' });
      if (run.started) {
        PP.toast(run.pagesChecked + ' page(s) read: ' + run.pricesRecorded + ' new price(s), ' + run.unchanged + ' unchanged, ' +
          run.pricesFlagged + ' held for review, ' + (run.notReadable + run.failed) + ' not readable.', 'success', 'Price check finished');
        await Promise.all([loadFlagged(), loadStores(), loadSummary(), loadOverview()]);
      } else {
        PP.toast('A price check is already running. Try again in a few minutes.', 'info', 'Price check');
      }
    } catch (error) {
      PP.toast(error.message, 'danger', 'Not finished');
    }
    PP.busy(button, false);
  });

  // The shop the admin tried to add twice: bring its row into view and mark it for a moment.
  function showExistingStore(input) {
    const domain = input.toLowerCase().replace(/^https?:\/\//, '').replace(/^www\./, '').split('/')[0];
    const row = [...document.querySelectorAll('#store-list [data-domain]')].find((item) => item.dataset.domain === domain);
    if (!row) {
      return false;
    }
    row.scrollIntoView({ block: 'center', behavior: reduceMotion ? 'auto' : 'smooth' });
    row.classList.add('pp-store-found');
    setTimeout(() => row.classList.remove('pp-store-found'), 4000);
    return true;
  }

  document.getElementById('form-store').addEventListener('submit', async (event) => {
    event.preventDefault();
    const form = event.target;
    const name = document.getElementById('store-name').value.trim();
    const domain = document.getElementById('store-domain').value.trim();
    const currency = document.getElementById('store-currency').value.trim();
    if (!name || !domain) {
      PP.toast('Enter the store name and its domain.', 'warning', 'Store');
      return;
    }
    const button = form.querySelector('button[type="submit"]');
    PP.busy(button, true);
    try {
      const added = await PP.api('/admin/stores', { method: 'POST', body: { name: name, domain: domain, currency: currency } });
      PP.toast(added.name + ' (' + added.domain + ')', 'success', 'Store added');
      form.reset();
      document.getElementById('store-currency').value = 'PKR';
      await Promise.all([loadStores(), loadSummary(), loadOverview()]);
    } catch (error) {
      if (error.status === 409 && showExistingStore(domain)) {
        PP.toast('This shop is already in the list below. Shops are also added when a shopper first uses them.', 'info', 'Already supported');
      } else {
        PP.toast(error.message, 'danger', 'Not added');
      }
    }
    PP.busy(button, false);
  });

  // ---------- summary ----------

  async function loadSummary() {
    let summary;
    try {
      summary = await PP.api('/admin/summary');
    } catch (error) {
      PP.showAlert(pageAlert, error.message);
      return;
    }
    document.getElementById('summary-totals').textContent =
      summary.shoppers + ' shopper account(s), ' + summary.flaggedWaiting + ' flagged price(s) waiting for review.';
    const body = document.getElementById('summary-rows');
    body.replaceChildren();
    for (const store of summary.stores) {
      const tr = PP.el('tr');
      tr.appendChild(cell(store.name + (store.supported ? '' : ' (disabled)'), 'fw-semibold'));
      tr.appendChild(cell(String(store.products)));
      tr.appendChild(cell(String(store.observations)));
      for (const verdict of ['GENUINE', 'INFLATED_ORIGINAL', 'PRICE_HIKE_BEFORE_SALE', 'PERPETUAL_SALE', 'NOT_ENOUGH_DATA']) {
        tr.appendChild(cell(String(store.verdicts[verdict] || 0)));
      }
      body.appendChild(tr);
    }
  }

  function loadAll() {
    return Promise.all([loadOverview(), loadUsers(), loadFlagged(), loadStores(), loadSummary()]);
  }

  document.getElementById('btn-refresh').addEventListener('click', async (event) => {
    const button = event.currentTarget;
    PP.busy(button, true);
    await loadAll();
    PP.busy(button, false);
    PP.toast('Figures are up to date.', 'info', 'Refreshed');
  });

  loadAll();
})();
