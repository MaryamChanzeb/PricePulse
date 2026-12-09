// Login and sign-up page (FR-01 to FR-05, wireframe Screen 1).
(function () {
  'use strict';

  const PASSWORD_RULE = /^(?=.*\d).{8,}$/;
  const EMAIL_SHAPE = /^[^@\s]+@[^@\s]+\.[^@\s]+$/;
  const message = document.getElementById('login-message');

  const params = new URLSearchParams(window.location.search);
  // Where to go after login, e.g. "dashboard.html#alerts". Only pages of this site, never another address.
  const SAFE_NEXT = /^(dashboard|product)\.html(\?id=\d+)?(#[a-z]+)?$/;
  const next = SAFE_NEXT.test(params.get('next') || '') ? params.get('next') : null;
  const forAdmin = params.get('next') === 'admin.html'; // sent here by the admin page: only an admin login counts

  function destination(user) {
    if (next && user && user.role === 'SHOPPER') {
      return next;
    }
    return (user && user.dashboardPath) || 'dashboard.html';
  }

  // Opened by the extension ("Open full watchlist"): the extension hands over the shopper's login, so they are
  // not asked for their password a second time. It writes the session into this page's storage and a marker.
  if (params.get('from') === 'extension') {
    PP.showAlert(message, 'Opening your dashboard from the Price Pulse extension…', 'info');
    const started = Date.now();
    const timer = setInterval(() => {
      const handedOver = localStorage.getItem(PP.HANDOVER_KEY);
      const current = PP.session();
      if (handedOver && Number(handedOver) >= started - 60000 && current.token && current.user) {
        clearInterval(timer);
        localStorage.removeItem(PP.HANDOVER_KEY);
        window.location.replace(destination(current.user));
      } else if (Date.now() - started > 5000) {
        clearInterval(timer); // no hand-over: log in normally
        PP.showAlert(message, 'Please log in to open your dashboard.', 'info');
      }
    }, 200);
  } else {
    // Already logged in: go straight to this user's dashboard (or the page that was asked for).
    const shopper = PP.session('SHOPPER');
    const admin = PP.session('ADMIN');
    const current = forAdmin || (!shopper.token && !next) ? admin : shopper;
    if (current.token) {
      window.location.replace(destination(current.user));
      return;
    }
    if (forAdmin) {
      PP.showAlert(message, 'Log in with an admin account to open the admin portal.', 'info');
    }
  }
  // Sent here from a private page (for example "your watchlist" on the landing page): say why.
  const why = (params.get('why') || '').replace(/[^\w ]/g, '').slice(0, 40);
  if (why && !params.has('expired')) {
    PP.showAlert(message, 'Log in to see ' + why + '. New here? Sign up, it is free.', 'info');
  } else if (next && !params.has('expired') && !params.has('from')) {
    PP.showAlert(message, 'Log in to continue.', 'info');
  }
  if (params.has('expired')) {
    PP.showAlert(message, 'Your session has ended. Please log in again.', 'warning');
  }

  function showTab(name) {
    const login = name === 'login';
    document.getElementById('tab-login').classList.toggle('active', login);
    document.getElementById('tab-signup').classList.toggle('active', !login);
    document.getElementById('tab-login').setAttribute('aria-selected', String(login));
    document.getElementById('tab-signup').setAttribute('aria-selected', String(!login));
    document.getElementById('form-login').hidden = !login;
    document.getElementById('form-signup').hidden = login;
    PP.showAlert(message, null);
  }

  if (params.get('tab') === 'signup') {
    setTimeout(() => showTab('signup'), 0);
  }

  function setBusy(form, busy) {
    for (const element of form.elements) {
      element.disabled = busy;
    }
  }

  // After login or sign-up the server says where this user belongs (User.getDashboardPath(), SDS 3.1).
  function finish(auth) {
    PP.saveSession(auth);
    window.location.href = destination(auth);
  }

  async function submit(form, path, body) {
    PP.showAlert(message, null);
    setBusy(form, true);
    try {
      finish(await PP.api(path, { method: 'POST', body: body, auth: false }));
    } catch (error) {
      PP.showAlert(message, error.message); // e.g. "Invalid email or password"
      setBusy(form, false);
    }
  }

  document.getElementById('form-login').addEventListener('submit', (event) => {
    event.preventDefault();
    const email = document.getElementById('login-email').value.trim();
    const password = document.getElementById('login-password').value;
    if (!email || !password) {
      PP.showAlert(message, 'Enter your email and password.');
      return;
    }
    submit(event.target, '/auth/login', { email: email, password: password });
  });

  document.getElementById('form-signup').addEventListener('submit', (event) => {
    event.preventDefault();
    const name = document.getElementById('signup-name').value.trim();
    const email = document.getElementById('signup-email').value.trim();
    const password = document.getElementById('signup-password').value;
    if (!name) {
      PP.showAlert(message, 'Name is required');
      return;
    }
    if (!EMAIL_SHAPE.test(email)) {
      PP.showAlert(message, 'Enter a valid email address');
      return;
    }
    if (!PASSWORD_RULE.test(password)) {
      PP.showAlert(message, 'Password must have at least 8 characters and at least one digit');
      return;
    }
    submit(event.target, '/auth/signup', { name: name, email: email, password: password });
  });

  for (const [box, input] of [['login-show', 'login-password'], ['signup-show', 'signup-password']]) {
    document.getElementById(box).addEventListener('change', (event) => {
      document.getElementById(input).type = event.target.checked ? 'text' : 'password';
    });
  }
  document.getElementById('tab-login').addEventListener('click', () => showTab('login'));
  document.getElementById('tab-signup').addEventListener('click', () => showTab('signup'));
})();
