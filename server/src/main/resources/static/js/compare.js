// Cross-store comparison (dashboard cards and the product page).
// Shows this product and the same product at other stores (GET /api/products/{id}/compare), cheapest first,
// with the cheapest row marked "Best price". All text goes in with textContent.
// On the dashboard the comparison opens in a side panel (open()), so a card in the grid never grows and the other
// cards of its row keep their size. The product page shows the same table in its own full-width box (load()).

const PPCompare = (function () {
  'use strict';

  const DRAWER_ID = 'pp-compare-drawer';
  let drawer = null;      // { element, offcanvas, title, subtitle, body }
  let openRequest = 0;    // only the newest comparison is drawn

  // "https://shop.pk/products/x?variant=2#top" -> "https://shop.pk/products/x": one listing, whatever the link options
  function listingKey(row) {
    try {
      const url = new URL(row.url);
      return (row.storeName || '').toLowerCase() + ' ' + url.host.toLowerCase() + url.pathname.replace(/\/+$/, '');
    } catch (notAUrl) {
      return (row.storeName || '').toLowerCase() + ' #' + row.productId;
    }
  }

  // Every store and listing once: the same product id, the same page, or the same store, title and price again
  // (copies of one listing) are shown only once.
  function uniqueRows(rows) {
    const seen = new Set();
    const result = [];
    for (const row of rows) {
      const keys = ['id ' + row.productId, listingKey(row),
        (row.storeName || '').toLowerCase() + ' | ' + (row.title || '').trim().toLowerCase() + ' | ' + Number(row.price)];
      if (keys.some((key) => seen.has(key))) {
        continue;
      }
      keys.forEach((key) => seen.add(key));
      result.push(row);
    }
    return result;
  }

  function rowsOf(base, others) {
    const rows = [{ productId: base.productId, title: base.title, storeName: base.storeName, price: base.price,
      url: base.url, similarityPercent: 100, self: true, lastSeen: base.lastSeen || null }];
    for (const other of others) {
      rows.push({ productId: other.productId, title: other.title, storeName: other.storeName,
        price: other.latestPrice, url: other.url, similarityPercent: other.similarityPercent, self: false,
        lastSeen: other.lastSeen });
    }
    const priced = uniqueRows(rows.filter((row) => row.price !== null && row.price !== undefined));
    priced.sort((a, b) => Number(a.price) - Number(b.price) || (a.self ? -1 : b.self ? 1 : 0));
    return priced;
  }

  // base: { productId, title, storeName, price, url, lastSeen? } for the product being viewed.
  function table(base, others) {
    const priced = rowsOf(base, others);
    const best = priced.length > 1 ? Number(priced[0].price) : null;

    const wrap = PP.el('div', 'table-responsive pp-compare-wrap');
    const grid = PP.el('table', 'table align-middle mb-0 pp-compare-table');
    const caption = PP.el('caption', 'visually-hidden', 'Prices of this product at different stores, cheapest first');
    const head = PP.el('thead');
    const headRow = PP.el('tr');
    for (const [name, css] of [['Store', ''], ['Current price', 'text-end'], ['Best price', 'text-center'],
      ['Match', 'text-end'], ['Last seen', ''], ['', 'text-end']]) {
      const cell = PP.el('th', css, name);
      cell.scope = 'col';
      if (!name) {
        cell.appendChild(PP.el('span', 'visually-hidden', 'Open'));
      }
      headRow.appendChild(cell);
    }
    head.appendChild(headRow);
    const body = PP.el('tbody');
    for (const row of priced) {
      const isBest = best !== null && Number(row.price) === best;
      const line = PP.el('tr', isBest ? 'pp-best' : '');

      const store = PP.el('td', 'pp-compare-store');
      store.appendChild(PP.el('span', 'fw-semibold d-block', row.storeName));
      store.appendChild(PP.el('small', 'pp-muted d-block text-truncate', row.self ? 'This product' : row.title));
      store.title = row.title || '';

      const price = PP.el('td', 'text-end text-nowrap');
      price.appendChild(PP.el('span', 'fw-bold d-block', PP.rupees(row.price)));
      if (!isBest && best !== null) {
        price.appendChild(PP.el('small', 'pp-muted d-block', '+' + PP.rupees(Number(row.price) - best)));
      }

      const badge = PP.el('td', 'text-center');
      if (isBest) {
        badge.appendChild(PP.el('span', 'pp-best-badge', 'Best price'));
      }

      const match = PP.el('td', 'text-end text-nowrap', row.similarityPercent + '%');
      const seen = PP.el('td', 'pp-muted small text-nowrap', row.self ? (row.lastSeen ? PP.timeAgo(row.lastSeen) : 'now')
        : PP.timeAgo(row.lastSeen));

      const open = PP.el('td', 'text-end');
      const url = PP.safeUrl(row.url);
      if (url) {
        const link = PP.el('a', 'btn btn-sm btn-outline-pp text-nowrap', 'Open ↗');
        link.href = url;
        link.target = '_blank';
        link.rel = 'noopener noreferrer';
        link.setAttribute('aria-label', 'Open ' + row.title + ' at ' + row.storeName);
        open.appendChild(link);
      }
      line.append(store, price, badge, match, seen, open);
      body.appendChild(line);
    }
    grid.append(caption, head, body);
    wrap.appendChild(grid);
    return wrap;
  }

  // Loads the comparison into container. Says so plainly when no other store sells the product.
  async function load(container, base, isCurrent) {
    container.replaceChildren(PP.el('p', 'pp-muted small mb-0 pp-loading-line', 'Looking for the same product at other stores…'));
    let others;
    try {
      others = await PP.api('/products/' + encodeURIComponent(base.productId) + '/compare');
    } catch (error) {
      if (!isCurrent || isCurrent()) {
        container.replaceChildren(PP.el('p', 'small text-danger mb-0', error.message));
      }
      return [];
    }
    if (isCurrent && !isCurrent()) {
      return others;
    }
    const rows = rowsOf(base, others);
    if (rows.length <= 1) {
      container.replaceChildren(PP.el('p', 'pp-muted small mb-0',
        'No other store with this product yet. When someone checks it at another store, it shows up here.'));
      return others;
    }
    container.replaceChildren(table(base, others));
    return others;
  }

  // ---------- side panel (dashboard) ----------

  function makeDrawer() {
    const element = PP.el('div', 'offcanvas offcanvas-end pp-compare-drawer');
    element.id = DRAWER_ID;
    element.tabIndex = -1;
    element.setAttribute('aria-labelledby', DRAWER_ID + '-title');
    const header = PP.el('div', 'offcanvas-header align-items-start');
    const names = PP.el('div', 'min-w-0');
    const title = PP.el('h2', 'offcanvas-title h5 mb-1', 'Compare stores');
    title.id = DRAWER_ID + '-title';
    const subtitle = PP.el('p', 'pp-muted small mb-0');
    names.append(title, subtitle);
    const close = PP.el('button', 'btn-close');
    close.type = 'button';
    close.setAttribute('data-bs-dismiss', 'offcanvas');
    close.setAttribute('aria-label', 'Close');
    header.append(names, close);
    const body = PP.el('div', 'offcanvas-body');
    element.append(header, body);
    document.body.appendChild(element);
    return { element: element, offcanvas: bootstrap.Offcanvas.getOrCreateInstance(element), title: title,
      subtitle: subtitle, body: body };
  }

  // Opens the side panel with the comparison of one product.
  function open(base) {
    if (!drawer) {
      drawer = makeDrawer();
    }
    const request = ++openRequest;
    drawer.title.textContent = base.title || 'Compare stores';
    drawer.subtitle.textContent = base.storeName + ' • ' + PP.rupees(base.price) + ' • cheapest store first';
    drawer.offcanvas.show();
    return load(drawer.body, base, () => request === openRequest);
  }

  return { load, table, open, uniqueRows };
})();
