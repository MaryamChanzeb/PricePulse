// Live notifications for the dashboard (FR-30 to FR-32).
//
// The server keeps a Server-Sent Events stream open (GET /api/notifications/stream). The browser's own
// EventSource cannot send the Authorization header, so the stream is read with fetch() and a reader:
// each event is "event: <name>\ndata: <json>\n\n". If the connection drops, it reconnects after 5 seconds.

const PPNotifications = (function () {
  'use strict';

  const RECONNECT_MS = 5000;
  let unread = 0;
  let onNewNotification = null;
  const countListeners = [];

  // The unread number appears in the navigation bar and, on the dashboard, in the Alerts tab and a summary tile.
  function setCount(count) {
    unread = Math.max(0, Number(count) || 0);
    const badge = document.getElementById('nav-bell-count');
    if (badge) {
      badge.textContent = String(unread);
      badge.hidden = unread === 0;
      badge.classList.toggle('pulse', unread > 0);
    }
    const readAll = document.getElementById('notifications-read-all');
    if (readAll) {
      readAll.hidden = unread === 0;
    }
    const menuDot = document.getElementById('nav-toggler-dot'); // phone: the closed menu button shows unread alerts
    if (menuDot) {
      menuDot.hidden = unread === 0;
    }
    for (const listener of countListeners) {
      listener(unread);
    }
  }

  function onCount(listener) {
    countListeners.push(listener);
    listener(unread);
  }

  // ---------- the live stream ----------

  function dispatch(rawEvent) {
    let eventName = 'message';
    const dataLines = [];
    for (const line of rawEvent.split('\n')) {
      if (line.startsWith(':')) {
        continue; // keep-alive comment
      }
      if (line.startsWith('event:')) {
        eventName = line.slice(6).trim();
      } else if (line.startsWith('data:')) {
        dataLines.push(line.slice(5).replace(/^ /, ''));
      }
    }
    if (dataLines.length === 0) {
      return;
    }
    let data;
    try {
      data = JSON.parse(dataLines.join('\n'));
    } catch (notJson) {
      return;
    }
    if (eventName === 'unread-count') {
      setCount(data.count);
    } else if (eventName === 'notification') {
      setCount(unread + 1);
      showToast(data.message);
      if (onNewNotification) {
        onNewNotification(data);
      }
    }
  }

  async function connect() {
    const token = PP.session().token;
    if (!token) {
      return;
    }
    try {
      const response = await fetch('/api/notifications/stream', {
        headers: { 'Authorization': 'Bearer ' + token, 'Accept': 'text/event-stream' }
      });
      if (response.status === 401) {
        PP.logout();
        return;
      }
      if (!response.ok || !response.body) {
        throw new Error('Stream answered ' + response.status);
      }
      setLiveStatus(true);
      const reader = response.body.getReader();
      const decoder = new TextDecoder();
      let buffer = '';
      while (true) {
        const { value, done } = await reader.read();
        if (done) {
          break;
        }
        buffer += decoder.decode(value, { stream: true }).replace(/\r\n/g, '\n');
        let end = buffer.indexOf('\n\n');
        while (end >= 0) {
          dispatch(buffer.slice(0, end));
          buffer = buffer.slice(end + 2);
          end = buffer.indexOf('\n\n');
        }
      }
    } catch (dropped) {
      // server restarted or offline: fall through and retry
    }
    setLiveStatus(false);
    setTimeout(connect, RECONNECT_MS);
  }

  function setLiveStatus(live) {
    const status = document.getElementById('live-status');
    if (status) {
      status.textContent = live ? 'Live alerts on' : 'Reconnecting...';
    }
    const dot = document.getElementById('live-dot');
    if (dot) {
      dot.classList.toggle('on', live);
    }
  }

  // ---------- toast for a new alert ----------

  function showToast(message) {
    const container = document.getElementById('toast-area');
    if (!container || !window.bootstrap) {
      return;
    }
    const toast = PP.el('div', 'toast align-items-center bg-white border-warning');
    toast.setAttribute('role', 'status');
    toast.setAttribute('aria-live', 'polite');
    const row = PP.el('div', 'd-flex');
    const body = PP.el('div', 'toast-body');
    body.appendChild(PP.el('strong', 'd-block', 'Price alert'));
    body.appendChild(PP.el('span', null, message));
    const close = PP.el('button', 'btn-close me-2 m-auto');
    close.type = 'button';
    close.setAttribute('data-bs-dismiss', 'toast');
    close.setAttribute('aria-label', 'Close');
    row.append(body, close);
    toast.appendChild(row);
    container.appendChild(toast);
    toast.addEventListener('hidden.bs.toast', () => toast.remove());
    new window.bootstrap.Toast(toast, { delay: 8000 }).show();
  }

  // ---------- notifications panel (FR-32) ----------

  async function loadList() {
    const list = document.getElementById('notifications-list');
    const empty = document.getElementById('notifications-empty');
    list.replaceChildren();
    let notifications;
    try {
      notifications = await PP.api('/notifications');
    } catch (error) {
      list.appendChild(PP.el('li', 'list-group-item text-danger', error.message));
      return;
    }
    empty.hidden = notifications.length > 0;
    for (const notification of notifications) {
      const item = PP.el('li', 'list-group-item pp-notification' + (notification.read ? '' : ' unread'));
      item.appendChild(PP.el('div', 'pp-notification-text', notification.message));
      item.appendChild(PP.el('small', 'pp-muted d-block', PP.timeAgo(notification.createdAt)));
      const link = PP.el('a', 'small me-3', 'View product');
      link.href = 'product.html?id=' + encodeURIComponent(notification.productId);
      item.appendChild(link);
      if (!notification.read) {
        const button = PP.el('button', 'btn btn-sm btn-outline-pp mt-1', 'Mark as read');
        button.type = 'button';
        button.addEventListener('click', async () => {
          button.disabled = true;
          try {
            await PP.api('/notifications/' + encodeURIComponent(notification.id) + '/read', { method: 'PUT' });
            item.classList.remove('unread');
            button.remove();
            setCount(unread - 1);
          } catch (error) {
            button.disabled = false;
            item.appendChild(PP.el('div', 'small text-danger', error.message));
          }
        });
        item.appendChild(button);
      }
      list.appendChild(item);
    }
  }

  // Call once per page. callback(notification) runs for each new live alert (e.g. to refresh the watchlist).
  async function start(callback) {
    onNewNotification = callback || null;
    const panel = document.getElementById('notifications-panel');
    if (panel) {
      panel.addEventListener('show.bs.offcanvas', loadList);
    }
    const readAll = document.getElementById('notifications-read-all');
    if (readAll) {
      readAll.addEventListener('click', async () => {
        PP.busy(readAll, true);
        try {
          await PP.api('/notifications/read-all', { method: 'PUT' });
          setCount(0);
          await loadList();
        } catch (error) {
          PP.toast(error.message, 'danger');
        }
        PP.busy(readAll, false);
        readAll.hidden = unread === 0;
      });
    }
    try {
      const result = await PP.api('/notifications/unread-count');
      setCount(result.count);
    } catch (ignored) {
      setCount(0);
    }
    connect();
  }

  return { start, onCount, setCount };
})();
