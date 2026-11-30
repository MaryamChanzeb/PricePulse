// Product page: price history chart (FR-34), verdict with reason (FR-21) and the alert target (FR-24, FR-27).
// Wireframe Screen 3.
(function () {
  'use strict';

  const current = PP.requireLogin('SHOPPER');
  if (!current) {
    return;
  }
  PP.setupNavbar(current);
  const pageAlert = document.getElementById('page-alert');
  const productId = new URLSearchParams(window.location.search).get('id');
  let chart = null;
  let watchItem = null;

  if (!productId || !/^\d+$/.test(productId)) {
    document.getElementById('product-title').textContent = 'Product not found';
    PP.showAlert(pageAlert, 'This link has no valid product number. Open a product from your watchlist.');
    return;
  }

  // ---------- history and chart ----------

  async function loadHistory(days) {
    let history;
    try {
      history = await PP.api('/products/' + productId + '/history?days=' + days);
    } catch (error) {
      document.getElementById('product-title').textContent = error.status === 404 ? 'Product not found' : 'Price Pulse';
      PP.showAlert(pageAlert, error.message);
      return;
    }
    document.getElementById('product-title').textContent = history.title;
    document.title = history.title + ' - Price Pulse';
    document.getElementById('product-store').textContent = history.storeName;
    const link = document.getElementById('product-link');
    const url = PP.safeUrl(history.url);
    link.hidden = !url;
    if (url) {
      link.href = url;
    }
    document.getElementById('product-stats').textContent =
      'Observations used: ' + history.acceptedCount + ' accepted, ' + history.flaggedCount + ' flagged. ' +
      'Last seen: ' + PP.timeAgo(history.lastSeen) + '.';
    drawChart(history.points);
  }

  function drawChart(points) {
    document.getElementById('history-empty').hidden = points.length > 0;
    const labels = [];
    const prices = [];
    let latestClaimed = null;
    for (const point of points) {
      labels.push(new Date(point.observedAt).toLocaleDateString('en-GB', { day: 'numeric', month: 'short' }));
      prices.push(Number(point.price));
      if (point.claimedOriginalPrice !== null) {
        latestClaimed = Number(point.claimedOriginalPrice);
      }
    }
    const datasets = [{
      label: 'Price (Rs)', data: prices, borderColor: '#0F766E', backgroundColor: '#0F766E',
      tension: 0.2, pointRadius: 3
    }];
    if (latestClaimed !== null) {
      // The dashed line of the wireframe: the "was" price the store claims
      datasets.push({
        label: 'Claimed original: ' + PP.rupees(latestClaimed), data: prices.map(() => latestClaimed),
        borderColor: '#DC2626', borderDash: [6, 6], pointRadius: 0, fill: false
      });
    }
    if (!window.Chart) {
      document.getElementById('history-empty').hidden = false;
      document.getElementById('history-empty').textContent = 'The chart library could not be loaded (no internet?).';
      return;
    }
    if (chart) {
      chart.destroy();
    }
    chart = new window.Chart(document.getElementById('history-chart'), {
      type: 'line',
      data: { labels: labels, datasets: datasets },
      options: {
        responsive: true,
        maintainAspectRatio: false,
        plugins: { legend: { position: 'bottom' } },
        scales: { y: { ticks: { callback: (value) => PP.rupees(value) } } }
      }
    });
  }

  // ---------- verdict ----------

  async function loadVerdict() {
    let verdict;
    try {
      verdict = await PP.api('/products/' + productId + '/verdict');
    } catch (error) {
      return; // the history call already showed the message
    }
    const info = PP.verdictInfo(verdict.verdict);
    document.getElementById('verdict-panel').className = 'pp-verdict-panel ' + info.css;
    document.getElementById('verdict-word').textContent = 'VERDICT: ' + info.label.toUpperCase();
    document.getElementById('verdict-claimed').textContent = verdict.claimedDiscountPct !== null
      ? 'Store claims ' + PP.percent(verdict.claimedDiscountPct) + ' off.' : 'The store shows no "was" price.';
    document.getElementById('verdict-real').textContent = verdict.realDiscountPct !== null
      ? 'Real discount: ' + PP.percent(verdict.realDiscountPct) + ' (vs 30 day median).' : '';
    document.getElementById('verdict-reason').textContent = verdict.reason;
    const early = verdict.verdict === 'NOT_ENOUGH_DATA' ? verdict.earlyTracking : null;
    if (early) {
      // Cold start: early, LOW-confidence look while the history is still short
      const looks = { LOOKS_SUSPICIOUS: 'discount looks suspicious', LOOKS_FAIR: 'discount looks fair so far',
        NO_DISCOUNT_CLAIMED: 'no discount claimed' };
      document.getElementById('verdict-word').textContent = 'EARLY TRACKING: ' + early.checks + '/' +
        early.checksNeeded + ' CHECKS - ' + (looks[early.assessment] || '').toUpperCase();
      document.getElementById('verdict-real').textContent = early.progress + ' (confidence: Low)';
      let text = early.reason;
      if (early.cheapestElsewhere) {
        text += ' Lowest at another store: ' + early.cheapestElsewhere.storeName + ', ' +
          PP.rupees(early.cheapestElsewhere.latestPrice) + '.';
      }
      document.getElementById('verdict-reason').textContent = text;
    }
  }

  // ---------- alert target ----------

  function showTargetStatus() {
    const status = document.getElementById('target-status');
    if (!watchItem) {
      status.textContent = 'Not on your watchlist yet. Save a target to watch this product.';
    } else if (watchItem.alertArmed) {
      status.textContent = 'Status: armed (alerts once per drop).';
    } else {
      status.textContent = 'Status: alert sent. It re-arms when the price goes back above the target.';
    }
  }

  async function loadWatchItem() {
    try {
      const items = await PP.api('/watchlist');
      watchItem = items.find((item) => String(item.productId) === productId) || null;
    } catch (ignored) {
      watchItem = null;
    }
    if (watchItem) {
      document.getElementById('target-price').value = Number(watchItem.targetPrice);
    }
    showTargetStatus();
  }

  document.getElementById('form-target').addEventListener('submit', async (event) => {
    event.preventDefault();
    const target = Number(document.getElementById('target-price').value);
    if (!Number.isFinite(target) || target <= 0) {
      PP.showAlert(pageAlert, 'Target price must be greater than zero');
      return;
    }
    const save = document.getElementById('target-save');
    save.disabled = true;
    try {
      watchItem = watchItem
        ? await PP.api('/watchlist/' + encodeURIComponent(watchItem.id), { method: 'PUT', body: { targetPrice: target } })
        : await PP.api('/watchlist', { method: 'POST', body: { productId: Number(productId), targetPrice: target } });
      PP.showAlert(pageAlert, 'Saved. You will get one alert when the price is at or below ' + PP.rupees(target) + '.', 'success');
      showTargetStatus();
    } catch (error) {
      PP.showAlert(pageAlert, error.message); // e.g. "Watchlist limit reached (20)"
    } finally {
      save.disabled = false;
    }
  });

  for (const button of document.querySelectorAll('[data-days]')) {
    button.addEventListener('click', () => {
      for (const other of document.querySelectorAll('[data-days]')) {
        other.classList.toggle('active', other === button);
      }
      loadHistory(Number(button.getAttribute('data-days')));
    });
  }

  loadHistory(30);
  loadVerdict();
  loadWatchItem();
  PPNotifications.start(() => { loadVerdict(); loadWatchItem(); });
})();
