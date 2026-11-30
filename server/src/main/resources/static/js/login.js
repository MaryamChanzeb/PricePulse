// Login and sign-up page (FR-01 to FR-05, wireframe Screen 1).
(function () {
  'use strict';

  const PASSWORD_RULE = /^(?=.*\d).{8,}$/;
  const EMAIL_SHAPE = /^[^@\s]+@[^@\s]+\.[^@\s]+$/;
  const message = document.getElementById('login-message');

  // Already logged in: go straight to this user's dashboard.
  const current = PP.session();
  if (current.token && current.user) {
    window.location.replace(current.user.dashboardPath || 'dashboard.html');
    return;
  }
  if (new URLSearchParams(window.location.search).has('expired')) {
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

  function setBusy(form, busy) {
    for (const element of form.elements) {
      element.disabled = busy;
    }
  }

  // After login or sign-up the server says where this user belongs (User.getDashboardPath(), SDS 3.1).
  function finish(auth) {
    PP.saveSession(auth);
    window.location.href = auth.dashboardPath || 'dashboard.html';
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
