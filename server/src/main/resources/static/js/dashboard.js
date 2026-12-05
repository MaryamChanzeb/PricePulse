// Shopper dashboard (wireframe Screen 2): the full watchlist (FR-33), the cross-store Compare search and the
// alerts feed (FR-30 to FR-32). Three sections on one page, chosen by the address: dashboard.html#watchlist
// (default), #compare or #alerts, so the extension can open any of them directly. All text goes in with textContent (titles come from shops).
(function () {
  'use strict';

  const current = PP.requireLogin('SHOPPER');
  if (!current) {
    return;
  }
  PP.setupNavbar(current);
  const pageAlert = document.getElementById('page-alert');
  const SECTIONS = ['watchlist', 'compare', 'alerts'];
  let watchItems = [];
  let compareLoaded = false;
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
    const shown = document.getElementById('section-' + name);
    shown.classList.remove('pp-section-enter');
    void shown.offsetWidth; // restart the short entry animation
    shown.classList.add('pp-section-enter');
    if (name === 'alerts') {
      loadAlerts();
    } else if (name === 'compare' && !compareLoaded) {
      runCompare();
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
    input.style.maxWidth = '140px';
    const save = PP.el('button', 'btn btn-sm btn-pp', 'Save');
    save.type = 'submit';
    const cancel = PP.el('button', 'btn btn-sm btn-link', 'Cancel');
    cancel.type = 'button';
    cancel.addEventListener('click', onCancel);
    const error = PP.el('div', 'small text-danger w-100');
    error.setAttribute('role', 'alert');

    // Quick choices from the current price: presets (-5%, -10%, -20%) and a slider from 50% to 100% of it.
    const extras = PP.el('div', 'w-100');
    const base = item.currentPrice !== null ? Number(item.currentPrice) : null;
    if (base) {
      const presets = PP.el('div', 'pp-presets mb-2');
      presets.setAttribute('role', 'group');
      presets.setAttribute('aria-label', 'Quick targets below the current price');
      const slider = PP.el('input', 'form-range');
      slider.type = 'range';
      slider.min = String(Math.max(1, Math.round(base * 0.5)));
      slider.max = String(Math.round(base));
      slider.step = '1';
      slider.setAttribute('aria-label', 'Target price slider');
      const sliderText = PP.el('small', 'pp-muted d-block');
      const sync = (value, from) => {
        const rounded = Math.round(value);
        if (from !== 'input') { input.value = String(rounded); }
        if (from !== 'slider') { slider.value = String(rounded); }
        const below = Math.round((1 - rounded / base) * 100);
        sliderText.textContent = PP.rupees(rounded) + (below > 0 ? ' — ' + below + '% below today\'s ' + PP.rupees(base)
          : ' — not below today\'s price');
        for (const chip of presets.children) {
          chip.classList.toggle('active', Number(chip.dataset.value) === rounded);
        }
      };
      for (const off of [5, 10, 20]) {
        const chip = PP.el('button', 'pp-preset', '−' + off + '%');
        chip.type = 'button';
        chip.dataset.value = String(Math.round(base * (100 - off) / 100));
        chip.setAttribute('aria-label', 'Target ' + off + ' percent below today: ' + PP.rupees(Number(chip.dataset.value)));
        chip.addEventListener('click', () => sync(Number(chip.dataset.value)));
        presets.appendChild(chip);
      }
      slider.addEventListener('input', () => sync(Number(slider.value), 'slider'));
      input.addEventListener('input', () => {
        if (Number(input.value) > 0) { sync(Number(input.value), 'input'); }
      });
      extras.append(presets, slider, sliderText);
      sync(Number(input.value));
    }
    form.append(label, extras, input, save, cancel, error);
    form.addEventListener('submit', async (event) => {
      event.preventDefault();
      const value = Number(input.value);
      if (!Number.isFinite(value) || value <= 0) {
        error.textContent = 'Enter a price greater than zero.';
        input.focus();
        return;
      }
      PP.busy(save, true);
      try {
        await PP.api('/watchlist/' + encodeURIComponent(item.id), { method: 'PUT', body: { targetPrice: value } });
        onSaved(value);
      } catch (failure) {
        PP.busy(save, false);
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
    const compare = PP.el('button', 'btn btn-sm btn-outline-pp', 'Compare stores');
    compare.type = 'button';
    compare.setAttribute('aria-expanded', 'false');
    const remove = PP.el('button', 'btn btn-sm btn-outline-danger ms-auto', 'Remove');
    remove.type = 'button';
    remove.setAttribute('aria-label', 'Remove ' + item.title + ' from your watchlist');
    actions.append(edit, details, compare, remove);

    const editArea = PP.el('div', 'mt-2');
    edit.addEventListener('click', () => {
      if (editArea.firstChild) {
        editArea.replaceChildren();
        edit.focus();
        return;
      }
      editArea.appendChild(editTargetForm(item, (value) => {
        PP.toast('New target for ' + item.title + ': ' + PP.rupees(value) + '. The alert is on again.', 'success', 'Target saved');
        loadWatchlist();
      }, () => {
        editArea.replaceChildren();
        edit.focus();
      }));
    });

    // Expandable "Compare stores": the same product at other stores, best price highlighted.
    const expand = PP.el('div', 'pp-expand');
    const expandInner = PP.el('div');
    expand.appendChild(expandInner);
    const compareId = 'compare-' + item.id;
    expand.id = compareId;
    compare.setAttribute('aria-controls', compareId);
    compare.addEventListener('click', () => {
      const open = !expand.classList.contains('open');
      expand.classList.toggle('open', open);
      compare.setAttribute('aria-expanded', String(open));
      if (open && !expandInner.firstChild) {
        PPCompare.load(expandInner, { productId: item.productId, title: item.title, storeName: item.storeName,
          price: item.currentPrice, url: item.url });
      }
    });

    remove.addEventListener('click', async () => {
      if (!window.confirm('Remove "' + item.title + '" from your watchlist?')) {
        return;
      }
      PP.busy(remove, true);
      try {
        await PP.api('/watchlist/' + encodeURIComponent(item.id), { method: 'DELETE' });
        PP.toast(item.title + ' is no longer on your watchlist.', 'info', 'Removed');
        await loadWatchlist();
      } catch (error) {
        PP.busy(remove, false);
        PP.showAlert(pageAlert, error.message);
      }
    });

    box.append(head, prices, status, trend, actions, expand, editArea);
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
    watchItems = items;
    document.getElementById('btn-export-watchlist').hidden = items.length === 0;
    document.getElementById('stat-watching').textContent = String(items.length);
    document.getElementById('stat-reached').textContent = String(items.filter(reachedTarget).length);
    document.getElementById('stat-early').textContent =
      String(items.filter((item) => item.verdict === 'NOT_ENOUGH_DATA').length);
    document.getElementById('watchlist-empty').hidden = items.length > 0;
    // products at or below the target first, then the order they were added
    const sorted = items.slice().sort((a, b) => Number(reachedTarget(b)) - Number(reachedTarget(a)));
    list.replaceChildren(...sorted.map(card));
  }

  document.getElementById('btn-export-watchlist').addEventListener('click', () => {
    const rows = [['Product', 'Store', 'Current price (Rs)', 'Target price (Rs)', '30-day lowest (Rs)',
      '30-day highest (Rs)', 'Verdict', 'Price checks', 'Days tracked', 'Alert armed', 'Product page']];
    for (const item of watchItems) {
      rows.push([item.title, item.storeName, item.currentPrice, item.targetPrice, item.lowest30Days,
        item.highest30Days, item.verdict === 'NOT_ENOUGH_DATA' ? 'Early Tracking' : PP.verdictInfo(item.verdict).label,
        item.priceChecks, item.daysTracked, item.alertArmed ? 'yes' : 'no', PP.safeUrl(item.url) || '']);
    }
    PP.downloadCsv('pricepulse-watchlist-' + new Date().toISOString().slice(0, 10) + '.csv', rows);
    PP.toast(watchItems.length + ' products exported.', 'success', 'CSV ready');
  });

  // ---------- compare (search every tracked product) ----------

  const compareForm = document.getElementById('compare-form');
  const compareQuery = document.getElementById('compare-query');
  const compareStore = document.getElementById('compare-store');
  const compareSort = document.getElementById('compare-sort');
  const compareResults = document.getElementById('compare-results');
  const compareSummary = document.getElementById('compare-summary');
  let compareVerdict = '';
  let compareRequest = 0;

  function resultCard(product) {
    const column = PP.el('div', 'col');
    const box = PP.el('article', 'pp-card pp-result-card h-100');
    box.setAttribute('aria-label', product.title);
    const head = PP.el('div', 'd-flex gap-3 align-items-start');
    const imageUrl = PP.safeUrl(product.imageUrl);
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
    const title = PP.el('a', 'pp-card-title d-block', product.title);
    title.href = 'product.html?id=' + encodeURIComponent(product.productId);
    names.appendChild(title);
    names.appendChild(PP.el('small', 'pp-muted d-block', product.storeName + ' • checked ' + PP.timeAgo(product.lastSeen)));
    head.appendChild(names);

    const priceLine = PP.el('div', 'd-flex flex-wrap align-items-baseline justify-content-between gap-2');
    const price = PP.el('div');
    price.appendChild(PP.el('span', 'pp-result-price', PP.rupees(product.latestPrice)));
    if (product.claimedOriginalPrice !== null && Number(product.claimedOriginalPrice) > Number(product.latestPrice)) {
      price.appendChild(PP.el('span', 'pp-strike', PP.rupees(product.claimedOriginalPrice)));
    }
    priceLine.appendChild(price);
    priceLine.appendChild(product.verdict === 'NOT_ENOUGH_DATA'
      ? PP.el('span', 'pp-verdict pp-verdict-early', 'Early Tracking') : PP.verdictBadge(product.verdict));

    const actions = PP.el('div', 'd-flex flex-wrap gap-2 mt-auto');
    const history = PP.el('a', 'btn btn-sm btn-outline-pp', 'Price history');
    history.href = 'product.html?id=' + encodeURIComponent(product.productId);
    const compare = PP.el('button', 'btn btn-sm btn-pp', 'Compare stores');
    compare.type = 'button';
    compare.setAttribute('aria-expanded', 'false');
    actions.append(history, compare);
    const expand = PP.el('div', 'pp-expand');
    const inner = PP.el('div');
    expand.appendChild(inner);
    expand.id = 'result-compare-' + product.productId;
    compare.setAttribute('aria-controls', expand.id);
    compare.addEventListener('click', () => {
      const open = !expand.classList.contains('open');
      expand.classList.toggle('open', open);
      compare.setAttribute('aria-expanded', String(open));
      if (open && !inner.firstChild) {
        PPCompare.load(inner, { productId: product.productId, title: product.title, storeName: product.storeName,
          price: product.latestPrice, url: product.url });
      }
    });
    box.append(head, priceLine, actions, expand);
    column.appendChild(box);
    return column;
  }

  async function runCompare() {
    compareLoaded = true;
    const request = ++compareRequest; // only the newest answer is shown
    const params = new URLSearchParams();
    if (compareQuery.value.trim()) { params.set('q', compareQuery.value.trim()); }
    if (compareStore.value) { params.set('store', compareStore.value); }
    if (compareVerdict) { params.set('verdict', compareVerdict); }
    params.set('sort', compareSort.value);
    compareSummary.textContent = 'Searching…';
    compareResults.replaceChildren(...[1, 2, 3].map(() => {
      const column = PP.el('div', 'col');
      column.appendChild(PP.el('div', 'pp-skeleton'));
      return column;
    }));
    let products;
    try {
      products = await PP.api('/products/search?' + params.toString());
    } catch (error) {
      if (request === compareRequest) {
        compareResults.replaceChildren();
        compareSummary.textContent = error.message;
      }
      return;
    }
    if (request !== compareRequest) {
      return;
    }
    if (!compareStore.value) {
      // fill the store list from what exists (keeps the chosen store)
      const stores = [...new Set(products.map((product) => product.storeName))].sort();
      const known = [...compareStore.options].map((option) => option.value);
      for (const store of stores) {
        if (!known.includes(store)) {
          const option = PP.el('option', null, store);
          option.value = store;
          compareStore.appendChild(option);
        }
      }
    }
    compareSummary.textContent = products.length === 0
      ? 'No tracked product matches. Open the product page with the extension once and it is tracked from then on.'
      : products.length + ' product' + (products.length === 1 ? '' : 's') + ' found.';
    compareResults.replaceChildren(...products.map(resultCard));
  }

  compareForm.addEventListener('submit', (event) => {
    event.preventDefault();
    runCompare();
  });
  compareStore.addEventListener('change', runCompare);
  compareSort.addEventListener('change', runCompare);
  for (const chip of document.querySelectorAll('#compare-chips [data-verdict]')) {
    chip.addEventListener('click', () => {
      compareVerdict = chip.getAttribute('data-verdict');
      for (const other of document.querySelectorAll('#compare-chips [data-verdict]')) {
        other.setAttribute('aria-pressed', String(other === chip));
      }
      runCompare();
    });
  }

  // Hero quick check: words or a page address go to the Compare section.
  document.getElementById('hero-search').addEventListener('submit', (event) => {
    event.preventDefault();
    compareQuery.value = document.getElementById('hero-query').value.trim();
    compareLoaded = false;
    if (window.location.hash === '#compare') {
      runCompare();
    } else {
      window.location.hash = 'compare'; // showSection runs the search
    }
    document.getElementById('section-compare').scrollIntoView({ behavior: 'smooth', block: 'start' });
  });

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
    PP.busy(button, true);
    try {
      const result = await PP.api('/notifications/read-all', { method: 'PUT' });
      await loadAlerts();
      PP.toast((result && result.marked) + ' alert' + (result && result.marked === 1 ? '' : 's') + ' marked as read.', 'success');
    } catch (error) {
      PP.showAlert(pageAlert, error.message);
    }
    PP.busy(button, false);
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
