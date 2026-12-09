// Admin portal, "Sample store": raise prices, announce a sale and reset the made-up shop Zaydan, then see what Price Pulse
// concludes. Every price goes through the same recording and verdict code as a real shop's.
(function () {
  'use strict';

  const view = document.getElementById('view-samplestore');
  if (!view || !PP.session('ADMIN').token) {
    return;
  }
  const byId = (id) => document.getElementById(id);
  const product = byId('ss-product');
  const raisePrice = byId('ss-raise-price');
  const salePrice = byId('ss-sale-price');
  const STAGES = { REGULAR: ['Regular price', 'pp-pill-muted'], RAISED: ['Raised', 'pp-pill-wait'], SALE: ['On sale', 'pp-pill-good'] };
  let loaded = false;

  const today = new Date();
  byId('ss-date').value = new Date(today.getTime() - today.getTimezoneOffset() * 60000).toISOString().slice(0, 10);

  function verdictCell(item) {
    const cell = PP.el('td');
    if (item.stage === 'SALE') {
      cell.appendChild(PP.verdictBadge(item.verdict));
    } else {
      cell.appendChild(PP.el('span', 'pp-muted small', 'No sale to judge'));
    }
    return cell;
  }

  function render(store) {
    const chosen = product.value;
    product.replaceChildren(new Option('All products', ''), ...store.products.map((item) => new Option(item.title, item.sku)));
    product.value = chosen;
    byId('ss-banner').textContent = store.sale
      ? 'Sale running: ' + store.sale.label + ' (' + new Date(store.sale.date + 'T00:00:00').toLocaleDateString('en-GB',
        { day: 'numeric', month: 'long', year: 'numeric' }) + ')'
      : 'No sale is running.';
    byId('ss-rows').replaceChildren(...store.products.map((item) => {
      const row = PP.el('tr');
      const name = PP.el('td');
      const link = PP.el('a', 'fw-semibold', item.title);
      link.href = item.page;
      link.target = '_blank';
      link.rel = 'noopener';
      name.appendChild(link);
      const stage = PP.el('td');
      const info = STAGES[item.stage] || STAGES.REGULAR;
      stage.appendChild(PP.el('span', 'pp-pill ' + info[1], info[0]));
      const raised = item.saleStory && item.saleStory.peakPrice !== null ? item.saleStory.peakPrice
        : item.stage === 'RAISED' ? item.price : null;
      const sale = PP.el('td', 'fw-bold', item.stage === 'SALE' ? PP.rupees(item.price) : '-');
      if (item.wasPrice !== null) {
        sale.appendChild(PP.el('small', 'pp-muted d-block', 'crossed out: ' + PP.rupees(item.wasPrice)));
      }
      row.append(name, stage, PP.el('td', null, PP.rupees(item.regularPrice)), PP.el('td', null, raised === null ? '-' : PP.rupees(raised)),
        sale, verdictCell(item));
      return row;
    }));
    byId('ss-empty').hidden = store.products.length > 0;
    byId('ss-table').hidden = store.products.length === 0;
    showFields();
  }

  // Own prices only for one product; "All products" uses each product's prepared prices.
  function showFields() {
    const one = product.value !== '';
    for (const field of [raisePrice, salePrice]) {
      field.disabled = !one;
      field.placeholder = one ? 'Prepared price' : 'Choose one product';
      if (!one) {
        field.value = '';
      }
    }
  }

  const genuine = () => byId('ss-genuine').checked;
  const number = (field) => (field.value === '' ? null : Number(field.value));

  function saleBody(raiseFirst) {
    return { sku: product.value || null, label: byId('ss-label').value.trim(), date: byId('ss-date').value || null,
      genuine: genuine(), price: number(salePrice), raiseFirst: raiseFirst };
  }

  // first (optional): { path, body } of a step to do before this one
  async function send(button, path, body, done, first) {
    PP.busy(button, true);
    try {
      if (first) {
        render(await PP.api('/admin/sample-store/' + first.path, { method: 'POST', body: first.body }));
      }
      render(await PP.api('/admin/sample-store/' + path, { method: 'POST', body: body }));
      raisePrice.value = '';
      salePrice.value = '';
      PP.toast(done, 'success', 'Sample Store');
    } catch (error) {
      PP.toast(error.message, 'warning', 'Not changed');
    }
    PP.busy(button, false);
  }

  byId('ss-raise').addEventListener('click', (event) => send(event.currentTarget, 'raise',
    { sku: product.value || null, price: number(raisePrice) }, 'Prices raised. Open shop pages update in a few seconds.'));
  byId('ss-sale').addEventListener('click', (event) => send(event.currentTarget, 'sale', saleBody(false),
    'The sale is on. Open shop pages update in a few seconds.'));
  byId('ss-both').addEventListener('click', (event) => send(event.currentTarget, 'sale', saleBody(true),
    genuine() ? 'The genuine sale is on.' : 'Price raised and sale started.',
    !genuine() && number(raisePrice) !== null ? { path: 'raise', body: { sku: product.value, price: number(raisePrice) } } : null));
  byId('ss-reset').addEventListener('click', (event) => {
    if (window.confirm('Reset the Sample Store to its regular prices? Only its own prices, verdicts and alerts are removed.')) {
      send(event.currentTarget, 'reset', {}, 'Back to three weeks of regular prices.');
    }
  });
  product.addEventListener('change', showFields);

  async function load() {
    try {
      render(await PP.api('/sample-store'));
      loaded = true;
    } catch (error) {
      PP.toast(error.message, 'danger', 'Sample Store');
    }
  }

  function loadWhenShown() {
    if (window.location.hash === '#samplestore' && !loaded) {
      load();
    }
  }
  window.addEventListener('hashchange', loadWhenShown);
  byId('btn-refresh').addEventListener('click', () => { if (loaded) { load(); } });
  loadWhenShown();
})();
