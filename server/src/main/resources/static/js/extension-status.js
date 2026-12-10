// Dashboard Home: is the extension installed and connected to this account? One click connects it.
(function () {
  'use strict';

  const current = PP.session('SHOPPER');
  const box = document.getElementById('ext-status');
  if (!box || !current.token) {
    return;
  }
  const title = document.getElementById('ext-status-title');
  const text = document.getElementById('ext-status-text');
  const connect = document.getElementById('ext-connect');
  const help = document.getElementById('ext-help');
  const email = (current.user && current.user.email) || '';

  function show(state, heading, detail) {
    box.dataset.state = state;
    title.textContent = heading;
    text.textContent = detail;
  }

  async function check(first) {
    const status = first ? await PPExtension.synced : await PPExtension.status();
    connect.hidden = true;
    help.hidden = false;
    if (!status) {
      show('missing', 'Add the Price Pulse extension to Chrome', 'It tracks prices while you shop and shows the verdict beside the price.');
      return;
    }
    if (status.loggedIn && status.email && status.email.toLowerCase() === email.toLowerCase()) {
      show('ready', status.autoConnected ? 'Extension connected to your account' : 'Extension connected',
        'Tracking as ' + email + (status.autoConnected ? ', logged in from this website. ' : '. ') + 'Alerts are e-mailed from pricepulse.pk@gmail.com.');
      help.hidden = true;
      return;
    }
    show('half', 'Extension installed, not connected to this account',
      status.loggedIn ? 'It is logged in as ' + status.email + '. Connect it to ' + email + '.' : 'Connect it so your history and alerts follow you.');
    connect.hidden = false;
  }

  connect.addEventListener('click', async () => {
    PP.busy(connect, true);
    const reply = await PPExtension.connect();
    PP.busy(connect, false);
    if (reply && reply.ok) {
      PP.toast('The extension now uses this account.', 'success', 'Extension connected');
      check();
    } else {
      PP.toast((reply && reply.message) || 'Please try again.', 'warning', 'Not connected');
    }
  });
  check(true);
})();
