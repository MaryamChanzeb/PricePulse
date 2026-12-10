// Price Pulse content script (SDS 3.4). Runs on every web page (manifest.json) except a few sites that are never shops
// and the sites the shopper turned off in the popup ("disabledSites"). Nothing happens on a page without products (FR-08).
//
// 1. Pick the adapter for this site (polymorphism: every adapter is used through the BaseAdapter methods).
// 2. Read the product (waiting with a MutationObserver for pages that build themselves with JavaScript).
//    If a value is missing, show "Could not read this page" instead of sending a guess.
// 3. Ask background.js to send the observation (only background.js talks to the server).
// 4. Draw the verdict badge next to the price (FR-22), inside a Shadow DOM so the store's CSS cannot change it.
//    A product seen before in this browser shows its history at once, before the server answers.
// 5. On every page of the shop (grids too), cards.js records the product cards and puts a small badge on each.
// Every step is wrapped so that a failure only hides the badge and never breaks the store page (SDS 8).

(function () {
  'use strict';

  // The popup can inject this script into a page right after the shopper turns a site on; run only once per page.
  if (window.__pricePulseLoaded) {
    return;
  }
  window.__pricePulseLoaded = true;

  // Store-specific adapters first; GenericAdapter (standard product data) handles any other shop.
  const ADAPTER_CLASSES = [DarazAdapter, SampleStoreAdapter, GenericAdapter];
  const READ_WAIT_MS = 8000;        // shops that build the page with JavaScript: wait up to 8 s for the price
  const READ_SETTLE_MS = 250;       // read again 250 ms after the page stops changing
  const URL_CHECK_MS = 1000;        // some stores change product without reloading the page

  // Verdict -> colour and words (SDS 9). The word is always shown with the colour.
  // pill: the status label colours; accent: the thin bar on the left of the card.
  const BADGE_STYLES = {
    GENUINE:                { label: 'Genuine Deal',      pill: '#DCFCE7', pillText: '#166534', accent: '#16A34A' },
    INFLATED_ORIGINAL:      { label: 'Inflated Discount', pill: '#FEE2E2', pillText: '#991B1B', accent: '#DC2626' },
    PRICE_HIKE_BEFORE_SALE: { label: 'Inflated Discount', pill: '#FEE2E2', pillText: '#991B1B', accent: '#DC2626' },
    PERPETUAL_SALE:         { label: 'Permanent Sale',    pill: '#FEF3C7', pillText: '#92400E', accent: '#F59E0B' },
    NOT_ENOUGH_DATA:        { label: 'Tracking',          pill: '#CCFBF1', pillText: '#115E59', accent: '#0F766E' },
    // No verdict yet (short history): an early, LOW-confidence look at the discount
    EARLY_SUSPICIOUS:       { label: 'Early Tracking',    pill: '#FFEDD5', pillText: '#9A3412', accent: '#EA580C' },
    EARLY_FAIR:             { label: 'Early Tracking',    pill: '#CCFBF1', pillText: '#115E59', accent: '#0F766E' },
    EARLY_NEUTRAL:          { label: 'Early Tracking',    pill: '#FEF3C7', pillText: '#92400E', accent: '#F59E0B' },
    INFO:                   { label: '',                  pill: '#CCFBF1', pillText: '#115E59', accent: '#0F766E' }
  };

  const MAX_REINSERTS = 10;         // put the badge back if the shop redraws its price, but never fight the page

  let badgeHost = null;
  let handledUrl = null;
  let reinserts = 0;

  function pickAdapterClass() {
    for (const AdapterClass of ADAPTER_CLASSES) {
      if (AdapterClass.matches(window.location)) {
        return AdapterClass;
      }
    }
    return null;
  }

  // Usage time is counted only on pages where Price Pulse found a product or product cards, never on other sites.
  let shopPage = false;

  function sendToBackground(message) {
    if (message.type === 'RECORD_CARDS' || message.type === 'OBSERVE') {
      shopPage = true;
    }
    return new Promise((resolve) => {
      try {
        chrome.runtime.sendMessage(message, (reply) => {
          if (chrome.runtime.lastError || !reply) {
            resolve({ ok: false, error: 'offline', message: 'Price Pulse is offline' });
            return;
          }
          resolve(reply);
        });
      } catch (extensionReloaded) {
        resolve({ ok: false, error: 'offline', message: 'Price Pulse is offline' });
      }
    });
  }

  // Reads at once; if the price is not there yet (pages that build themselves with JavaScript), a
  // MutationObserver reads again each time the page settles after a change, for at most READ_WAIT_MS.
  // A new adapter is made for each attempt so no half-loaded value is remembered.
  function readWhenReady(AdapterClass) {
    return new Promise((resolve) => {
      const first = new AdapterClass(document, window.location);
      const reading = first.isProductPage() ? first.readObservation() : { ok: false, missing: ['product'] };
      if (reading.ok) {
        resolve({ adapter: first, reading: reading });
        return;
      }
      let timer = null;
      let finished = false;
      const finish = (result) => {
        if (finished) {
          return;
        }
        finished = true;
        observer.disconnect();
        clearTimeout(timer);
        clearTimeout(giveUp);
        resolve(result);
      };
      const observer = new MutationObserver(() => {
        clearTimeout(timer);
        timer = setTimeout(() => {
          const adapter = new AdapterClass(document, window.location);
          if (adapter.isProductPage()) {
            const attempt = adapter.readObservation();
            if (attempt.ok) {
              finish({ adapter: adapter, reading: attempt });
            }
          }
        }, READ_SETTLE_MS);
      });
      observer.observe(document.documentElement, { childList: true, subtree: true, characterData: true });
      const giveUp = setTimeout(() => {
        const adapter = new AdapterClass(document, window.location);
        finish({ adapter: adapter, reading: adapter.isProductPage() ? adapter.readObservation() : { ok: false, missing: ['product'] } });
      }, READ_WAIT_MS);
    });
  }

  // ---------- badge ----------

  function removeBadge() {
    if (badgeHost && badgeHost.parentNode) {
      badgeHost.parentNode.removeChild(badgeHost);
    }
    badgeHost = null;
  }

  // style: a key of BADGE_STYLES. pill: the short status label (or null). lines: short plain-text lines (set with
  // textContent, never innerHTML); the first is the status line, the rest are smaller details. A line may be
  // { text, hint }: hint becomes the tooltip, so the longer explanation is still there without filling the box.
  // action (optional): { label, run } - a button; run(button) is called on click.
  // history (optional): { url, productId, title, price, was, currency } - adds a "Price history" button.
  function showBadge(adapter, styleKey, pill, lines, action, history) {
    removeBadge();
    const style = BADGE_STYLES[styleKey] || BADGE_STYLES.INFO;

    badgeHost = document.createElement('div');
    badgeHost.setAttribute('data-price-pulse', 'badge');
    // From the outside the host looks like an empty <div>, and many shop themes (Shopify's standard theme, used by
    // Outfitters) hide those with "div:empty { display: none }". Inline !important wins over the shop's CSS (bug B12).
    badgeHost.style.setProperty('all', 'initial', 'important');
    badgeHost.style.setProperty('display', 'block', 'important');
    const shadow = badgeHost.attachShadow({ mode: 'closed' });

    const font = '"Segoe UI",system-ui,-apple-system,Arial,sans-serif';
    const css = document.createElement('style');
    css.textContent =
      '.pp{all:initial;display:block;box-sizing:border-box;max-width:400px;margin:10px 0;padding:10px 12px 11px 14px;' +
      'border-radius:12px;border:1px solid rgba(15,118,110,.18);border-left:3px solid ' + style.accent + ';' +
      'background:linear-gradient(135deg,rgba(240,253,250,.94),rgba(255,251,235,.94));' +
      '-webkit-backdrop-filter:blur(6px);backdrop-filter:blur(6px);' +
      'box-shadow:0 1px 2px rgba(19,78,74,.06),0 4px 14px rgba(19,78,74,.07);color:#134E4A;font:13px/1.45 ' + font + ';}' +
      '.pp-top{display:flex;align-items:center;gap:8px;flex-wrap:wrap;}' +
      '.pp-brand{display:inline-flex;align-items:center;gap:5px;font:700 11px/1 ' + font + ';letter-spacing:.08em;color:#0F766E;}' +
      '.pp-brand svg{width:14px;height:14px;flex:none;}' +
      '.pp-pill{display:inline-block;padding:3px 8px;border-radius:999px;font:600 11.5px/1.3 ' + font + ';' +
      'background:' + style.pill + ';color:' + style.pillText + ';}' +
      '.pp-main{display:block;margin-top:6px;font:600 13.5px/1.4 ' + font + ';color:#134E4A;}' +
      '.pp-sub{display:block;margin-top:2px;font:12.5px/1.4 ' + font + ';color:#4B6B68;}' +
      '.pp-actions{display:flex;flex-wrap:wrap;gap:8px;margin-top:9px;}' +
      '.pp-action{all:initial;box-sizing:border-box;display:inline-flex;align-items:center;min-height:32px;padding:0 14px;' +
      'border-radius:8px;cursor:pointer;background:#0F766E;color:#FFFFFF;font:600 13px/1.2 ' + font + ';' +
      'box-shadow:0 1px 2px rgba(19,78,74,.18);transition:background-color .15s,box-shadow .15s,transform .05s;}' +
      '.pp-action:hover{background:#115E59;box-shadow:0 2px 6px rgba(19,78,74,.25);}' +
      '.pp-action:active{background:#134E4A;transform:translateY(1px);box-shadow:none;}' +
      '.pp-action:focus-visible{outline:2px solid #F59E0B;outline-offset:2px;}' +
      '.pp-action:disabled{cursor:default;background:#5E9E98;transform:none;box-shadow:none;}' +
      '.pp-history{background:rgba(255,255,255,.85);color:#0F766E;box-shadow:inset 0 0 0 1px rgba(15,118,110,.45);}' +
      '.pp-history:hover{background:#FFFFFF;color:#115E59;box-shadow:inset 0 0 0 1px #0F766E,0 2px 6px rgba(19,78,74,.12);}' +
      '.pp-history:active{background:#F0FDFA;box-shadow:inset 0 0 0 1px #0F766E;}' +
      '.pp-floating{position:fixed;top:16px;right:16px;z-index:2147483647;box-shadow:0 6px 20px rgba(19,78,74,.22);}';
    shadow.appendChild(css);

    const box = document.createElement('div');
    box.className = 'pp';
    box.setAttribute('role', 'status');
    const top = document.createElement('div');
    top.className = 'pp-top';
    const brand = document.createElement('span');
    brand.className = 'pp-brand';
    brand.innerHTML = '<svg viewBox="0 0 16 16" fill="none" stroke="#F59E0B" stroke-width="2" stroke-linecap="round" ' +
      'stroke-linejoin="round" aria-hidden="true"><path d="M1 8h3l2-5 4 10 2-5h3"/></svg>'; // fixed markup, no page data
    brand.appendChild(document.createTextNode('PRICE PULSE'));
    top.appendChild(brand);
    if (pill) {
      const label = document.createElement('span');
      label.className = 'pp-pill';
      label.textContent = pill;
      top.appendChild(label);
    }
    box.appendChild(top);
    let first = true;
    for (const line of lines) {
      const text = line && typeof line === 'object' ? line.text : line;
      if (!text) {
        continue;
      }
      const span = document.createElement('span');
      span.className = first ? 'pp-main' : 'pp-sub';
      span.textContent = text;
      if (line.hint) {
        span.title = line.hint;
      }
      box.appendChild(span);
      first = false;
    }
    const buttons = document.createElement('div');
    buttons.className = 'pp-actions';
    if (action) {
      const button = document.createElement('button');
      button.type = 'button';
      button.className = 'pp-action';
      button.textContent = action.label;
      button.addEventListener('click', (event) => {
        event.preventDefault();
        event.stopPropagation(); // the shop's own click handlers must not see this click
        action.run(button);
      });
      buttons.appendChild(button);
    }
    if (history) {
      const button = document.createElement('button');
      button.type = 'button';
      button.className = 'pp-action pp-history';
      button.textContent = 'Price history';
      button.addEventListener('click', (event) => {
        event.preventDefault();
        event.stopPropagation();
        PricePulseCards.openHistory(button, Object.assign({ onProductPage: true }, history));
      });
      buttons.appendChild(button);
    }
    if (buttons.firstChild) {
      box.appendChild(buttons);
    }
    shadow.appendChild(box);

    const anchor = badgeAnchor(adapter.getPriceElement());
    if (anchor) {
      anchor.parentNode.insertBefore(badgeHost, anchor.nextSibling);
    } else {
      box.classList.add('pp-floating'); // no price element found: float at the top right instead
      document.documentElement.appendChild(badgeHost);
    }
  }

  // The element the badge goes after. Often the price sits in a one-line row (price, old price, "-30%"); a box put
  // inside that row would be squeezed. So go up to the first place where the badge gets its own full-width line,
  // but never out of the part of the page that belongs to the price.
  const BADGE_MIN_WIDTH = 260;
  const BADGE_MAX_LEVELS = 5;

  function badgeAnchor(priceElement) {
    if (!priceElement || !priceElement.parentElement) {
      return null;
    }
    let anchor = priceElement;
    for (let level = 0; level < BADGE_MAX_LEVELS; level++) {
      const parent = anchor.parentElement;
      const style = window.getComputedStyle(parent);
      const row = /flex/.test(style.display) && !/column/.test(style.flexDirection);
      const cramped = row || /inline|grid|table/.test(style.display) || parent.clientWidth < BADGE_MIN_WIDTH;
      if (!cramped || !parent.parentElement || parent === document.body || parent.querySelector('h1, button, form')) {
        break;
      }
      anchor = parent;
    }
    return anchor;
  }

  // Shops redraw the price block when a size or colour is chosen, which throws the badge away. Put the same badge back.
  function keepBadge() {
    if (!badgeHost || badgeHost.isConnected || reinserts >= MAX_REINSERTS) {
      return;
    }
    const AdapterClass = pickAdapterClass();
    const anchor = AdapterClass ? badgeAnchor(new AdapterClass(document, window.location).getPriceElement()) : null;
    if (anchor) {
      reinserts++;
      anchor.parentNode.insertBefore(badgeHost, anchor.nextSibling);
    }
  }

  function percentText(value) {
    if (value === null || value === undefined) {
      return null;
    }
    return Math.round(Number(value)) + '%';
  }

  function money(currency, value) {
    const amount = Number(value).toLocaleString('en-PK', { maximumFractionDigits: 2 });
    return (!currency || currency === 'PKR' ? 'Rs ' : currency + ' ') + amount;
  }

  const EARLY_WORDS = {
    LOOKS_SUSPICIOUS:    { style: 'EARLY_SUSPICIOUS', words: 'Discount looks suspicious · Low confidence' },
    LOOKS_FAIR:          { style: 'EARLY_FAIR',       words: 'Discount looks fair so far · Low confidence' },
    NO_DISCOUNT_CLAIMED: { style: 'EARLY_NEUTRAL',    words: 'No discount claimed · Tracking price' }
  };

  // No verdict yet: tracking runs by itself; an early LOW-confidence check and other stores are shown meanwhile.
  function showEarlyTracking(adapter, early, page) {
    const info = EARLY_WORDS[early.assessment] || EARLY_WORDS.NO_DISCOUNT_CLAIMED;
    const lines = [{ text: info.words, hint: [early.progress, early.reason].filter(Boolean).join(' - ') }];
    const other = early.cheapestElsewhere;
    if (other) {
      const cheaper = Number(other.latestPrice) < Number(page.price);
      let text = (cheaper ? 'Cheaper at ' : 'Also at ') + other.storeName + ' · ' + money(other.currency, other.latestPrice);
      if (early.otherStoreCount > 1) {
        text += ' (+' + (early.otherStoreCount - 1) + ')';
      }
      lines.push(text);
    }
    const pill = 'Tracking · day ' + early.day;
    showBadge(adapter, info.style, pill, lines, priceAlert(page), historyOf(page));
  }

  // Optional: an alert at a target price. The product is tracked with or without it.
  function priceAlert(page) {
    return {
      label: 'Set price alert',
      run: async (button) => {
        button.disabled = true;
        button.textContent = 'Adding...';
        const reply = await sendToBackground({ type: 'WATCH_TRACK', productId: page.productId, price: page.price });
        if (reply.ok) {
          button.textContent = 'Alert set at ' + money('PKR', reply.data.targetPrice);
        } else {
          button.textContent = reply.message || 'Could not add to the watchlist';
          button.disabled = /already/i.test(reply.message || ''); // "Already in your watchlist": nothing to retry
        }
      }
    };
  }

  function historyOf(page) {
    return { url: page.url, productId: page.productId, title: page.title, price: page.price, was: page.was,
      currency: page.currency };
  }

  // A product seen before in this browser: show what is known at once, while the server is asked.
  function showKnownHistory(adapter, summary, page, status) {
    const since = new Date(summary.firstSeen).toLocaleDateString('en-PK', { day: 'numeric', month: 'short' });
    const lines = [summary.count > 1
      ? 'Low ' + money(summary.currency, summary.lowest) + ' · High ' + money(summary.currency, summary.highest)
      : 'Last price ' + money(summary.currency, summary.lastPrice)];
    lines.push({ text: status, hint: 'Seen ' + summary.visits + ' time' + (summary.visits === 1 ? '' : 's') +
      ' on this computer since ' + since });
    showBadge(adapter, 'INFO', 'Seen ' + summary.visits + '×', lines, null, historyOf(page));
  }

  // page: { productId, price, url, title, was, currency } of this page, for the one-click watch and the history.
  function showVerdict(adapter, verdict, page) {
    if (verdict.verdict === 'NOT_ENOUGH_DATA' && verdict.earlyTracking) {
      showEarlyTracking(adapter, verdict.earlyTracking, page);
      return;
    }
    const style = BADGE_STYLES[verdict.verdict] ? verdict.verdict : 'NOT_ENOUGH_DATA';
    const real = percentText(verdict.realDiscountPct);
    const claimed = percentText(verdict.claimedDiscountPct);
    let numbers = null;
    if (real !== null && claimed !== null) {
      numbers = 'Claimed ' + claimed + ' off · Real ~' + real;
    } else if (real !== null) {
      numbers = 'Real discount ~' + real;
    }
    const story = verdict.saleStory;
    if (verdict.verdict === 'GENUINE' && claimed === null && !story && !(Number(verdict.realDiscountPct) > 0)) {
      showBadge(adapter, 'INFO', 'No sale', ['No discount claimed · Tracking price'], priceAlert(page), historyOf(page));
      return;
    }
    if (story) {
      // earlier price -> raised price -> sale price, and the discount against the price before the sale
      const worth = Math.round(Number(story.realPct));
      const steps = [story.earlierPrice, story.peakPrice, story.salePrice].filter((price) => price !== null && price !== undefined);
      const claim = claimed !== null ? 'Claimed ' + claimed + ' off · ' : '';
      showBadge(adapter, style, BADGE_STYLES[style].label, [
        { text: claim + (worth > 0 ? 'Really ' + worth + '% cheaper' : worth < 0 ? 'Really ' + -worth + '% more expensive' : 'Really no cheaper'),
          hint: verdict.reason },
        { text: steps.map((price) => money(page.currency, price)).join(' → '), hint: story.summary }
      ], priceAlert(page), historyOf(page));
      return;
    }
    const lines = numbers
      ? [{ text: numbers, hint: 'Real discount is measured against the 30-day median price. ' + (verdict.reason || '') }]
      : [verdict.reason];
    showBadge(adapter, style, BADGE_STYLES[style].label, lines, priceAlert(page), historyOf(page));
  }

  // A new product: the server looks for older prices in the Internet Archive in the background. Ask once more a
  // little later; the server treats the repeat as a duplicate (nothing new is recorded, FR-12) and answers with the
  // latest verdict, which may now be a full one. The badge is redrawn only if the answer changed.
  const RECHECK_AFTER_MS = 10000;

  function recheckLater(adapter, observation, startUrl) {
    setTimeout(async () => {
      try {
        if (window.location.href !== startUrl) {
          return; // the shopper moved on
        }
        const again = await sendToBackground({ type: 'OBSERVE', observation: observation });
        if (!again.ok || !again.data || !again.data.verdict || window.location.href !== startUrl) {
          return;
        }
        const verdict = again.data.verdict;
        const checks = verdict.earlyTracking ? verdict.earlyTracking.checks : null;
        if (verdict.verdict !== 'NOT_ENOUGH_DATA' || (checks !== null && checks > 1)) {
          showVerdict(adapter, verdict, pageOf(observation, again.data.productId));
        }
      } catch (ignored) {
        // keep the first badge
      }
    }, RECHECK_AFTER_MS);
  }

  function pageOf(observation, productId) {
    return { productId: productId, price: observation.price, url: observation.url, title: observation.title,
      was: observation.claimedOriginalPrice, currency: observation.currency };
  }

  // ---------- main ----------

  async function checkPage() {
    try {
      if (window.location.href === handledUrl) {
        keepBadge();
        return;
      }
      handledUrl = window.location.href;
      reinserts = 0;
      const startUrl = handledUrl;

      const AdapterClass = pickAdapterClass();
      if (!AdapterClass) {
        removeBadge();
        return;
      }
      PricePulseCards.start(AdapterClass, sendToBackground); // product cards on any page of the shop (once)
      // A store-specific adapter knows product pages from the address; GenericAdapter has to look at the page.
      const generic = AdapterClass === GenericAdapter;
      if (!generic && !new AdapterClass(document, window.location).isProductPage()) {
        removeBadge();
        return; // not a product page: do nothing (FR-08)
      }

      const { adapter, reading } = await readWhenReady(AdapterClass);
      if (window.location.href !== startUrl) {
        return; // the shopper moved to another page while we waited
      }
      if (!reading.ok) {
        if (generic) {
          removeBadge(); // most pages of a shop are not product pages: stay silent
        } else {
          showBadge(adapter, 'INFO', null, ['Could not read this page']);
        }
        return;
      }

      const known = await sendToBackground({ type: 'LOCAL_SUMMARY', url: reading.data.url });
      if (known.ok && known.data && window.location.href === startUrl) {
        showKnownHistory(adapter, known.data, pageOf(reading.data, known.data.productId), 'Checking price history…');
      }
      const reply = await sendToBackground({ type: 'OBSERVE', observation: reading.data });
      if (reply.ok && reply.data && reply.data.verdict) {
        showVerdict(adapter, reply.data.verdict, pageOf(reading.data, reply.data.productId));
        if (reply.data.verdict.verdict === 'NOT_ENOUGH_DATA' && !reply.data.duplicate) {
          recheckLater(adapter, reading.data, startUrl);
        }
      } else if (reply.error === 'auth' && known.ok && known.data) {
        showKnownHistory(adapter, known.data, pageOf(reading.data, null), 'Log in (toolbar icon) for the verdict');
      } else if (reply.error === 'auth') {
        showBadge(adapter, 'INFO', 'Logged out', ['Log in (toolbar icon) to check this price']); // FR-09
      } else if (reply.error === 'invalid') {
        showBadge(adapter, 'INFO', null, [reply.message]);
      } else {
        if (known.ok && known.data) {
          // offline, but this browser has its own history of the product: keep showing it (FR-42: no error on the page)
          showKnownHistory(adapter, known.data, pageOf(reading.data, known.data.productId), 'Offline · from this computer only');
        } else {
          removeBadge(); // offline: never disturb the page (FR-42); the popup shows "Price Pulse is offline"
        }
      }
    } catch (unexpected) {
      removeBadge();
    }
  }

  // ---------- usage time (admin dashboard) ----------
  // About once a minute, if this shop tab is in front and the shopper used the mouse, keys or scrolled in the last
  // two minutes, the time is reported. Listeners are passive and only store a number, so scrolling stays smooth.
  const USAGE_TICK_MS = 60000;
  const USAGE_IDLE_MS = 120000;
  let lastInput = Date.now();
  let lastTick = Date.now();
  for (const type of ['pointermove', 'pointerdown', 'keydown', 'wheel', 'scroll', 'touchstart']) {
    window.addEventListener(type, () => { lastInput = Date.now(); }, { passive: true, capture: true });
  }
  setInterval(() => {
    const now = Date.now();
    const seconds = Math.round((now - lastTick) / 1000);
    lastTick = now;
    if (shopPage && document.visibilityState === 'visible' && document.hasFocus() && now - lastInput <= USAGE_IDLE_MS) {
      sendToBackground({ type: 'ACTIVE_TIME', seconds: Math.min(seconds, 120) });
    }
  }, USAGE_TICK_MS);

  // A site the shopper turned off in the popup is left alone completely; when it is turned on again, the page is
  // read at once, without a reload.
  let started = false;
  function start() {
    if (started) {
      return;
    }
    started = true;
    checkPage();
    setInterval(checkPage, URL_CHECK_MS);
  }
  const isOff = (list) => Array.isArray(list) && list.includes(window.location.hostname);
  try {
    chrome.storage.local.get('disabledSites').then((stored) => {
      if (!isOff(stored.disabledSites)) {
        start();
      }
    }, start);
    chrome.storage.onChanged.addListener((changes, area) => {
      if (area === 'local' && changes.disabledSites && !isOff(changes.disabledSites.newValue)) {
        start();
      }
    });
  } catch (extensionReloaded) {
    // the extension was reloaded: this page keeps working without Price Pulse
  }
})();
