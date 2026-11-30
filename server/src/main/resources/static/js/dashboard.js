// Shopper dashboard: watchlist cards (FR-33) and live notifications (FR-30). Wireframe Screen 2.
(function () {
  'use strict';

  const current = PP.requireLogin('SHOPPER');
  if (!current) {
    return;
  }
  PP.setupNavbar(current);
  const pageAlert = document.getElementById('page-alert');

  function card(item) {
    const box = PP.el('div', 'pp-card p-3');
    const row = PP.el('div', 'row g-3 align-items-center');

    // image + title + store
    const left = PP.el('div', 'col-12 col-md-5 d-flex gap-3 align-items-center');
    const imageUrl = PP.safeUrl(item.imageUrl);
    if (imageUrl) {
      const image = PP.el('img', 'pp-thumb');
      image.src = imageUrl;
      image.alt = '';
      left.appendChild(image);
    } else {
      left.appendChild(PP.el('div', 'pp-thumb', 'img'));
    }
    const names = PP.el('div');
    const title = PP.el('a', 'pp-card-title d-block', item.title);
    title.href = 'product.html?id=' + encodeURIComponent(item.productId);
    names.appendChild(title);
    names.appendChild(PP.el('small', 'pp-muted', 'Store: ' + item.storeName));
    left.appendChild(names);

    // prices
    const prices = PP.el('div', 'col-6 col-md-3');
    prices.appendChild(PP.el('div', 'fw-semibold', 'Now: ' + PP.rupees(item.currentPrice)));
    prices.appendChild(PP.el('small', 'pp-muted d-block', 'Target: ' + PP.rupees(item.targetPrice)));
    prices.appendChild(PP.el('small', 'pp-muted d-block',
      item.alertArmed ? 'Alert armed' : 'Alert sent, re-arms above target'));

    // verdict + actions
    const verdict = PP.el('div', 'col-6 col-md-2');
    verdict.appendChild(PP.verdictBadge(item.verdict));

    const actions = PP.el('div', 'col-12 col-md-2 d-flex gap-2 justify-content-md-end');
    const view = PP.el('a', 'btn btn-sm btn-outline-pp', 'View');
    view.href = 'product.html?id=' + encodeURIComponent(item.productId);
    const remove = PP.el('button', 'btn btn-sm btn-outline-danger', 'Remove');
    remove.type = 'button';
    remove.setAttribute('aria-label', 'Remove ' + item.title + ' from watchlist');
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
    actions.append(view, remove);

    row.append(left, prices, verdict, actions);
    box.appendChild(row);
    return box;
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
    document.getElementById('watch-count').textContent = String(items.length);
    document.getElementById('watchlist-empty').hidden = items.length > 0;
    list.replaceChildren();
    for (const item of items) {
      list.appendChild(card(item));
    }
  }

  loadWatchlist();
  // A new live alert means a price changed: reload the cards so "Now" and the alert state are current.
  PPNotifications.start(() => loadWatchlist());
})();
