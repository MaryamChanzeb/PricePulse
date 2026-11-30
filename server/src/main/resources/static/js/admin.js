// Admin panel: flagged prices (FR-36, FR-37), supported stores (FR-38) and summary (FR-39). Wireframe Screen 5.
(function () {
  'use strict';

  // A shopper who opens this page is sent to the shopper dashboard; the server also answers 403 (FR-06).
  const current = PP.requireLogin('ADMIN');
  if (!current) {
    return;
  }
  PP.setupNavbar(current);
  const pageAlert = document.getElementById('page-alert');

  function cell(text, className) {
    return PP.el('td', className, text);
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
      buttons.appendChild(decisionButton(row, 'APPROVE', 'Approve', 'btn-success'));
      buttons.appendChild(decisionButton(row, 'REJECT', 'Reject', 'btn-danger'));
      actions.appendChild(buttons);
      tr.appendChild(actions);
      body.appendChild(tr);
    }
  }

  function decisionButton(row, decision, label, colour) {
    const button = PP.el('button', 'btn btn-sm ' + colour, label);
    button.type = 'button';
    button.setAttribute('aria-label', label + ' price ' + PP.rupees(row.price) + ' for ' + row.productTitle);
    button.addEventListener('click', async () => {
      button.disabled = true;
      try {
        await PP.api('/admin/observations/' + encodeURIComponent(row.id), { method: 'PUT', body: { decision: decision } });
        PP.showAlert(pageAlert, (decision === 'APPROVE' ? 'Approved: ' : 'Rejected: ') + PP.rupees(row.price) +
          ' for ' + row.productTitle + '.', 'success');
        await Promise.all([loadFlagged(), loadSummary()]);
      } catch (error) {
        button.disabled = false;
        PP.showAlert(pageAlert, error.message);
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
    list.replaceChildren();
    for (const store of stores) {
      const item = PP.el('li', 'list-group-item d-flex flex-wrap justify-content-between align-items-center gap-2');
      const text = store.name + '  |  ' + store.domain + '  |  ' + store.currency + '  |  ' +
        (store.supported ? 'Enabled' : 'Disabled') + '  |  ' + store.products + ' products';
      item.appendChild(PP.el('span', store.supported ? '' : 'pp-muted', text));
      const toggle = PP.el('button', 'btn btn-sm btn-outline-secondary', store.supported ? 'Disable' : 'Enable');
      toggle.type = 'button';
      toggle.addEventListener('click', async () => {
        toggle.disabled = true;
        try {
          await PP.api('/admin/stores/' + encodeURIComponent(store.id), { method: 'PUT', body: { supported: !store.supported } });
          await Promise.all([loadStores(), loadSummary()]);
        } catch (error) {
          toggle.disabled = false;
          PP.showAlert(pageAlert, error.message);
        }
      });
      item.appendChild(toggle);
      list.appendChild(item);
    }
  }

  document.getElementById('form-store').addEventListener('submit', async (event) => {
    event.preventDefault();
    const name = document.getElementById('store-name').value.trim();
    const domain = document.getElementById('store-domain').value.trim();
    const currency = document.getElementById('store-currency').value.trim();
    if (!name || !domain) {
      PP.showAlert(pageAlert, 'Enter the store name and its domain.');
      return;
    }
    try {
      const added = await PP.api('/admin/stores', { method: 'POST', body: { name: name, domain: domain, currency: currency } });
      PP.showAlert(pageAlert, 'Store added: ' + added.name + ' (' + added.domain + ').', 'success');
      event.target.reset();
      document.getElementById('store-currency').value = 'PKR';
      await Promise.all([loadStores(), loadSummary()]);
    } catch (error) {
      PP.showAlert(pageAlert, error.message); // e.g. "A store with this domain already exists"
    }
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

  loadFlagged();
  loadStores();
  loadSummary();
})();
