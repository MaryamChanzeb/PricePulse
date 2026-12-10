// Talks to the Price Pulse extension from the web pages (landing page and dashboard).
// The extension's small site-bridge.js runs only on Price Pulse's own pages and answers window messages:
//   status  -> { installed, version, loggedIn, email }
//   connect -> logs the extension in with the account of this page (the extension checks the token with the server)
// No extension installed: nobody answers, and status() resolves with null after a short wait.
//
// Automatic sync: on every page that loads this file, a shopper who is logged in on the website is also logged in in
// the extension (when it is installed and not yet using this account), so nobody has to log in twice.
// PPExtension.synced resolves with the extension status after that step (null when it is not installed).
const PPExtension = (function () {
  'use strict';

  const FROM_PAGE = 'pricepulse-site';
  const FROM_EXTENSION = 'pricepulse-extension';
  const WAIT_MS = 800;            // no extension: nobody answers
  const WAIT_INSTALLED_MS = 6000; // the extension marked the page: its background worker may still be waking up
  let counter = 0;

  function ask(type, data, waitMs) {
    return new Promise((resolve) => {
      const id = 'q' + Date.now() + '-' + (counter++);
      const installed = !!document.documentElement.dataset.pricepulseExtension;
      const timer = setTimeout(() => { window.removeEventListener('message', listen); resolve(null); },
        Math.max(waitMs || 0, installed ? WAIT_INSTALLED_MS : WAIT_MS));
      function listen(event) {
        const reply = event.data;
        if (event.source !== window || event.origin !== window.location.origin || !reply
            || reply.source !== FROM_EXTENSION || reply.id !== id) {
          return;
        }
        clearTimeout(timer);
        window.removeEventListener('message', listen);
        resolve(reply);
      }
      window.addEventListener('message', listen);
      window.postMessage(Object.assign({ source: FROM_PAGE, type: type, id: id }, data || {}), window.location.origin);
    });
  }

  // null when the extension is not installed (or not enabled)
  function status() {
    return ask('status');
  }

  // Connects the extension to the shopper logged in on this page.
  function connect() {
    const current = PP.session('SHOPPER');
    if (!current.token || !current.user) {
      return Promise.resolve({ ok: false, message: 'Log in first.' });
    }
    return ask('connect', { token: current.token, user: { name: current.user.name, email: current.user.email,
      role: current.user.role } }, 8000).then((reply) => reply || { ok: false, message: 'The extension did not answer.' });
  }

  // Logs the extension in with the website's shopper account when it is logged out or uses another account.
  async function sync() {
    const current = PP.session('SHOPPER');
    const status = await ask('status');
    if (!status || !current.token || !current.user || !current.user.email) {
      return status;
    }
    if (status.loggedIn && String(status.email || '').toLowerCase() === String(current.user.email).toLowerCase()) {
      return status;
    }
    const reply = await connect();
    return reply && reply.ok ? Object.assign({}, status, { loggedIn: true, email: current.user.email, autoConnected: true })
      : Object.assign({}, status, { connectError: (reply && reply.message) || null });
  }

  const synced = sync().catch(() => null);

  return { status: status, connect: connect, synced: synced };
})();
