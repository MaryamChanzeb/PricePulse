// Dashboard, "Sample store": the made-up shop Zaydan with its prices of this moment and what Price Pulse says about each.
// Asks again every 5 seconds while the view is open, so an admin's price rise or sale shows up by itself.
(function () {
  'use strict';

  const EVERY_MS = 5000;
  const section = document.getElementById('section-store');
  const grid = document.getElementById('zaydan-products');
  const banner = document.getElementById('zaydan-sale');
  let last = '';

  function step(label, price, css) {
    const item = PP.el('li', css);
    item.append(PP.el('span', 'pp-story-label', label), PP.el('strong', null, PP.rupees(price)));
    return item;
  }

  function card(product) {
    const box = PP.el('article', 'pp-card pp-zaydan-card');
    const shop = PP.el('a', 'pp-zaydan-image');
    shop.href = product.page;
    shop.target = '_blank';
    shop.rel = 'noopener';
    const image = PP.el('img');
    image.src = product.image;
    image.addEventListener('error', () => { // no internet: the shop's own drawing
      if (image.getAttribute('src') !== product.fallbackImage) {
        image.src = product.fallbackImage;
      }
    });
    image.loading = 'lazy';
    image.alt = product.title;
    image.width = 300;
    image.height = 300;
    shop.appendChild(image);
    const body = PP.el('div', 'p-3');
    body.appendChild(PP.el('h3', 'h6 mb-1', product.title));
    const price = PP.el('p', 'mb-2');
    price.appendChild(PP.el('strong', null, PP.rupees(product.price)));
    if (product.wasPrice !== null) {
      price.append(' ', PP.el('s', 'pp-muted', PP.rupees(product.wasPrice)), ' ', PP.el('span', 'pp-muted small', '-' + product.percentOff + '%'));
    }
    body.appendChild(price);
    const story = product.saleStory;
    if (product.stage === 'SALE') {
      body.appendChild(PP.verdictBadge(product.verdict));
    } else {
      body.appendChild(PP.el('span', 'pp-pill pp-pill-muted', 'No sale · tracked'));
    }
    if (story) {
      const steps = PP.el('ol', 'pp-story pp-story-small');
      steps.appendChild(step('Before', story.earlierPrice, ''));
      if (story.peakPrice !== null) {
        steps.appendChild(step('Raised to', story.peakPrice, 'pp-story-up'));
      }
      steps.appendChild(step('Sale', story.salePrice, 'pp-story-sale'));
      body.appendChild(steps);
    }
    const history = PP.el('a', 'btn btn-sm btn-outline-pp mt-2', 'Price history');
    history.href = 'product.html?id=' + encodeURIComponent(product.productId);
    body.append(PP.el('div'), history);
    box.append(shop, body);
    return box;
  }

  async function load() {
    if (section.hidden || document.visibilityState !== 'visible') {
      return;
    }
    let store;
    try {
      store = await PP.api('/sample-store');
    } catch (error) {
      if (!last) {
        grid.replaceChildren(PP.el('p', 'pp-muted', 'The Sample Store could not load: ' + error.message));
      }
      return;
    }
    const now = JSON.stringify(store);
    if (now === last) {
      return;
    }
    last = now;
    banner.hidden = !store.sale;
    if (store.sale) {
      banner.textContent = store.sale.label + ' · ' + new Date(store.sale.date + 'T00:00:00').toLocaleDateString('en-GB',
        { day: 'numeric', month: 'long', year: 'numeric' });
    }
    grid.replaceChildren(...(store.products.length ? store.products.map(card)
      : [PP.el('p', 'pp-muted', 'The Sample Store has no products yet. Restart the server to add them.')]));
  }

  new MutationObserver(load).observe(section, { attributes: true, attributeFilter: ['hidden'] });
  document.addEventListener('visibilitychange', load);
  setInterval(load, EVERY_MS);
  load();
})();
