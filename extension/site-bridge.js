// Runs ONLY on Price Pulse's own web pages (manifest.json), never on shops. Lets the landing page and the dashboard
// ask whether the extension is installed and connected, and connect it to the account logged in on the page.
// It answers only messages from the page itself (same window, same origin) and passes them to background.js,
// which checks the token with the server before it is used.
(function () {
  'use strict';

  const FROM_PAGE = 'pricepulse-site';
  const FROM_EXTENSION = 'pricepulse-extension';

  // Tells the page at once that the extension is installed, so it waits for an answer even while Chrome is still
  // waking the extension's background worker (that can take a few seconds after Chrome starts).
  document.documentElement.dataset.pricepulseExtension = chrome.runtime.getManifest().version;

  window.addEventListener('message', (event) => {
    const message = event.data;
    if (event.source !== window || event.origin !== window.location.origin || !message || message.source !== FROM_PAGE
        || typeof message.id !== 'string' || (message.type !== 'status' && message.type !== 'connect')) {
      return;
    }
    const request = message.type === 'status' ? { type: 'SITE_STATUS' }
      : { type: 'SITE_CONNECT', token: message.token, user: message.user };
    try {
      chrome.runtime.sendMessage(request, (reply) => {
        const answer = chrome.runtime.lastError || !reply ? { ok: false, message: 'The extension did not answer.' } : reply;
        const data = answer.ok ? answer.data : { message: answer.message };
        window.postMessage(Object.assign({ source: FROM_EXTENSION, id: message.id, ok: !!answer.ok }, data),
          window.location.origin);
      });
    } catch (extensionReloaded) {
      // the extension was reloaded: this page must be reloaded too; stay silent
    }
  });
})();
