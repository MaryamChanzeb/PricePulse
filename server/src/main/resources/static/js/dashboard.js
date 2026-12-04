// Shopper dashboard (wireframe Screen 2): the full watchlist (FR-33) and the alerts feed (FR-30 to FR-32).
// Two sections on one page, chosen by the address: dashboard.html#watchlist (default) or dashboard.html#alerts,
// so the extension can open either one directly. All text goes in with textContent (titles come from shops).
(function () {
  'use strict';

  const current = PP.requireLogin('SHOPPER');
  if (!current) {
    return;
  }
  PP.setupNavbar(current);
  const pageAlert = document.getElementById('page-alert');
  const SECTIONS = ['watchlist', 'alerts'];
  const SVG = 'http://www.w3.org/2000/svg';

  // ---------- sections (#watchlist / #alerts) ----------

  function sectionFromAddress() {
    const wanted = window.location.hash.replace('#', '');
    return SECTIONS.includes(wanted) ? wanted : 'watchlist';
  }

  function showSection(name) {
    for (const section of SECTIONS) {
      const active = section === name;
      document.getElementById('section-' + section).hidden = !active;
      document.getElementById('tab-' + section).setAttribute('aria-selected', String(active));
      for (const link of document.querySelectorAll('[data-section-link="' + section + '"]')) {
        link.classList.toggle('active', active);
        if (link.tagName === 'A') {
          if (active) {
            link.setAttribute('aria-current', 'page');
          } else {
            link.removeAttribute('aria-current');
          }
        }
      }
    }
    if (name === 'alerts') {
      loadAlerts();
    }
  }

  for (const button of document.querySelectorAll('button[data-section-link]')) {
    button.addEventListener('click', () => {
      window.location.hash = button.getAttribute('data-section-link');
    });
  }
  window.addEventListener('hashchange', () => showSection(sectionFromAddress()));

  // ---------- watchlist cards ----------

  function reachedTarget(item) {
    return item.currentPrice !== null && Number(item.currentPrice) <= Number(item.targetPrice);
  }

  function verdictBlock(item) {
    const box = PP.el('div', 'pp-card-verdict');
    if (item.verdict === 'NOT_ENOUGH_DATA') {
      box.appendChild(PP.el('span', 'pp-verdict pp-verdict-early', 'Early Tracking'));
      box.appendChild(PP.el('small', 'pp-muted d-block mt-1',
        item.priceChecks + ' price check' + (item.priceChecks === 1 ? '' : 's') + ' • '
        + item.daysTracked + ' day' + (item.daysTracked === 1 ? '' : 's') + ' tracked'));
    } else {
      box.appendChild(PP.verdictBadge(item.verdict));
    }
    return box;
  }

  // Small trend line of the last 30 days with the target as a dashed line.
  function sparkline(item) {
    const prices = (item.trend30Days || []).map(Number);
    const width = 260;
    const height = 56;
    const svg = document.createElementNS(SVG, 'svg');
    svg.setAttribute('viewBox', '0 0 ' + width + ' ' + height);
    svg.setAttribute('preserveAspectRatio', 'none');
    svg.setAttribute('class', 'pp-spark');
    svg.setAttribute('role', 'img');
    if (prices.length < 2) {
      svg.setAttribute('aria-label', 'Not enough prices for a trend line yet');
      const text = document.createElementNS(SVG, 'text');
      text.setAttribute('x', String(width / 2));
      text.setAttribute('y', String(height / 2 + 4));
      text.setAttribute('text-anchor', 'middle');
      text.setAttribute('class', 'pp-spark-empty');
      text.textContent = prices.length === 1 ? 'One price so far' : 'No prices in the last 30 days';
      svg.appendChild(text);
      return svg;
    }
    const target = Number(item.targetPrice);
    const low = Math.min(...prices, target);
    const high = Math.max(...prices, target);
    const span = high - low || 1;
    const y = (value) => (height - 6) - ((value - low) / span) * (height - 12);
    const x = (index) => 4 + index * ((width - 8) / (prices.length - 1));

    const targetLine = document.createElementNS(SVG, 'line');
    targetLine.setAttribute('x1', '0');
    targetLine.setAttribute('x2', String(width));
    targetLine.setAttribute('y1', String(y(target)));
    targetLine.setAttribute('y2', String(y(target)));
    targetLine.setAttribute('class', 'pp-spark-target');
    svg.appendChild(targetLine);

    const line = document.createElementNS(SVG, 'polyline');
    line.setAttribute('points', prices.map((price, index) => x(index) + ',' + y(price)).join(' '));
    line.setAttribute('class', 'pp-spark-line');
    svg.appendChild(line);

    const last = document.createElementNS(SVG, 'circle');
    last.setAttribute('cx', String(x(prices.length - 1)));
    last.setAttribute('cy', String(y(prices[prices.length - 1])));
    last.setAttribute('r', '3.5');
    last.setAttribute('class', 'pp-spark-dot');
    svg.appendChild(last);

    const first = prices[0];
    const latest = prices[prices.length - 1];
    const direction = latest < first ? 'down' : latest > first ? 'up' : 'unchanged';
    svg.setAttribute('aria-label', 'Last 30 days: ' + prices.length + ' prices, ' + direction + ' from '
      + PP.rupees(first) + ' to ' + PP.rupees(latest) + '. Dashed line: your target ' + PP.rupees(target) + '.');
    return svg;
  }

  function targetStatus(item) {
    if (item.currentPrice === null) {
      return PP.el('span', 'pp-pill pp-pill-muted', 'No price yet');
    }
    if (reachedTarget(item)) {
      return PP.el('span', 'pp-pill pp-pill-good', 'At or below your target');
    }
    const gap = Number(item.currentPrice) - Number(item.targetPrice);
    const gapPct = Math.round((gap / Number(item.currentPrice)) * 100);
    return PP.el('span', 'pp-pill pp-pill-wait', PP.rupees(gap) + ' to go (' + gapPct + '%)');
  }

  function editTargetForm(item, onSaved, onCancel) {
    const form = PP.el('form', 'pp-edit-target d-flex flex-wrap gap-2 align-items-center');
    form.noValidate = true;
    const id = 'target-' + item.id;
    const label = PP.el('label', 'small fw-semibold w-100', 'New target price (Rs)');
    label.htmlFor = id;
    const input = PP.el('input', 'form-control form-control-sm');
    input.id = id;
    input.type = 'number';
    input.min = '1';
    input.step = '1';
    input.inputMode = 'numeric';
    input.value = String(Math.round(Number(item.targetPrice)));
    const save = PP.el('button', 'btn btn-sm btn-pp', 'Save');
    save.type = 'submit';
    const cancel = PP.el('button', 'btn btn-sm btn-link', 'Cancel');
    cancel.type = 'button';
    cancel.addEventListener('click', onCancel);
    const error = PP.el('div', 'small text-danger w-100');
    error.setAttribute('role', 'alert');
    form.append(label, input, save, cancel, error);
    form.addEventListener('submit', async (event) => {
      event.preventDefault();
      const value = Number(input.value);
      if (!Number.isFinite(value) || value <= 0) {
        error.textContent = 'Enter a price greater than zero.';
        input.focus();
        return;
      }
      save.disabled = true;
      try {
        await PP.api('/watchlist/' + encodeURIComponent(item.id), { method: 'PUT', body: { targetPrice: value } });
        onSaved();
      } catch (failure) {
        save.disabled = false;
        error.textContent = failure.message;
      }
    });
    setTimeout(() => input.focus(), 0);
    return form;
  }

  function card(item) {
    const column = PP.el('div', 'col');
    const box = PP.el('article', 'pp-card pp-watch-card h-100' + (reachedTarget(item) ? ' pp-reached' : ''));
    box.setAttribute('aria-label', item.title);

    // header: picture, title, shop, verdict
    const head = PP.el('div', 'pp-card-head');
    const imageUrl = PP.safeUrl(item.imageUrl);
    if (imageUrl) {
      const image = PP.el('img', 'pp-thumb');
      image.src = imageUrl;
      image.alt = '';
      image.loading = 'lazy';
      head.appendChild(image);
    } else {
      head.appendChild(PP.el('div', 'pp-thumb', 'No image'));
    }
    const names = PP.el('div', 'min-w-0');
    const title = PP.el('a', 'pp-card-title d-block', item.title);
    title.href = 'product.html?id=' + encodeURIComponent(item.productId);
    names.appendChild(title);
    const shop = PP.el('small', 'pp-muted d-block');
    shop.appendChild(document.createTextNode(item.storeName));
    const shopUrl = PP.safeUrl(item.url);
    if (shopUrl) {
      shop.appendChild(document.createTextNode(' • '));
      const link = PP.el('a', 'pp-shop-link text-nowrap', 'Open in shop ↗');
      link.href = shopUrl;
      link.target = '_blank';
      link.rel = 'noopener noreferrer';
      shop.appendChild(link);
    }
    names.appendChild(shop);
    head.append(names, verdictBlock(item));

    // prices: now / target / 30 days
    const prices = PP.el('div', 'row g-2 my-3 pp-price-row');
    const now = PP.el('div', 'col-6 col-sm-3');
    now.appendChild(PP.el('span', 'pp-label', 'Now'));
    now.appendChild(PP.el('span', 'pp-price-now', PP.rupees(item.currentPrice)));
    const target = PP.el('div', 'col-6 col-sm-3');
    target.appendChild(PP.el('span', 'pp-label', 'Your target'));
    target.appendChild(PP.el('span', 'pp-price', PP.rupees(item.targetPrice)));
    const lowest = PP.el('div', 'col-6 col-sm-3');
    lowest.appendChild(PP.el('span', 'pp-label', '30-day lowest'));
    lowest.appendChild(PP.el('span', 'pp-price', PP.rupees(item.lowest30Days)));
    const highest = PP.el('div', 'col-6 col-sm-3');
    highest.appendChild(PP.el('span', 'pp-label', '30-day highest'));
    highest.appendChild(PP.el('span', 'pp-price', PP.rupees(item.highest30Days)));
    prices.append(now, target, lowest, highest);

    const status = PP.el('div', 'd-flex flex-wrap gap-2 align-items-center mb-2');
    status.appendChild(targetStatus(item));
    status.appendChild(PP.el('small', 'pp-muted', item.alertArmed
      ? 'Alert on: you will be told when it reaches the target'
      : 'Alert sent: on again when the price goes back above the target'));

    const trend = PP.el('div', 'pp-spark-box');
    trend.appendChild(sparkline(item));

    // actions
    const actions = PP.el('div', 'd-flex flex-wrap gap-2 mt-3 pp-card-actions');
    const edit = PP.el('button', 'btn btn-sm btn-outline-pp', 'Edit target');
    edit.type = 'button';
    edit.setAttribute('aria-label', 'Edit the target price of ' + item.title);
    const details = PP.el('a', 'btn btn-sm btn-outline-pp', 'Price history');
    details.href = 'product.html?id=' + encodeURIComponent(item.productId);
    const remove = PP.el('button', 'btn btn-sm btn-outline-danger ms-auto', 'Remove');
    remove.type = 'button';
    remove.setAttribute('aria-label', 'Remove ' + item.title + ' from your watchlist');
    actions.append(edit, details, remove);

    const editArea = PP.el('div', 'mt-2');
    edit.addEventListener('click', () => {
      if (editArea.firstChild) {
        editArea.replaceChildren();
        edit.focus();
        return;
      }
      editArea.appendChild(editTargetForm(item, () => {
        PP.showAlert(pageAlert, 'New target for ' + item.title + ': '
          + PP.rupees(Number(editArea.querySelector('input').value)) + '. The alert is on again.', 'success');
        loadWatchlist();
      }, () => {
        editArea.replaceChildren();
        edit.focus();
      }));
    });

    remove.addEventListener('click', async () => {
      if (!window.confirm('Remove "' + item.title + '" from your watchlist?')) {
        return;
      }
      remove.disabled = true;
      try {
        await PP.api('/watchlist/' + encodeURIComponent(item.id), { method: 'DELETE' });
        await loadWatchlist();
      } catch (error) {
        remove.disabled = false;
        PP.showAlert(pageAlert, error.message);
      }
    });

    box.append(head, prices, status, trend, actions, editArea);
    column.appendChild(box);
    return column;
  }

  async function loadWatchlist() {
    const list = document.getElementById('watchlist');
    let items;
    try {
      items = await PP.api('/watchlist');
    } catch (error) {
      document.getElementById('watchlist-loading').hidden = true;
      PP.showAlert(pageAlert, error.message);
      return;
    }
    document.getElementById('watchlist-loading').hidden = true;
    document.getElementById('stat-watching').textContent = String(items.length);
    document.getElementById('stat-reached').textContent = String(items.filter(reachedTarget).length);
    document.getElementById('stat-early').textContent =
      String(items.filter((item) => item.verdict === 'NOT_ENOUGH_DATA').length);
    document.getElementById('watchlist-empty').hidden = items.length > 0;
    // products at or below the target first, then the order they were added
    const sorted = items.slice().sort((a, b) => Number(reachedTarget(b)) - Number(reachedTarget(a)));
    list.replaceChildren(...sorted.map(card));
  }

  // ---------- alerts feed ----------

  function alertRow(notification) {
    const row = PP.el('li', 'pp-alert-row' + (notification.read ? '' : ' unread'));
    const dot = PP.el('span', 'pp-alert-dot');
    dot.setAttribute('aria-hidden', 'true');
    const body = PP.el('div', 'flex-grow-1 min-w-0');
    if (!notification.read) {
      body.appendChild(PP.el('span', 'visually-hidden', 'Unread: '));
    }
    body.appendChild(PP.el('div', 'pp-alert-text', notification.message));
    const meta = PP.el('small', 'pp-muted');
    meta.appendChild(document.createTextNode(PP.timeAgo(notification.createdAt) + ' • '));
    const link = PP.el('a', null, notification.productTitle || 'View product');
    link.href = 'product.html?id=' + encodeURIComponent(notification.productId);
    meta.appendChild(link);
    body.appendChild(meta);
    row.append(dot, body);
    if (!notification.read) {
      const button = PP.el('button', 'btn btn-sm btn-outline-pp flex-shrink-0', 'Mark as read');
      button.type = 'button';
      button.addEventListener('click', async () => {
        button.disabled = true;
        try {
          await PP.api('/notifications/' + encodeURIComponent(notification.id) + '/read', { method: 'PUT' });
          await loadAlerts();
        } catch (error) {
          button.disabled = false;
          PP.showAlert(pageAlert, error.message);
        }
      });
      row.appendChild(button);
    }
    return row;
  }

  async function loadAlerts() {
    let notifications;
    try {
      notifications = await PP.api('/notifications');
    } catch (error) {
      document.getElementById('alerts-loading').hidden = true;
      PP.showAlert(pageAlert, error.message);
      return;
    }
    document.getElementById('alerts-loading').hidden = true;
    document.getElementById('alerts-empty').hidden = notifications.length > 0;
    const unread = notifications.filter((notification) => !notification.read).length;
    document.getElementById('btn-read-all').hidden = unread === 0;
    PPNotifications.setCount(unread);
    document.getElementById('alerts-list').replaceChildren(...notifications.map(alertRow));
  }

  document.getElementById('btn-read-all').addEventListener('click', async (event) => {
    const button = event.currentTarget;
    button.disabled = true;
    try {
      await PP.api('/notifications/read-all', { method: 'PUT' });
      await loadAlerts();
    } catch (error) {
      PP.showAlert(pageAlert, error.message);
    }
    button.disabled = false;
  });

  // unread number on the Alerts tab and in the summary tile
  PPNotifications.onCount((count) => {
    const badge = document.getElementById('tab-alerts-count');
    badge.textContent = String(count);
    badge.hidden = count === 0;
    document.getElementById('stat-unread').textContent = String(count);
  });

  showSection(sectionFromAddress());
  loadWatchlist();
  // A new live alert means a price changed: refresh the cards (and the feed when it is open).
  PPNotifications.start(() => {
    loadWatchlist();
    if (sectionFromAddress() === 'alerts') {
      loadAlerts();
    }
  });
})();
