// Public landing page: no login needed. Shows the right account buttons, a live preview of the sample store
// (public data only) and whether the extension is installed and connected.
(function () {
  'use strict';

  const shopper = PP.session('SHOPPER');
  const admin = PP.session('ADMIN');
  const loggedIn = !!(shopper.token && shopper.user);

  // ---------- account buttons ----------

  const account = document.getElementById('nav-account');
  if (loggedIn || admin.token) {
    const user = loggedIn ? shopper.user : admin.user;
    const open = PP.el('a', 'btn btn-sm btn-pp', loggedIn ? 'Open dashboard' : 'Open admin portal');
    open.href = loggedIn ? 'dashboard.html' : 'admin.html';
    account.replaceChildren(PP.el('span', 'navbar-text small pp-user-chip', user && user.name ? user.name : 'Logged in'), open);
  }
  for (const element of document.querySelectorAll('[data-logged-in]')) {
    element.hidden = !loggedIn;
  }
  for (const element of document.querySelectorAll('[data-logged-out]')) {
    element.hidden = loggedIn;
  }

  // Private parts of the site: logged out, go to the login page with a clear reason and come back afterwards.
  for (const link of document.querySelectorAll('[data-private]')) {
    if (!loggedIn) {
      const target = link.getAttribute('href');
      link.href = 'login.html?next=' + encodeURIComponent(target) + '&why=' + encodeURIComponent(link.dataset.private);
    }
  }

  // ---------- live sample store ----------

  const STAGE_WORDS = { REGULAR: 'No sale', RAISED: 'Price raised', SALE: 'On sale' };

  function sampleCard(product) {
    const card = PP.el('a', 'pp-card pp-zaydan-card pp-landing-product');
    card.href = product.page;
    card.target = '_blank';
    card.rel = 'noopener';
    const frame = PP.el('span', 'pp-zaydan-image');
    const image = PP.el('img');
    image.src = product.image;
    image.alt = product.title;
    image.loading = 'lazy';
    image.width = 300;
    image.height = 300;
    image.addEventListener('error', () => {
      if (image.getAttribute('src') !== product.fallbackImage) {
        image.src = product.fallbackImage;
      }
    });
    frame.appendChild(image);
    const body = PP.el('span', 'd-block p-3');
    body.appendChild(PP.el('strong', 'd-block', product.title));
    const price = PP.el('span', 'd-block my-1', PP.rupees(product.price));
    if (product.wasPrice !== null) {
      price.append(' ', PP.el('s', 'pp-muted small', PP.rupees(product.wasPrice)));
    }
    body.appendChild(price);
    body.appendChild(product.stage === 'SALE' ? PP.verdictBadge(product.verdict)
      : PP.el('span', 'pp-pill pp-pill-muted', STAGE_WORDS[product.stage] || 'Tracked'));
    card.append(frame, body);
    return card;
  }

  async function loadSample() {
    const box = document.getElementById('sample-products');
    try {
      const store = await PP.api('/sample-store', { auth: false });
      box.replaceChildren(...store.products.slice(0, 4).map(sampleCard));
      if (store.products.length === 0) {
        box.replaceChildren(PP.el('p', 'pp-muted mb-0', 'The sample store is being prepared. Try again in a minute.'));
      }
    } catch (error) {
      box.replaceChildren(PP.el('p', 'pp-muted mb-0', 'The sample store could not load right now.'));
    }
  }

  // ---------- extension ----------

  const title = document.getElementById('ext-status-title');
  const text = document.getElementById('ext-status-text');
  const box = document.getElementById('ext-status');
  const connect = document.getElementById('ext-connect');

  function show(state, heading, detail) {
    box.dataset.state = state;
    title.textContent = heading;
    text.textContent = detail;
  }

  async function checkExtension() {
    const status = await PPExtension.status();
    connect.hidden = true;
    if (!status) {
      show('missing', 'The extension is not installed in this browser',
        'Follow the four steps below. This box turns green when Chrome has the extension.');
      return;
    }
    if (status.loggedIn && loggedIn && status.email && shopper.user.email
        && status.email.toLowerCase() === shopper.user.email.toLowerCase()) {
      show('ready', 'The extension is installed and connected', 'Connected as ' + status.email + '. Prices are tracked while you shop.');
      return;
    }
    if (!loggedIn) {
      show('half', 'The extension is installed', status.loggedIn
        ? 'It is logged in as ' + status.email + '. Log in here to see your dashboard.'
        : 'Log in or sign up, then connect it to your account.');
      return;
    }
    show('half', 'The extension is installed but not connected to this account',
      status.loggedIn ? 'It is logged in as ' + status.email + '.' : 'Connect it so your alerts and history follow you.');
    connect.hidden = false;
  }

  connect.addEventListener('click', async () => {
    PP.busy(connect, true);
    const reply = await PPExtension.connect();
    PP.busy(connect, false);
    if (reply && reply.ok) {
      await checkExtension();
    } else {
      show('half', 'Could not connect the extension', (reply && reply.message) || 'Please try again.');
      connect.hidden = false;
    }
  });

  loadSample();
  checkExtension();
})();
