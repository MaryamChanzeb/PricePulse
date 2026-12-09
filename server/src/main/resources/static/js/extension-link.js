// Talks to the Price Pulse extension from the web pages (landing page and dashboard).
// The extension's small site-bridge.js runs only on Price Pulse's own pages and answers window messages:
//   status  -> { installed, version, loggedIn, email }
//   connect -> logs the extension in with the account of this page (the extension checks the token with the server)
// No extension installed: nobody answers, and status() resolves with null after a short wait.
const PPExtension = (function () {
  'use strict';

  const FROM_PAGE = 'pricepulse-site';
  const FROM_EXTENSION = 'pricepulse-extension';
  const WAIT_MS = 800;
  let counter = 0;

  function ask(type, data, waitMs) {
    return new Promise((resolve) => {
      const id = 'q' + Date.now() + '-' + (counter++);
      const timer = setTimeout(() => { window.removeEventListener('message', listen); resolve(null); }, waitMs || WAIT_MS);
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

  return { status: status, connect: connect };
})();
