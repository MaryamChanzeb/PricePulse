// Product page: price history chart (FR-34), verdict with reason and confidence (FR-21), the alert target
// (FR-24, FR-27), the same product at other stores with the best price, CSV download and a shareable deal card.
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
  let history = null;   // last answer of /history
  let verdict = null;   // last answer of /verdict

  if (!productId || !/^\d+$/.test(productId)) {
    document.getElementById('product-title').textContent = 'Product not found';
    PP.showAlert(pageAlert, 'This link has no valid product number. Open a product from your watchlist.');
    return;
  }

  // ---------- history and chart ----------

  async function loadHistory(days) {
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
    document.getElementById('btn-history-csv').disabled = history.points.length === 0;
    drawChart(history.points, days);
    loadCompare();
    updateShareButton();
  }

  // Highest and lowest prices of the period get a marker; the claimed "was" price is a dashed red line.
  function drawChart(points, days) {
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
    const stats = document.getElementById('chart-stats');
    stats.replaceChildren();
    let highIndex = -1;
    let lowIndex = -1;
    if (prices.length > 0) {
      const high = Math.max(...prices);
      const low = Math.min(...prices);
      highIndex = prices.lastIndexOf(high);
      lowIndex = prices.lastIndexOf(low);
      const add = (label, value) => {
        const part = PP.el('span', null, label + ' ');
        part.appendChild(PP.el('b', null, value));
        stats.appendChild(part);
      };
      add('Lowest:', PP.rupees(low));
      add('Highest:', PP.rupees(high));
      add('Now:', PP.rupees(prices[prices.length - 1]));
      if (latestClaimed !== null) {
        add('Claimed "was":', PP.rupees(latestClaimed));
      }
      document.getElementById('history-chart').setAttribute('aria-label', 'Price history of the last ' + days
        + ' days: ' + prices.length + ' prices, lowest ' + PP.rupees(low) + ', highest ' + PP.rupees(high) + '.');
    }

    const pointColor = prices.map((_, index) => index === lowIndex ? '#16A34A' : index === highIndex ? '#DC2626' : '#0F766E');
    const pointSize = prices.map((_, index) => index === lowIndex || index === highIndex ? 6 : 3);
    const datasets = [{
      label: 'Price (Rs)', data: prices, borderColor: '#0F766E', backgroundColor: 'rgba(15, 118, 110, .10)',
      fill: true, tension: 0.25, pointRadius: pointSize, pointHoverRadius: 7,
      pointBackgroundColor: pointColor, pointBorderColor: pointColor
    }];
    if (latestClaimed !== null) {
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
    const reduceMotion = window.matchMedia('(prefers-reduced-motion: reduce)').matches;
    chart = new window.Chart(document.getElementById('history-chart'), {
      type: 'line',
      data: { labels: labels, datasets: datasets },
      options: {
        responsive: true,
        maintainAspectRatio: false,
        animation: reduceMotion ? false : { duration: 300 },
        interaction: { mode: 'index', intersect: false },
        plugins: {
          legend: { position: 'bottom' },
          tooltip: {
            callbacks: {
              label: (context) => context.dataset.label.startsWith('Claimed')
                ? 'Claimed "was" price: ' + PP.rupees(context.parsed.y)
                : 'Price: ' + PP.rupees(context.parsed.y)
                  + (context.dataIndex === lowIndex ? ' (lowest)' : context.dataIndex === highIndex ? ' (highest)' : '')
            }
          }
        },
        scales: { y: { ticks: { callback: (value) => PP.rupees(value) } } }
      }
    });
  }

  document.getElementById('btn-history-csv').addEventListener('click', () => {
    if (!history) {
      return;
    }
    const rows = [['Date and time', 'Price (Rs)', 'Claimed original price (Rs)', 'Discount badge shown']];
    for (const point of history.points) {
      rows.push([new Date(point.observedAt).toISOString(), point.price, point.claimedOriginalPrice,
        point.discountBadgeShown ? 'yes' : 'no']);
    }
    PP.downloadCsv('pricepulse-history-' + productId + '-' + history.days + 'days.csv', rows);
    PP.toast(history.points.length + ' prices exported.', 'success', 'CSV ready');
  });

  // ---------- verdict, confidence and deal card ----------

  async function loadVerdict() {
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

    const confidenceBox = document.getElementById('verdict-confidence');
    const badge = PP.confidenceBadge(verdict.confidence);
    confidenceBox.replaceChildren(...(badge ? [badge] : []));
    const signals = document.getElementById('verdict-signals');
    const signalTexts = verdict.confidence && verdict.verdict !== 'NOT_ENOUGH_DATA' ? verdict.confidence.signals : [];
    signals.replaceChildren(...signalTexts.map((text) => PP.el('li', null, text)));
    signals.hidden = signalTexts.length === 0;

    const early = verdict.verdict === 'NOT_ENOUGH_DATA' ? verdict.earlyTracking : null;
    if (early) {
      // Cold start: early, LOW-confidence look while the history is still short
      const looks = { LOOKS_SUSPICIOUS: 'discount looks suspicious', LOOKS_FAIR: 'discount looks fair so far',
        NO_DISCOUNT_CLAIMED: 'no discount claimed' };
      document.getElementById('verdict-panel').className = 'pp-verdict-panel pp-verdict-early';
      document.getElementById('verdict-word').textContent = 'TRACKING AUTOMATICALLY: DAY ' + early.day + ' - ' + (looks[early.assessment] || '').toUpperCase();
      document.getElementById('verdict-real').textContent = early.progress;
      let text = early.reason;
      if (early.cheapestElsewhere) {
        text += ' Lowest at another store: ' + early.cheapestElsewhere.storeName + ', ' +
          PP.rupees(early.cheapestElsewhere.latestPrice) + '.';
      }
      document.getElementById('verdict-reason').textContent = text;
    }
    showSaleStory(verdict.saleStory);
    updateShareButton();
  }

  // Earlier price -> raised price (only when it was raised) -> sale price -> what the store claims, with dates.
  function showSaleStory(story) {
    document.getElementById('sale-story').hidden = !story;
    if (!story) {
      return;
    }
    const day = (iso) => new Date(iso).toLocaleDateString('en-GB', { day: 'numeric', month: 'short', year: 'numeric' });
    const steps = [['Price before the sale', PP.rupees(story.earlierPrice), day(story.earlierAt), '']];
    if (story.peakPrice !== null) {
      steps.push(['Raised before the sale to', PP.rupees(story.peakPrice), day(story.peakAt), 'pp-story-up']);
    }
    steps.push(['Sale price', PP.rupees(story.salePrice), 'since ' + day(story.saleSince), 'pp-story-sale']);
    if (story.claimedPct !== null) {
      steps.push(['Store claims', PP.percent(story.claimedPct) + ' off', 'was ' + PP.rupees(story.claimedPrice), 'pp-story-claim']);
    }
    document.getElementById('sale-story-steps').replaceChildren(...steps.map(([label, value, note, css]) => {
      const item = PP.el('li', css);
      item.append(PP.el('span', 'pp-story-label', label), PP.el('strong', null, value), PP.el('span', 'pp-story-label', note));
      return item;
    }));
    document.getElementById('sale-story-text').textContent = story.summary;
    const real = Number(story.realPct);
    document.getElementById('verdict-real').textContent = 'Against the price before the sale: ' +
      (real > 0 ? PP.percent(real) + ' cheaper.' : real < 0 ? PP.percent(-real) + ' more expensive.' : 'no cheaper.');
    const ninetyDays = document.querySelector('[data-days="90"]');
    if (Date.now() - new Date(story.earlierAt).getTime() > 29 * 864e5 && !ninetyDays.classList.contains('active')) {
      ninetyDays.click(); // the chart must show the price the story starts with
    }
  }

  function updateShareButton() {
    document.getElementById('btn-share').hidden = !(verdict && history && verdict.verdict !== 'NOT_ENOUGH_DATA'
      && history.points.length > 0);
  }

  document.getElementById('btn-share').addEventListener('click', async (event) => {
    const button = event.currentTarget;
    const latest = history.points[history.points.length - 1];
    PP.busy(button, true);
    try {
      const result = await PP.shareDeal({
        verdict: verdict.verdict, title: history.title, storeName: history.storeName, price: latest.price,
        realDiscountPct: verdict.realDiscountPct, claimedDiscountPct: verdict.claimedDiscountPct,
        confidence: verdict.confidence, url: history.url
      });
      if (result === 'copied') {
        PP.toast('The deal card is on your clipboard. Paste it in any chat.', 'success', 'Copied');
      }
    } catch (failed) {
      PP.toast('Could not share or copy the deal card in this browser.', 'warning');
    }
    PP.busy(button, false);
  });

  // ---------- other stores ----------

  let compareShown = false;

  function loadCompare() {
    if (compareShown || !history) {
      return;
    }
    compareShown = true;
    const latest = history.points.length > 0 ? history.points[history.points.length - 1].price : null;
    PPCompare.load(document.getElementById('compare-box'), { productId: Number(productId), title: history.title,
      storeName: history.storeName, price: latest, url: history.url });
  }

  // ---------- alert target ----------

  function showTargetStatus() {
    const status = document.getElementById('target-status');
    if (!watchItem) {
      status.textContent = 'Tracked automatically. Save a target only if you want a price alert.';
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
    PP.busy(save, true);
    try {
      watchItem = watchItem
        ? await PP.api('/watchlist/' + encodeURIComponent(watchItem.id), { method: 'PUT', body: { targetPrice: target } })
        : await PP.api('/watchlist', { method: 'POST', body: { productId: Number(productId), targetPrice: target } });
      PP.showAlert(pageAlert, null);
      PP.toast('You will get one alert when the price is at or below ' + PP.rupees(target) + '.', 'success', 'Target saved');
      showTargetStatus();
    } catch (error) {
      PP.showAlert(pageAlert, error.message); // e.g. "Watchlist limit reached (20)"
    } finally {
      PP.busy(save, false);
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

  // The Sample Store's prices change while somebody presents it: keep its page up to date.
  setInterval(async () => {
    if (!history || !/\(Sample Store\)$/.test(history.storeName) || document.visibilityState !== 'visible') {
      return;
    }
    try {
      const latest = await PP.api('/products/latest?ids=' + encodeURIComponent(productId));
      const shown = history.points[history.points.length - 1];
      if (latest.length > 0 && (!shown || latest[0].observedAt !== shown.observedAt)) {
        loadHistory(history.days);
        loadVerdict();
      }
    } catch (ignored) {
      // try again next time
    }
  }, 5000);
})();
