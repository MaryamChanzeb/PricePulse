// Admin portal: sidebar with three views - Dashboard (KPI cards, 14-day activity, top products and stores,
// moderation), Extension users (usage time, last activity, products viewed) and Flagged prices (FR-36, FR-37).
// The fourth view, Sample store, is in admin-sample-store.js.
// All text from the server goes in with textContent.
(function () {
  'use strict';

  // Only an admin login opens this page; a shopper is asked for one, and the server also answers 403 (FR-06).
  const current = PP.requireLogin('ADMIN');
  if (!current) {
    return;
  }
  PP.setupNavbar(current);
  const pageAlert = document.getElementById('page-alert');
  const reduceMotion = window.matchMedia('(prefers-reduced-motion: reduce)').matches;
  let animated = false; // bars and numbers grow on the first load only, not on every refresh
  const still = () => reduceMotion || animated;
  const SVG = 'http://www.w3.org/2000/svg';
  document.getElementById('side-avatar').textContent = (current.user.name || 'A').trim().charAt(0).toUpperCase();

  // ---------- formatting ----------

  function number(value) {
    return Number(value || 0).toLocaleString('en-PK');
  }

  // 9300 -> "2h 35m"; 2700 -> "45m"; 40 -> "<1m"; null -> "Not tracked"
  function duration(seconds) {
    if (seconds === null || seconds === undefined) {
      return 'Not tracked';
    }
    const minutes = Math.floor(Number(seconds) / 60);
    if (seconds > 0 && minutes === 0) {
      return '<1m';
    }
    const days = Math.floor(minutes / 1440);
    const hours = Math.floor((minutes % 1440) / 60);
    const rest = minutes % 60;
    if (days > 0) {
      return days + 'd ' + hours + 'h';
    }
    if (hours > 0) {
      return rest > 0 ? hours + 'h ' + rest + 'm' : hours + 'h';
    }
    return rest + 'm';
  }

  // "12 mins ago", "2 hours ago", "3 days ago"
  function relative(iso) {
    if (!iso) {
      return 'Never';
    }
    const minutes = Math.round((Date.now() - new Date(iso).getTime()) / 60000);
    if (minutes < 1) { return 'Just now'; }
    if (minutes < 60) { return minutes + (minutes === 1 ? ' min ago' : ' mins ago'); }
    const hours = Math.round(minutes / 60);
    if (hours < 24) { return hours + (hours === 1 ? ' hour ago' : ' hours ago'); }
    const days = Math.round(hours / 24);
    if (days < 31) { return days + (days === 1 ? ' day ago' : ' days ago'); }
    const months = Math.round(days / 30);
    return months + (months === 1 ? ' month ago' : ' months ago');
  }

  // "Today, 4:15 PM", "Yesterday, 9:02 AM", "5 Dec, 4:15 PM", "5 Dec 2025"
  function exact(iso) {
    if (!iso) {
      return '';
    }
    const date = new Date(iso);
    const time = date.toLocaleTimeString('en-US', { hour: 'numeric', minute: '2-digit' });
    const today = new Date();
    const yesterday = new Date(today);
    yesterday.setDate(today.getDate() - 1);
    if (date.toDateString() === today.toDateString()) { return 'Today, ' + time; }
    if (date.toDateString() === yesterday.toDateString()) { return 'Yesterday, ' + time; }
    if (date.getFullYear() === today.getFullYear()) {
      return date.toLocaleDateString('en-GB', { day: 'numeric', month: 'short' }) + ', ' + time;
    }
    return date.toLocaleDateString('en-GB', { day: 'numeric', month: 'short', year: 'numeric' });
  }

  function icon(markup) {
    const svg = document.createElementNS(SVG, 'svg');
    svg.setAttribute('viewBox', '0 0 24 24');
    svg.setAttribute('aria-hidden', 'true');
    svg.innerHTML = markup; // fixed markup from this file only
    return svg;
  }

  function countUp(element, value, format) {
    const target = Number(value) || 0;
    const show = format || number;
    if (still() || target === 0) {
      element.textContent = show(target);
      return;
    }
    const start = performance.now();
    const step = (now) => {
      const progress = Math.min(1, (now - start) / 700);
      element.textContent = show(Math.round(target * (1 - Math.pow(1 - progress, 3))));
      if (progress < 1) {
        requestAnimationFrame(step);
      }
    };
    requestAnimationFrame(step);
  }

  // ---------- sidebar and views ----------

  const shell = document.getElementById('shell');
  const side = document.getElementById('side');
  const backdrop = document.getElementById('side-backdrop');
  const openButton = document.getElementById('side-open');
  const collapseButton = document.getElementById('side-collapse');
  const SMALL_KEY = 'pricepulse.admin.sidebarSmall';
  const VIEWS = {
    overview: { title: 'Dashboard', kicker: 'Overview' },
    users: { title: 'Extension users', kicker: 'Chrome extension' },
    flagged: { title: 'Flagged price observations', kicker: 'Moderation (>60%)' },
    samplestore: { title: 'Sample store', kicker: 'Live presentation' }
  };

  function setSmall(small) {
    shell.classList.toggle('pp-side-small', small);
    collapseButton.setAttribute('aria-expanded', String(!small));
    collapseButton.setAttribute('aria-label', small ? 'Expand sidebar' : 'Collapse sidebar');
    localStorage.setItem(SMALL_KEY, small ? '1' : '0');
  }
  setSmall(localStorage.getItem(SMALL_KEY) === '1');
  collapseButton.addEventListener('click', () => setSmall(!shell.classList.contains('pp-side-small')));

  function setDrawer(open) {
    shell.classList.toggle('side-open', open);
    backdrop.hidden = !open;
    openButton.setAttribute('aria-expanded', String(open));
    if (open) {
      side.querySelector('.pp-side-link.active, .pp-side-link').focus();
    }
  }
  openButton.addEventListener('click', () => setDrawer(true));
  backdrop.addEventListener('click', () => setDrawer(false));
  document.addEventListener('keydown', (event) => {
    if (event.key === 'Escape' && shell.classList.contains('side-open')) {
      setDrawer(false);
      openButton.focus();
    }
  });

  function showView(name) {
    const view = VIEWS[name] ? name : 'overview';
    for (const section of document.querySelectorAll('[data-view]')) {
      section.hidden = section.dataset.view !== view;
    }
    for (const link of document.querySelectorAll('.pp-side-link[data-view-link]')) {
      const active = link.dataset.viewLink === view;
      link.classList.toggle('active', active);
      if (active) {
        link.setAttribute('aria-current', 'page');
      } else {
        link.removeAttribute('aria-current');
      }
    }
    document.getElementById('view-title').textContent = VIEWS[view].title;
    document.getElementById('view-kicker').textContent = VIEWS[view].kicker;
    document.title = VIEWS[view].title + ' - Price Pulse Admin';
    setDrawer(false);
    window.scrollTo(0, 0);
  }
  window.addEventListener('hashchange', () => showView(location.hash.slice(1)));
  showView(location.hash.slice(1));

  function setFlaggedBadge(count) {
    const badge = document.getElementById('nav-flagged-count');
    badge.textContent = String(count);
    badge.hidden = count === 0;
    badge.closest('.pp-side-link').classList.toggle('has-count', count > 0);
  }

  // ---------- tooltip (charts) ----------

  const tip = document.getElementById('chart-tip');
  function showTip(target, strong, text) {
    tip.replaceChildren(PP.el('strong', null, strong), document.createTextNode(text));
    const box = target.getBoundingClientRect();
    tip.style.left = (box.left + box.width / 2) + 'px';
    tip.style.top = box.top + 'px';
    tip.hidden = false;
  }
  function hideTip() {
    tip.hidden = true;
  }
  window.addEventListener('scroll', hideTip, { passive: true });

  // ---------- dashboard ----------

  const ICONS = {
    users: '<path d="M16 21v-2a4 4 0 0 0-4-4H6a4 4 0 0 0-4 4v2"/><circle cx="9" cy="7" r="4"/><path d="M22 21v-2a4 4 0 0 0-3-3.87"/><path d="M16 3.13a4 4 0 0 1 0 7.75"/>',
    active: '<path d="M22 12h-4l-3 9L9 3l-3 9H2"/>',
    products: '<path d="M20.59 13.41 13.42 20.58a2 2 0 0 1-2.83 0L2 12V2h10l8.59 8.59a2 2 0 0 1 0 2.82z"/><path d="M7 7h.01"/>',
    time: '<circle cx="12" cy="12" r="9"/><path d="M12 7v5l3 2"/>',
    flag: '<path d="M12 22s8-4 8-10V5l-8-3-8 3v7c0 6 8 10 8 10z"/><path d="M12 8v4"/><path d="M12 16h.01"/>'
  };
  let dashboard = null;
  let measure = 'productsViewed';

  function statCard(options) {
    const card = PP.el(options.href ? 'a' : 'article', 'pp-stat-card' + (options.alert ? ' is-alert' : ''));
    if (options.href) {
      card.href = options.href;
    }
    const top = PP.el('div', 'pp-stat-top');
    const badge = PP.el('span', 'pp-stat-icon');
    badge.appendChild(icon(options.icon));
    top.append(PP.el('span', 'pp-stat-label', options.label), badge);
    const value = PP.el('span', 'pp-stat-num', '0');
    const foot = PP.el('span', 'pp-stat-foot');
    if (options.live !== undefined) {
      foot.appendChild(PP.el('span', 'pp-live' + (options.live ? '' : ' off')));
    }
    foot.appendChild(document.createTextNode(options.note));
    card.append(top, value, foot);
    if (options.text) {
      value.textContent = options.text;
    } else {
      countUp(value, options.value, options.format);
    }
    return card;
  }

  function renderKpis(data) {
    const k = data.kpis;
    document.getElementById('kpis').replaceChildren(
      statCard({ label: 'Extension users', icon: ICONS.users, value: k.extensionUsers, note: 'registered shoppers' }),
      statCard({ label: 'Active today', icon: ICONS.active, value: k.activeToday, live: k.onlineNow > 0,
        note: data.usageTracked ? number(k.onlineNow) + ' online now' : 'sent a price today' }),
      statCard({ label: 'Products viewed', icon: ICONS.products, value: k.productsViewed, note: 'different products recorded' }),
      statCard({ label: 'Usage time', icon: ICONS.time, text: data.usageTracked ? duration(k.totalUsageSeconds) : 'Not tracked',
        note: data.usageTracked ? 'all users, all time' : 'run migrate-telemetry.sql' }),
      statCard({ label: 'Flagged (>60%)', icon: ICONS.flag, value: k.flaggedWaiting, alert: k.flaggedWaiting > 0,
        href: '#flagged', note: k.flaggedWaiting ? 'waiting for your decision' : 'nothing to review' }));
    document.getElementById('usage-note').hidden = data.usageTracked;
    setFlaggedBadge(k.flaggedWaiting);
  }

  const MEASURES = {
    productsViewed: { sub: 'Different products the extension recorded each day', name: 'products', format: number },
    activeUsers: { sub: 'Shoppers who used the extension each day', name: 'users', format: number },
    usageSeconds: { sub: 'Active extension time of all shoppers each day', name: 'usage', format: duration }
  };

  function niceMax(value) {
    if (value <= 4) {
      return 4;
    }
    const power = Math.pow(10, Math.floor(Math.log10(value)));
    for (const step of [1, 2, 2.5, 5, 10]) {
      if (step * power >= value) {
        return step * power;
      }
    }
    return 10 * power;
  }

  function renderTrend() {
    const info = MEASURES[measure];
    const days = dashboard.activity;
    document.getElementById('trend-sub').textContent = info.sub +
      (measure === 'usageSeconds' && !dashboard.usageTracked ? ' (not tracked yet)' : '');
    const chart = document.getElementById('trend-chart');
    const values = days.map((day) => Number(day[measure]) || 0);
    let max = Math.max(...values, 0);
    if (measure === 'usageSeconds') {
      max = Math.max(3600, Math.ceil(max / 3600) * 3600); // whole hours
    } else {
      max = niceMax(max);
    }
    const axis = PP.el('div', 'pp-bars-axis');
    axis.setAttribute('aria-hidden', 'true');
    axis.append(PP.el('span', null, info.format(max)), PP.el('span', null, info.format(max / 2)), PP.el('span', null, '0'));
    const plot = PP.el('div', 'pp-bars-plot');
    const todayText = new Date().toDateString();
    days.forEach((day, index) => {
      const date = new Date(day.day + 'T00:00:00');
      const label = date.toLocaleDateString('en-GB', { day: 'numeric', month: 'short' });
      const bar = PP.el('div', 'pp-bar' + (date.toDateString() === todayText ? ' is-today' : ''));
      bar.tabIndex = 0;
      bar.setAttribute('role', 'img');
      bar.setAttribute('aria-label', label + ': ' + info.format(values[index]) + ' ' + info.name);
      const fill = PP.el('span', 'pp-bar-fill');
      fill.style.height = still() ? (values[index] / max * 100) + '%' : '0%';
      bar.appendChild(fill);
      if (index % 2 === (days.length - 1) % 2) { // label every other day, always today
        bar.appendChild(PP.el('span', 'pp-bar-x', date.toDateString() === todayText ? 'Today' : label));
      }
      const tipText = info.name === 'usage' ? ' active time' : ' ' + info.name;
      const show = () => showTip(bar, info.format(values[index]), tipText + ' · ' + date.toLocaleDateString('en-GB', { weekday: 'short', day: 'numeric', month: 'short' }));
      bar.addEventListener('pointerenter', show);
      bar.addEventListener('focus', show);
      bar.addEventListener('pointerleave', hideTip);
      bar.addEventListener('blur', hideTip);
      plot.appendChild(bar);
      if (!still()) {
        requestAnimationFrame(() => requestAnimationFrame(() => { fill.style.height = (values[index] / max * 100) + '%'; }));
      }
    });
    chart.replaceChildren(axis, plot);

    const table = document.getElementById('trend-table');
    const head = PP.el('thead');
    const headRow = PP.el('tr');
    for (const title of ['Day', 'Products', 'Users', 'Usage']) {
      const th = PP.el('th', null, title);
      th.scope = 'col';
      headRow.appendChild(th);
    }
    head.appendChild(headRow);
    const body = PP.el('tbody');
    for (const day of days) {
      const tr = PP.el('tr');
      tr.append(PP.el('td', null, new Date(day.day + 'T00:00:00').toLocaleDateString('en-GB', { day: 'numeric', month: 'short' })),
        PP.el('td', null, number(day.productsViewed)), PP.el('td', null, number(day.activeUsers)),
        PP.el('td', null, dashboard.usageTracked ? duration(day.usageSeconds) : '-'));
      body.appendChild(tr);
    }
    table.replaceChildren(head, body);
  }

  for (const button of document.querySelectorAll('[data-measure]')) {
    button.addEventListener('click', () => {
      measure = button.dataset.measure;
      for (const other of document.querySelectorAll('[data-measure]')) {
        other.setAttribute('aria-selected', String(other === button));
      }
      if (dashboard) {
        renderTrend();
      }
    });
  }

  const MODERATION = [
    { key: 'ACCEPTED', label: 'Accepted', color: '#0D9488' },
    { key: 'FLAGGED', label: 'Waiting for review', color: '#F59E0B' },
    { key: 'REJECTED', label: 'Rejected', color: '#E11D48' }
  ];

  function renderModeration(counts) {
    const total = MODERATION.reduce((sum, part) => sum + (Number(counts[part.key]) || 0), 0);
    const bar = document.getElementById('moderation-bar');
    const legend = document.getElementById('moderation-legend');
    bar.replaceChildren();
    legend.replaceChildren();
    const words = [];
    for (const part of MODERATION) {
      const count = Number(counts[part.key]) || 0;
      const pct = total ? Math.round(count / total * 1000) / 10 : 0;
      words.push(part.label + ' ' + number(count));
      if (count > 0) {
        const piece = PP.el('span');
        piece.style.flexGrow = String(count);
        piece.style.background = part.color;
        bar.appendChild(piece);
      }
      const item = PP.el('li');
      const key = PP.el('span', 'pp-key');
      key.style.background = part.color;
      item.append(key, PP.el('span', null, part.label), PP.el('span', 'pp-legend-value', number(count)),
        PP.el('span', 'pp-legend-pct', pct + '%'));
      legend.appendChild(item);
    }
    bar.setAttribute('aria-label', total ? words.join(', ') : 'No shopper prices yet');
  }

  function renderTop(listId, items, unit) {
    const list = document.getElementById(listId);
    if (!items.length) {
      list.replaceChildren(PP.el('li', 'pp-acard-empty', 'Nothing in the last 30 days yet.'));
      return;
    }
    const max = Math.max(...items.map((item) => item.count), 1);
    list.replaceChildren(...items.map((item) => {
      const row = PP.el('li', 'pp-hbar-row');
      const name = PP.el('span', 'pp-hbar-name', item.name || 'Untitled');
      name.appendChild(PP.el('span', 'pp-hbar-detail', ' · ' + item.detail));
      name.title = (item.name || '') + ' · ' + item.detail;
      const value = PP.el('span', 'pp-hbar-value', number(item.count) + ' ' + unit + ' · ' + number(item.users) +
        (item.users === 1 ? ' user' : ' users'));
      const track = PP.el('span', 'pp-hbar-track');
      const fill = PP.el('span', 'pp-hbar-fill');
      fill.style.width = still() ? (item.count / max * 100) + '%' : '0%';
      track.appendChild(fill);
      if (!still()) {
        requestAnimationFrame(() => requestAnimationFrame(() => { fill.style.width = (item.count / max * 100) + '%'; }));
      }
      row.append(name, value, track);
      return row;
    }));
  }

  async function loadDashboard() {
    try {
      dashboard = await PP.api('/admin/dashboard');
    } catch (error) {
      PP.showAlert(pageAlert, error.status === 404
        ? 'This server was started from an older build. Stop it and start it again from the latest code to see the dashboard.'
        : error.message);
      return;
    }
    renderKpis(dashboard);
    renderTrend();
    renderModeration(dashboard.moderation || {});
    renderTop('top-products', dashboard.topProducts, 'views');
    renderTop('top-stores', dashboard.topStores, 'products');
    setTimeout(() => { animated = true; }, 800);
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
  let sortKey = 'lastActivity';
  const openDetails = new Set();
  const productsCache = new Map();
  const usersSearch = document.getElementById('users-search');
  const usersSort = document.getElementById('users-sort');

  function compareUsers(a, b) {
    if (sortKey === 'name') {
      return (a.name || '').localeCompare(b.name || '');
    }
    if (sortKey === 'lastActivity') {
      return (b.lastActivity ? Date.parse(b.lastActivity) : -1) - (a.lastActivity ? Date.parse(a.lastActivity) : -1);
    }
    return (Number(b[sortKey]) || 0) - (Number(a[sortKey]) || 0);
  }

  function renderUsers() {
    const words = usersSearch.value.trim().toLowerCase();
    const shown = users.filter((user) => (userFilter === 'all' || user.status === userFilter) && (!words
      || (user.name || '').toLowerCase().includes(words) || (user.maskedEmail || '').toLowerCase().includes(words)
      || String(user.id) === words.replace(/^#/, ''))).sort(compareUsers);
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
    for (const button of document.querySelectorAll('.pp-sort-btn')) {
      button.classList.toggle('is-sorted', button.dataset.sort === sortKey);
      button.closest('th').setAttribute('aria-sort', button.dataset.sort === sortKey ? 'descending' : 'none');
    }
    const body = document.getElementById('users-rows');
    if (shown.length === 0) {
      const tr = PP.el('tr');
      const td = PP.el('td', 'pp-muted text-center py-3', 'No user matches.');
      td.colSpan = 7;
      tr.appendChild(td);
      body.replaceChildren(tr);
      return;
    }
    const maxUsage = Math.max(...users.map((user) => Number(user.usageSeconds) || 0), 1);
    const rows = [];
    for (const user of shown) {
      const tr = PP.el('tr');
      const who = PP.el('td');
      const wrap = PP.el('div', 'd-flex align-items-center gap-2');
      wrap.appendChild(PP.el('span', 'pp-avatar', (user.name || '?').trim().charAt(0).toUpperCase()));
      const names = PP.el('div', 'min-w-0');
      const nameLine = PP.el('div', 'fw-semibold', user.name);
      nameLine.appendChild(PP.el('span', 'pp-user-id', '  #' + user.id));
      names.append(nameLine, PP.el('small', 'pp-muted', user.maskedEmail));
      wrap.appendChild(names);
      who.appendChild(wrap);

      const usage = PP.el('td');
      if (user.usageSeconds === null || user.usageSeconds === undefined) {
        const off = PP.el('span', 'pp-usage pp-usage-off', '—');
        off.title = 'Usage time is not set up yet (database/migrate-telemetry.sql)';
        usage.appendChild(off);
      } else {
        usage.appendChild(PP.el('span', 'pp-usage', user.usageSeconds > 0 ? duration(user.usageSeconds) : '0m'));
        const track = PP.el('span', 'pp-usage-bar');
        const fill = PP.el('span');
        fill.style.width = (Number(user.usageSeconds) / maxUsage * 100) + '%';
        track.appendChild(fill);
        usage.appendChild(track);
      }

      const last = PP.el('td');
      last.append(PP.el('span', 'pp-when', relative(user.lastActivity)));
      if (user.lastActivity) {
        last.append(PP.el('span', 'pp-when-exact', exact(user.lastActivity)));
        last.title = new Date(user.lastActivity).toLocaleString('en-GB');
      }

      const viewed = PP.el('td', 'text-end');
      const expand = PP.el('button', 'pp-expand-btn', number(user.productsViewed));
      expand.type = 'button';
      expand.disabled = !user.productsViewed;
      expand.setAttribute('aria-expanded', String(openDetails.has(user.id)));
      expand.setAttribute('aria-label', number(user.productsViewed) + ' products viewed by ' + user.name + '. Show recent products');
      expand.appendChild(icon('<path d="m6 9 6 6 6-6"/>'));
      viewed.appendChild(expand);

      const status = PP.el('td');
      const info = STATUS[user.status] || STATUS.NO_ACTIVITY;
      status.appendChild(PP.el('span', 'pp-pill ' + info.css, info.label));
      tr.append(who, usage, last, viewed, PP.el('td', 'text-end fw-semibold', number(user.pricesSent)),
        PP.el('td', 'text-end', number(user.watching)), status);
      rows.push(tr);

      const detail = PP.el('tr', 'pp-detail-row');
      const detailCell = PP.el('td');
      detailCell.colSpan = 7;
      detail.appendChild(detailCell);
      detail.hidden = !openDetails.has(user.id);
      rows.push(detail);
      if (openDetails.has(user.id)) {
        fillDetail(detailCell, user);
      }
      expand.addEventListener('click', () => {
        const open = !openDetails.has(user.id);
        if (open) {
          openDetails.add(user.id);
          fillDetail(detailCell, user);
        } else {
          openDetails.delete(user.id);
        }
        detail.hidden = !open;
        expand.setAttribute('aria-expanded', String(open));
      });
    }
    body.replaceChildren(...rows);
  }

  async function fillDetail(cell, user) {
    const box = PP.el('div', 'pp-detail');
    box.appendChild(PP.el('p', 'pp-muted small mb-2', 'Loading recent products...'));
    cell.replaceChildren(box);
    let products = productsCache.get(user.id);
    if (!products) {
      try {
        products = await PP.api('/admin/extension-users/' + encodeURIComponent(user.id) + '/products');
        productsCache.set(user.id, products);
      } catch (error) {
        box.replaceChildren(PP.el('p', 'text-danger small mb-0', 'Could not load the products: ' + error.message));
        return;
      }
    }
    const title = PP.el('p', 'small fw-semibold mb-2', 'Recent products of ' + user.name +
      (products.length < user.productsViewed ? ' (latest ' + products.length + ' of ' + number(user.productsViewed) + ')' : ''));
    const list = PP.el('ul', 'pp-detail-list');
    for (const product of products) {
      const item = PP.el('li');
      const left = PP.el('div', 'min-w-0');
      const url = PP.safeUrl(product.url);
      const name = url ? PP.el('a', null, product.title || 'Untitled') : PP.el('span', 'fw-semibold', product.title || 'Untitled');
      if (url) {
        name.href = url;
        name.target = '_blank';
        name.rel = 'noopener noreferrer';
      }
      left.append(name, PP.el('div', 'pp-detail-meta', product.storeName + ' · ' + relative(product.lastSeen) +
        (product.times > 1 ? ' · seen ' + product.times + ' times' : '')));
      item.append(left, PP.el('span', 'fw-bold text-nowrap', PP.rupees(product.lastPrice)));
      list.appendChild(item);
    }
    box.replaceChildren(title, list);
  }

  async function loadUsers() {
    try {
      users = await PP.api('/admin/extension-users');
    } catch (error) {
      const empty = document.getElementById('users-empty');
      empty.textContent = 'Extension users could not load: ' + error.message;
      empty.hidden = false;
      document.getElementById('users-wrap').hidden = true;
      return;
    }
    productsCache.clear();
    document.getElementById('users-usage-note').hidden = !users.some((user) => user.usageSeconds === null);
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
  usersSort.addEventListener('change', () => {
    sortKey = usersSort.value;
    renderUsers();
  });
  for (const button of document.querySelectorAll('.pp-sort-btn')) {
    button.addEventListener('click', () => {
      sortKey = button.dataset.sort;
      usersSort.value = sortKey;
      renderUsers();
    });
  }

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
    document.getElementById('flagged-wrap').hidden = rows.length === 0;
    setFlaggedBadge(rows.length);
    const body = document.getElementById('flagged-rows');
    body.replaceChildren(...rows.map((row) => {
      const tr = PP.el('tr');
      const product = PP.el('td');
      product.append(PP.el('div', 'fw-semibold', row.productTitle), PP.el('small', 'pp-muted', row.storeName));
      const when = PP.el('td', 'small');
      when.append(PP.el('span', 'pp-when', relative(row.observedAt)), PP.el('span', 'pp-when-exact', exact(row.observedAt)));
      const actions = PP.el('td');
      const buttons = PP.el('div', 'd-flex gap-2');
      buttons.append(decisionButton(row, 'APPROVE', 'Approve', 'btn-pp'), decisionButton(row, 'REJECT', 'Reject', 'btn-quiet-danger'));
      actions.appendChild(buttons);
      tr.append(product, PP.el('td', null, row.submittedBy), PP.el('td', 'fw-bold', PP.rupees(row.price)),
        PP.el('td', null, PP.rupees(row.lastKnownPrice)), when, actions);
      return tr;
    }));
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
        await Promise.all([loadFlagged(), loadDashboard()]);
      } catch (error) {
        PP.busy(button, false);
        PP.toast(error.message, 'danger', 'Not saved');
      }
    });
    return button;
  }

  // ---------- top bar actions ----------

  // Runs the automatic price tracker now instead of waiting for the next 6-hour run.
  document.getElementById('btn-track').addEventListener('click', async (event) => {
    const button = event.currentTarget;
    PP.busy(button, true);
    try {
      const run = await PP.api('/admin/tracker/run', { method: 'POST' });
      if (run.started) {
        PP.toast(run.pagesChecked + ' page(s) read: ' + run.pricesRecorded + ' new price(s), ' + run.unchanged + ' unchanged, ' +
          run.pricesFlagged + ' held for review, ' + (run.notReadable + run.failed) + ' not readable.', 'success', 'Price check finished');
        await Promise.all([loadFlagged(), loadDashboard()]);
      } else {
        PP.toast('A price check is already running. Try again in a few minutes.', 'info', 'Price check');
      }
    } catch (error) {
      PP.toast(error.message, 'danger', 'Not finished');
    }
    PP.busy(button, false);
  });

  function loadAll() {
    return Promise.all([loadDashboard(), loadUsers(), loadFlagged()]);
  }

  document.getElementById('btn-refresh').addEventListener('click', async (event) => {
    const button = event.currentTarget;
    PP.busy(button, true);
    await loadAll();
    PP.busy(button, false);
    PP.toast('Figures are up to date.', 'info', 'Refreshed');
  });

  loadAll();
  // Online now / active today stay fresh while the dashboard is open.
  setInterval(() => {
    if (document.visibilityState === 'visible' && !document.querySelector('[data-view="overview"]').hidden) {
      loadDashboard();
    }
  }, 60000);
})();
