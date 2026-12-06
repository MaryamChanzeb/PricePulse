// Shopper dashboard: five views on one page, chosen by the address so the extension and links can open any of them:
//   #home      landing page: "Is that discount real?" check, how it works, market snapshot, workflow
//   #watchlist the full watchlist (FR-33, wireframe Screen 2) with filters, sorting and CSV export
//   #compare   cross-store search with verdict and store filters
//   #alerts    alerts feed (FR-30 to FR-32) and the e-mail alert status
//   #store     the Sample Store test pages and how to test with them
// Switching views never reloads the page. All text goes in with textContent (titles come from shops).
(function () {
  'use strict';

  const current = PP.requireLogin('SHOPPER');
  if (!current) {
    return;
  }
  PP.setupNavbar(current);
  const pageAlert = document.getElementById('page-alert');
  const SECTIONS = ['home', 'watchlist', 'compare', 'alerts', 'store'];
  const TITLES = { home: 'Price Pulse', watchlist: 'Watchlist', compare: 'Compare stores', alerts: 'Alerts', store: 'Sample Store' };
  let watchItems = [];
  let compareLoaded = false;
  let snapshotLoaded = false;
  const SVG = 'http://www.w3.org/2000/svg';

  // ---------- views (#home, #watchlist, #compare, #alerts, #store) ----------

  function sectionFromAddress() {
    const wanted = window.location.hash.replace('#', '');
    return SECTIONS.includes(wanted) ? wanted : 'home';
  }

  function showSection(name) {
    const changed = document.getElementById('section-' + name).hidden;
    for (const section of SECTIONS) {
      const active = section === name;
      document.getElementById('section-' + section).hidden = !active;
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
    document.title = name === 'home' ? 'Price Pulse - Is that discount real?' : TITLES[name] + ' - Price Pulse';
    if (changed) {
      window.scrollTo({ top: 0 });
      const menu = document.getElementById('nav-menu'); // phone: close the menu after choosing a view
      if (menu && menu.classList.contains('show') && window.bootstrap) {
        window.bootstrap.Collapse.getOrCreateInstance(menu).hide();
      }
    }
    if (name === 'alerts') {
      loadAlerts();
      loadEmailStatus();
    } else if (name === 'compare' && !compareLoaded) {
      runCompare();
    } else if (name === 'home' && !snapshotLoaded) {
      loadSnapshot();
    }
  }

  for (const button of document.querySelectorAll('button[data-section-link]')) {
    button.addEventListener('click', () => {
      window.location.hash = button.getAttribute('data-section-link');
    });
  }
  window.addEventListener('hashchange', () => showSection(sectionFromAddress()));

  // ---------- shared pieces ----------

  // Branded placeholder when a shop gives no picture: a price-tag icon with the store's first letter.
  function placeholderThumb(storeName) {
    const box = PP.el('div', 'pp-thumb pp-thumb-ph');
    box.setAttribute('aria-hidden', 'true');
    const icon = document.createElementNS(SVG, 'svg');
    icon.setAttribute('viewBox', '0 0 24 24');
    icon.setAttribute('class', 'pp-thumb-icon');
    const tag = document.createElementNS(SVG, 'path');
    tag.setAttribute('d', 'M3 12V4a1 1 0 0 1 1-1h8l9 9-9 9-9-9z');
    const hole = document.createElementNS(SVG, 'circle');
    hole.setAttribute('cx', '8');
    hole.setAttribute('cy', '8');
    hole.setAttribute('r', '1.6');
    icon.append(tag, hole);
    box.append(icon, PP.el('span', 'pp-thumb-letter', (String(storeName || '?').trim()[0] || '?').toUpperCase()));
    return box;
  }

  function thumb(imageUrl, storeName) {
    const safe = PP.safeUrl(imageUrl);
    if (!safe) {
      return placeholderThumb(storeName);
    }
    const image = PP.el('img', 'pp-thumb');
    image.src = safe;
    image.alt = '';
    image.loading = 'lazy';
    image.addEventListener('error', () => image.replaceWith(placeholderThumb(storeName)), { once: true });
    return image;
  }

  function verdictLabel(verdict) {
    return verdict === 'NOT_ENOUGH_DATA' ? 'Early Tracking' : PP.verdictInfo(verdict).label;
  }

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
    if (prices.length < 2) {
      // plain text, not SVG text: the stretched trend-line box would distort the letters
      return PP.el('div', 'pp-spark-empty-box', prices.length === 1
        ? 'One price so far - the trend line starts with the next check'
        : 'No prices in the last 30 days');
    }
    const svg = document.createElementNS(SVG, 'svg');
    svg.setAttribute('viewBox', '0 0 ' + width + ' ' + height);
    svg.setAttribute('preserveAspectRatio', 'none');
    svg.setAttribute('class', 'pp-spark');
    svg.setAttribute('role', 'img');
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

    const first = prices[0];
    const latest = prices[prices.length - 1];
    const direction = latest < first ? 'down' : latest > first ? 'up' : 'unchanged';
    svg.setAttribute('aria-label', 'Last 30 days: ' + prices.length + ' prices, ' + direction + ' from '
      + PP.rupees(first) + ' to ' + PP.rupees(latest) + '. Dashed line: your target ' + PP.rupees(target) + '.');

    // Interactive: the SVG is stretched (preserveAspectRatio none), so the points are HTML dots placed in
    // percent over it; they stay round, and hovering or focusing one shows its price.
    const wrap = PP.el('div', 'pp-spark-wrap');
    const tip = PP.el('div', 'pp-spark-tip');
    tip.hidden = true;
    wrap.append(svg, tip);
    prices.forEach((price, index) => {
      const dot = PP.el('button', 'pp-spark-point' + (index === prices.length - 1 ? ' pp-spark-last' : ''));
      dot.type = 'button';
      dot.style.left = (x(index) / width * 100) + '%';
      dot.style.top = (y(price) / height * 100) + '%';
      const text = 'Check ' + (index + 1) + ' of ' + prices.length + ': ' + PP.rupees(price)
        + (price <= target ? ' (at or below target)' : '');
      dot.setAttribute('aria-label', text);
      const show = () => {
        tip.textContent = text;
        tip.style.left = dot.style.left;
        tip.style.top = dot.style.top;
        const at = x(index) / width; // keep the label inside the card at both ends
        tip.classList.toggle('pp-tip-start', at < 0.2);
        tip.classList.toggle('pp-tip-end', at > 0.8);
        tip.hidden = false;
      };
      const hide = () => { tip.hidden = true; };
      dot.addEventListener('mouseenter', show);
      dot.addEventListener('focus', show);
      dot.addEventListener('mouseleave', hide);
      dot.addEventListener('blur', hide);
      wrap.appendChild(dot);
    });
    return wrap;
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

    // header: picture, title and shop on the left, verdict on the right
    const head = PP.el('div', 'pp-card-head');
    head.appendChild(thumb(item.imageUrl, item.storeName));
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

    // metric strip: now / target / 30-day lowest / 30-day highest
    const prices = PP.el('dl', 'pp-metrics');
    const metric = (label, value, extra) => {
      const cell = PP.el('div', 'pp-metric' + (extra ? ' ' + extra : ''));
      cell.append(PP.el('dt', 'pp-label', label), PP.el('dd', 'pp-metric-value', PP.rupees(value)));
      return cell;
    };
    prices.append(metric('Now', item.currentPrice, 'pp-metric-now'), metric('Your target', item.targetPrice, 'pp-metric-target'),
      metric('30-day lowest', item.lowest30Days), metric('30-day highest', item.highest30Days));

    const status = PP.el('div', 'd-flex flex-wrap gap-2 align-items-center mb-2');
    status.appendChild(targetStatus(item));
    status.appendChild(PP.el('small', 'pp-muted', item.alertArmed
      ? 'Alert on: you will be told when it reaches the target'
      : 'Alert sent: on again when the price goes back above the target'));

    const trend = PP.el('div', 'pp-spark-box');
    trend.appendChild(sparkline(item));

    // actions
    const actions = PP.el('div', 'pp-card-actions');
    const details = PP.el('a', 'btn btn-pp', 'Price history');
    details.href = 'product.html?id=' + encodeURIComponent(item.productId);
    const edit = PP.el('button', 'btn btn-glass', 'Edit target');
    edit.type = 'button';
    edit.setAttribute('aria-label', 'Edit the target price of ' + item.title);
    const compare = PP.el('button', 'btn btn-glass', 'Compare stores');
    compare.type = 'button';
    compare.setAttribute('aria-expanded', 'false');
    const remove = PP.el('button', 'btn btn-quiet-danger', 'Remove');
    remove.type = 'button';
    remove.setAttribute('aria-label', 'Remove ' + item.title + ' from your watchlist');
    actions.append(details, edit, compare, remove);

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
    document.getElementById('stat-watching').textContent = String(items.length);
    document.getElementById('stat-reached').textContent = String(items.filter(reachedTarget).length);
    document.getElementById('stat-early').textContent =
      String(items.filter((item) => item.verdict === 'NOT_ENOUGH_DATA').length);
    document.getElementById('watchlist-empty').hidden = items.length > 0;
    renderWatchlist();
  }

  // ---------- watchlist filters and sorting ----------

  let watchFilter = 'all';
  const watchSort = document.getElementById('watch-sort');

  function gapPct(item) {
    if (item.currentPrice === null) {
      return Infinity;
    }
    return (Number(item.currentPrice) - Number(item.targetPrice)) / Number(item.targetPrice);
  }

  const WATCH_FILTERS = {
    all: () => true,
    // not reached yet, but within 10% above the target
    near: (item) => !reachedTarget(item) && gapPct(item) <= 0.10,
    // at or below the target, or the alert already went out
    triggered: (item) => reachedTarget(item) || !item.alertArmed,
    early: (item) => item.verdict === 'NOT_ENOUGH_DATA'
  };

  const WATCH_SORTS = {
    status: (a, b) => Number(reachedTarget(b)) - Number(reachedTarget(a)) || gapPct(a) - gapPct(b),
    gap: (a, b) => gapPct(a) - gapPct(b),
    price: (a, b) => (a.currentPrice === null ? Infinity : Number(a.currentPrice))
      - (b.currentPrice === null ? Infinity : Number(b.currentPrice)),
    title: (a, b) => String(a.title).localeCompare(String(b.title))
  };

  function shownWatchItems() {
    return watchItems.filter(WATCH_FILTERS[watchFilter]).sort(WATCH_SORTS[watchSort.value] || WATCH_SORTS.status);
  }

  function renderWatchlist() {
    const shown = shownWatchItems();
    document.getElementById('btn-export-watchlist').hidden = shown.length === 0;
    document.getElementById('watchlist-filter-empty').hidden = watchItems.length === 0 || shown.length > 0;
    for (const chip of document.querySelectorAll('#watch-chips [data-watch-filter]')) {
      const count = watchItems.filter(WATCH_FILTERS[chip.dataset.watchFilter]).length;
      let badge = chip.querySelector('.pp-chip-count');
      if (!badge) {
        badge = PP.el('span', 'pp-chip-count');
        chip.appendChild(badge);
      }
      badge.textContent = String(count);
    }
    document.getElementById('watchlist').replaceChildren(...shown.map(card));
  }

  for (const chip of document.querySelectorAll('#watch-chips [data-watch-filter]')) {
    chip.addEventListener('click', () => {
      watchFilter = chip.dataset.watchFilter;
      for (const other of document.querySelectorAll('#watch-chips [data-watch-filter]')) {
        other.setAttribute('aria-pressed', String(other === chip));
      }
      renderWatchlist();
    });
  }
  watchSort.addEventListener('change', renderWatchlist);

  document.getElementById('btn-export-watchlist').addEventListener('click', () => {
    const shown = shownWatchItems();
    const rows = [['Product', 'Store', 'Current price (Rs)', 'Target price (Rs)', '30-day lowest (Rs)',
      '30-day highest (Rs)', 'Verdict', 'Price checks', 'Days tracked', 'Alert armed', 'Product page']];
    for (const item of shown) {
      rows.push([item.title, item.storeName, item.currentPrice, item.targetPrice, item.lowest30Days,
        item.highest30Days, verdictLabel(item.verdict),
        item.priceChecks, item.daysTracked, item.alertArmed ? 'yes' : 'no', PP.safeUrl(item.url) || '']);
    }
    PP.downloadCsv('pricepulse-watchlist-' + new Date().toISOString().slice(0, 10) + '.csv', rows);
    PP.toast(shown.length + ' product' + (shown.length === 1 ? '' : 's') + ' exported.', 'success', 'CSV ready');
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
    head.appendChild(thumb(product.imageUrl, product.storeName));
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

    const actions = PP.el('div', 'pp-card-actions mt-auto');
    const history = PP.el('a', 'btn btn-glass', 'Price history');
    history.href = 'product.html?id=' + encodeURIComponent(product.productId);
    const compare = PP.el('button', 'btn btn-pp', 'Compare stores');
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
    renderInsights(products);
    compareResults.replaceChildren(...products.map(resultCard));
  }

  // Four outcome groups used by the insights and the Home snapshot.
  function verdictGroup(verdict) {
    if (verdict === 'GENUINE') { return 'genuine'; }
    if (verdict === 'INFLATED_ORIGINAL' || verdict === 'PRICE_HIKE_BEFORE_SALE') { return 'inflated'; }
    if (verdict === 'PERPETUAL_SALE') { return 'perpetual'; }
    return 'early';
  }

  const GROUP_LABELS = { genuine: 'Genuine', inflated: 'Inflated', perpetual: 'Permanent sale', early: 'Early tracking' };

  function countTiles(products) {
    const counts = { genuine: 0, inflated: 0, perpetual: 0, early: 0 };
    for (const product of products) {
      counts[verdictGroup(product.verdict)] += 1;
    }
    return Object.keys(counts).map((group) => {
      const tile = PP.el('div', 'pp-insight pp-insight-' + group);
      tile.append(PP.el('span', 'pp-insight-value', String(counts[group])), PP.el('span', 'pp-label', GROUP_LABELS[group]));
      return tile;
    });
  }

  // Price-gap insights over the results: verdict counts, cheapest find and the gap to the dearest.
  function renderInsights(products) {
    const box = document.getElementById('compare-insights');
    const priced = products.filter((product) => product.latestPrice !== null);
    if (priced.length === 0) {
      box.replaceChildren();
      box.hidden = true;
      return;
    }
    box.hidden = false;
    const byPrice = priced.slice().sort((a, b) => Number(a.latestPrice) - Number(b.latestPrice));
    const cheapest = byPrice[0];
    const dearest = byPrice[byPrice.length - 1];
    const average = priced.reduce((sum, product) => sum + Number(product.latestPrice), 0) / priced.length;
    const tiles = countTiles(products);

    const cheap = PP.el('div', 'pp-insight pp-insight-wide');
    cheap.appendChild(PP.el('span', 'pp-label', 'Cheapest result'));
    const cheapLink = PP.el('a', 'pp-insight-title', cheapest.title);
    cheapLink.href = 'product.html?id=' + encodeURIComponent(cheapest.productId);
    cheap.append(cheapLink, PP.el('small', 'pp-muted', PP.rupees(cheapest.latestPrice) + ' at ' + cheapest.storeName));

    const gap = PP.el('div', 'pp-insight pp-insight-wide');
    gap.appendChild(PP.el('span', 'pp-label', 'Price gap'));
    if (priced.length > 1) {
      const spread = Number(dearest.latestPrice) - Number(cheapest.latestPrice);
      gap.append(PP.el('span', 'pp-insight-value', PP.rupees(spread)),
        PP.el('small', 'pp-muted', 'cheapest to dearest • average ' + PP.rupees(Math.round(average))));
    } else {
      gap.append(PP.el('span', 'pp-insight-value', '—'), PP.el('small', 'pp-muted', 'one priced result'));
    }
    box.replaceChildren(...tiles, cheap, gap);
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

  // Home hero quick check: words or a page address open the Compare view with that search.
  document.getElementById('hero-search').addEventListener('submit', (event) => {
    event.preventDefault();
    compareQuery.value = document.getElementById('hero-query').value.trim();
    compareLoaded = false;
    window.location.hash = 'compare'; // showSection runs the search
  });

  // ---------- home: market snapshot ----------

  async function loadSnapshot() {
    snapshotLoaded = true;
    const list = document.getElementById('snapshot-list');
    const counts = document.getElementById('snapshot-counts');
    list.replaceChildren(...[1, 2, 3].map(() => {
      const column = PP.el('div', 'col');
      column.appendChild(PP.el('div', 'pp-skeleton'));
      return column;
    }));
    let products;
    try {
      products = await PP.api('/products/search?sort=newest');
    } catch (error) {
      snapshotLoaded = false;
      list.replaceChildren(PP.el('p', 'pp-muted mb-0', 'The snapshot could not load: ' + error.message));
      return;
    }
    counts.replaceChildren(...countTiles(products));
    if (products.length === 0) {
      list.replaceChildren(PP.el('p', 'pp-muted mb-0',
        'No products tracked yet. Open a product page with the extension, or try the Sample Store.'));
      return;
    }
    list.replaceChildren(...products.slice(0, 6).map((product) => {
      const column = PP.el('div', 'col');
      const link = PP.el('a', 'pp-card pp-mini-card h-100');
      link.href = 'product.html?id=' + encodeURIComponent(product.productId);
      link.appendChild(thumb(product.imageUrl, product.storeName));
      const text = PP.el('div', 'min-w-0');
      text.append(PP.el('span', 'pp-mini-title', product.title),
        PP.el('small', 'pp-muted d-block', product.storeName + ' • ' + PP.rupees(product.latestPrice)));
      link.append(text, product.verdict === 'NOT_ENOUGH_DATA' || !product.verdict
        ? PP.el('span', 'pp-verdict pp-verdict-early', 'Early') : PP.verdictBadge(product.verdict));
      column.appendChild(link);
      return column;
    }));
  }

  // ---------- sample store ----------

  const STORE_PRODUCTS = [
    { page: 'earbuds-pro.html', name: 'Wireless Earbuds Pro', expect: 'Genuine Deal', css: 'pp-verdict-genuine',
      why: 'Long steady history; the sale price is really below the usual price.' },
    { page: 'smart-watch-x2.html', name: 'Smart Watch X2', expect: 'Inflated Discount', css: 'pp-verdict-inflated',
      why: 'The "was" price is above anything the shop really charged.' },
    { page: 'air-fryer-5l.html', name: 'Air Fryer 5L', expect: 'Inflated Discount', css: 'pp-verdict-inflated',
      why: 'The price was raised in the weeks just before the sale.' },
    { page: 'backpack-30l.html', name: 'Backpack 30L', expect: 'Permanent Sale', css: 'pp-verdict-perpetual',
      why: 'It has been "on sale" at the same price nearly every day.' },
    { page: 'desk-lamp.html', name: 'Desk Lamp', expect: 'Not enough data yet', css: 'pp-verdict-nodata',
      why: 'Too few prices yet for any verdict.' },
    { page: 'speaker-mini.html', name: 'Bluetooth Speaker Mini', expect: 'Early Tracking (suspicious)', css: 'pp-verdict-early',
      why: 'Little history, but the claimed discount already looks too big.' },
    { page: 'power-bank-10k.html', name: 'Power Bank 10000mAh', expect: 'Early Tracking (fair)', css: 'pp-verdict-early',
      why: 'Little history, and the price so far looks fair.' }
  ];

  function renderStore() {
    document.getElementById('store-products').replaceChildren(...STORE_PRODUCTS.map((product) => {
      const link = PP.el('a', 'pp-card pp-store-item');
      link.href = 'sample-store/' + product.page;
      link.target = '_blank';
      link.rel = 'noopener';
      link.appendChild(placeholderThumb('S'));
      const text = PP.el('div', 'min-w-0');
      text.append(PP.el('span', 'pp-mini-title', product.name), PP.el('small', 'pp-muted d-block', product.why));
      const expect = PP.el('div', 'pp-store-expect');
      expect.append(PP.el('span', 'pp-label', 'Expected'), PP.el('span', 'pp-verdict ' + product.css, product.expect));
      link.append(text, expect);
      return link;
    }));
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
    const kind = alertKind(notification);
    body.appendChild(PP.el('span', 'pp-alert-kind pp-kind-' + kind, ALERT_KINDS[kind]));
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

  // Alert kinds come from the wording WatchlistService uses: target reached, big drop, verdict news.
  const ALERT_KINDS = { target: 'Target reached', drop: 'Price drop', verdict: 'Verdict', other: 'Update' };

  function alertKind(notification) {
    const text = String(notification.message || '');
    if (text.includes('Verdict: ') || text.includes('verdict')) { return 'verdict'; }
    if (text.includes('at or below your target')) { return 'target'; }
    if (text.includes(' dropped ')) { return 'drop'; }
    return 'other';
  }

  const ALERT_FILTERS = {
    all: () => true,
    unread: (notification) => !notification.read,
    target: (notification) => ['target', 'drop'].includes(alertKind(notification)),
    verdict: (notification) => alertKind(notification) === 'verdict'
  };
  let alertFilter = 'all';
  let alertItems = [];

  function renderAlerts() {
    const shown = alertItems.filter(ALERT_FILTERS[alertFilter]);
    document.getElementById('alerts-filter-empty').hidden = alertItems.length === 0 || shown.length > 0;
    for (const chip of document.querySelectorAll('#alert-chips [data-alert-filter]')) {
      let badge = chip.querySelector('.pp-chip-count');
      if (!badge) {
        badge = PP.el('span', 'pp-chip-count');
        chip.appendChild(badge);
      }
      badge.textContent = String(alertItems.filter(ALERT_FILTERS[chip.dataset.alertFilter]).length);
    }
    document.getElementById('alerts-list').replaceChildren(...shown.map(alertRow));
  }

  for (const chip of document.querySelectorAll('#alert-chips [data-alert-filter]')) {
    chip.addEventListener('click', () => {
      alertFilter = chip.dataset.alertFilter;
      for (const other of document.querySelectorAll('#alert-chips [data-alert-filter]')) {
        other.setAttribute('aria-pressed', String(other === chip));
      }
      renderAlerts();
    });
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
    alertItems = notifications;
    renderAlerts();
  }

  // E-mail alerts: on when the server has MAIL_HOST set; they go to the account's address.
  let emailStatusLoaded = false;
  async function loadEmailStatus() {
    if (emailStatusLoaded) {
      return;
    }
    const box = document.getElementById('email-status');
    try {
      const status = await PP.api('/notifications/email-status');
      emailStatusLoaded = true;
      const smtp = status.mode === 'SMTP';
      const pill = PP.el('span', 'pp-pill ' + (smtp ? 'pp-pill-good' : 'pp-pill-wait'),
        smtp ? 'E-mail alerts active' : 'E-mail alerts active · log mode');
      const from = PP.el('span', 'd-block mt-2 small fw-semibold pp-email-from', 'Sent from ' + status.from);
      const text = PP.el('span', 'd-block mt-1');
      if (smtp) {
        text.append(document.createTextNode('Every alert in this feed is also e-mailed to '),
          PP.el('strong', null, status.address), document.createTextNode('.'));
      } else {
        text.append(document.createTextNode('Alerts for '), PP.el('strong', null, status.address),
          document.createTextNode(' are written to the server log until the server owner adds the mail password '
            + '(MAIL_PASSWORD). Every alert still appears here.'));
      }
      box.replaceChildren(pill, from, text);
    } catch (error) {
      box.textContent = 'E-mail status unavailable: ' + error.message;
    }
  }

  // "Send test alert": a sample e-mail to the shopper's own address (the server allows one a minute).
  document.getElementById('btn-email-test').addEventListener('click', async (event) => {
    const button = event.currentTarget;
    PP.busy(button, true);
    try {
      const result = await PP.api('/notifications/email-test', { method: 'POST' });
      if (result.delivered) {
        PP.toast('Test e-mail sent to ' + result.address + ' from ' + result.from + '.', 'success', 'Check your inbox');
      } else if (result.mode === 'LOG') {
        PP.toast('Written to the server log as an e-mail to ' + result.address + ' (no mail password on this server).',
          'info', 'Test alert logged');
      } else {
        PP.toast('The mail server did not accept the e-mail. The server log has the reason.', 'warning', 'Not sent');
      }
    } catch (error) {
      PP.toast(error.message, 'warning', 'Test alert');
    }
    PP.busy(button, false);
  });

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

  // unread number in the Watchlist summary tile (the navbar bell is kept by notifications.js)
  PPNotifications.onCount((count) => {
    document.getElementById('stat-unread').textContent = String(count);
  });

  renderStore();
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
