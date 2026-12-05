// Cross-store comparison table (dashboard cards and the product page).
// Shows this product and the same product at other stores (GET /api/products/{id}/compare), cheapest first,
// with the cheapest row marked "Best price". All text goes in with textContent.

const PPCompare = (function () {
  'use strict';

  // base: { productId, title, storeName, price, url } for the product being viewed.
  function table(base, others) {
    const rows = [{ productId: base.productId, title: base.title, storeName: base.storeName, price: base.price,
      url: base.url, similarityPercent: 100, self: true }];
    for (const other of others) {
      rows.push({ productId: other.productId, title: other.title, storeName: other.storeName,
        price: other.latestPrice, url: other.url, similarityPercent: other.similarityPercent, self: false,
        lastSeen: other.lastSeen });
    }
    const priced = rows.filter((row) => row.price !== null && row.price !== undefined);
    priced.sort((a, b) => Number(a.price) - Number(b.price));
    const best = priced.length > 1 ? Number(priced[0].price) : null;

    const wrap = PP.el('div', 'table-responsive');
    const grid = PP.el('table', 'table table-sm align-middle mb-0 pp-compare-table');
    const caption = PP.el('caption', 'visually-hidden', 'Prices of this product at different stores, cheapest first');
    const head = PP.el('thead');
    const headRow = PP.el('tr');
    for (const name of ['Store', 'Price', 'Match', '']) {
      const cell = PP.el('th', null, name);
      cell.scope = 'col';
      headRow.appendChild(cell);
    }
    head.appendChild(headRow);
    const body = PP.el('tbody');
    for (const row of priced) {
      const isBest = best !== null && Number(row.price) === best;
      const line = PP.el('tr', isBest ? 'pp-best' : '');
      const store = PP.el('td');
      store.appendChild(PP.el('span', 'fw-semibold', row.storeName));
      if (row.self) {
        store.appendChild(PP.el('small', 'pp-muted d-block', 'this product'));
      } else if (row.lastSeen) {
        store.appendChild(PP.el('small', 'pp-muted d-block', 'seen ' + PP.timeAgo(row.lastSeen)));
      }
      const price = PP.el('td');
      price.appendChild(PP.el('span', 'fw-bold', PP.rupees(row.price)));
      if (isBest) {
        price.appendChild(PP.el('span', 'pp-best-badge ms-2', 'Best price'));
      } else if (best !== null) {
        price.appendChild(PP.el('small', 'pp-muted d-block', '+' + PP.rupees(Number(row.price) - best)));
      }
      const match = PP.el('td', 'pp-muted small', row.similarityPercent + '%');
      const open = PP.el('td', 'text-end');
      const url = PP.safeUrl(row.url);
      if (url) {
        const link = PP.el('a', 'btn btn-sm btn-outline-pp', 'Open ↗');
        link.href = url;
        link.target = '_blank';
        link.rel = 'noopener noreferrer';
        link.setAttribute('aria-label', 'Open ' + row.title + ' at ' + row.storeName);
        open.appendChild(link);
      }
      line.append(store, price, match, open);
      body.appendChild(line);
    }
    grid.append(caption, head, body);
    wrap.appendChild(grid);
    return wrap;
  }

  // Loads the comparison into container. Says so plainly when no other store sells the product.
  async function load(container, base) {
    container.replaceChildren(PP.el('p', 'pp-muted small mb-0 pp-loading-line', 'Looking for the same product at other stores…'));
    let others;
    try {
      others = await PP.api('/products/' + encodeURIComponent(base.productId) + '/compare');
    } catch (error) {
      container.replaceChildren(PP.el('p', 'small text-danger mb-0', error.message));
      return [];
    }
    if (others.length === 0) {
      container.replaceChildren(PP.el('p', 'pp-muted small mb-0',
        'No other store with this product yet. When someone checks it at another store, it shows up here.'));
      return others;
    }
    container.replaceChildren(table(base, others));
    return others;
  }

  return { load, table };
})();
