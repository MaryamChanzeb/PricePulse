// Price Pulse content script (SDS 3.4). Runs only on the pages listed in manifest.json (FR-08).
//
// 1. Pick the adapter for this site (polymorphism: every adapter is used through the BaseAdapter methods).
// 2. Read the product (waiting with a MutationObserver for pages that build themselves with JavaScript).
//    If a value is missing, show "Could not read this page" instead of sending a guess.
// 3. Ask background.js to send the observation (only background.js talks to the server).
// 4. Draw the verdict badge next to the price (FR-22), inside a Shadow DOM so the store's CSS cannot change it.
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
  const BADGE_STYLES = {
    GENUINE:                { label: 'Genuine Deal',         background: '#DCFCE7', text: '#166534', border: '#16A34A' },
    INFLATED_ORIGINAL:      { label: 'Inflated Discount',    background: '#FEE2E2', text: '#991B1B', border: '#DC2626' },
    PRICE_HIKE_BEFORE_SALE: { label: 'Inflated Discount',    background: '#FEE2E2', text: '#991B1B', border: '#DC2626' },
    PERPETUAL_SALE:         { label: 'Permanent Sale',       background: '#FEF3C7', text: '#92400E', border: '#F59E0B' },
    NOT_ENOUGH_DATA:        { label: 'Tracking started - not enough history yet', background: '#E5E7EB', text: '#374151', border: '#9CA3AF' },
    // Cold start (fewer than 3 checks or 7 days): an early, LOW-confidence look at the discount
    EARLY_SUSPICIOUS:       { label: 'Early Tracking',       background: '#FFEDD5', text: '#9A3412', border: '#EA580C' },
    EARLY_FAIR:             { label: 'Early Tracking',       background: '#ECFDF5', text: '#065F46', border: '#10B981' },
    EARLY_NEUTRAL:          { label: 'Early Tracking',       background: '#F3F4F6', text: '#374151', border: '#9CA3AF' },
    INFO:                  { label: '',                     background: '#F0FDFA', text: '#115E59', border: '#0F766E' }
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

  function sendToBackground(message) {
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

  // style: a key of BADGE_STYLES; heading and lines: plain text (set with textContent, never innerHTML).
  // action (optional): { label, run } - a button; run(button) is called on click.
  function showBadge(adapter, styleKey, heading, lines, action) {
    removeBadge();
    const style = BADGE_STYLES[styleKey] || BADGE_STYLES.INFO;

    badgeHost = document.createElement('div');
    badgeHost.setAttribute('data-price-pulse', 'badge');
    // From the outside the host looks like an empty <div>, and many shop themes (Shopify's standard theme, used by
    // Outfitters) hide those with "div:empty { display: none }". Inline !important wins over the shop's CSS (bug B12).
    badgeHost.style.setProperty('all', 'initial', 'important');
    badgeHost.style.setProperty('display', 'block', 'important');
    const shadow = badgeHost.attachShadow({ mode: 'closed' });

    const css = document.createElement('style');
    css.textContent =
      '.pp{all:initial;display:block;box-sizing:border-box;max-width:420px;margin:10px 0;padding:10px 12px;' +
      'border-radius:8px;border:2px solid ' + style.border + ';background:' + style.background + ';color:' + style.text + ';' +
      'font:14px/1.4 "Segoe UI",Arial,sans-serif;}' +
      '.pp-head{display:block;font-weight:700;margin-bottom:4px;}' +
      '.pp-line{display:block;margin-top:2px;}' +
      '.pp-action{all:initial;display:inline-block;margin-top:8px;padding:6px 12px;border-radius:6px;cursor:pointer;' +
      'background:#0F766E;color:#FFFFFF;font:600 13px/1.3 "Segoe UI",Arial,sans-serif;}' +
      '.pp-action:focus-visible{outline:2px solid #134E4A;outline-offset:2px;}' +
      '.pp-action:disabled{cursor:default;opacity:.85;}' +
      '.pp-floating{position:fixed;top:16px;right:16px;z-index:2147483647;box-shadow:0 4px 16px rgba(0,0,0,.2);}';
    shadow.appendChild(css);

    const box = document.createElement('div');
    box.className = 'pp';
    box.setAttribute('role', 'status');
    const head = document.createElement('span');
    head.className = 'pp-head';
    head.textContent = heading;
    box.appendChild(head);
    for (const line of lines) {
      if (!line) {
        continue;
      }
      const span = document.createElement('span');
      span.className = 'pp-line';
      span.textContent = line;
      box.appendChild(span);
    }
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
      box.appendChild(button);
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
    LOOKS_SUSPICIOUS:    { style: 'EARLY_SUSPICIOUS', words: 'Discount looks suspicious' },
    LOOKS_FAIR:          { style: 'EARLY_FAIR',       words: 'Discount looks fair so far' },
    NO_DISCOUNT_CLAIMED: { style: 'EARLY_NEUTRAL',    words: 'No discount claimed on this page' }
  };

  // Cold start: a new product gets progress, an early LOW-confidence check, other stores and a one-click watch.
  function showEarlyTracking(adapter, early, page) {
    const info = EARLY_WORDS[early.assessment] || EARLY_WORDS.NO_DISCOUNT_CLAIMED;
    const lines = [info.words + ' (confidence: Low)', early.progress, early.reason];
    const other = early.cheapestElsewhere;
    if (other) {
      const cheaper = Number(other.latestPrice) < Number(page.price);
      let text = (cheaper ? 'Cheaper at ' : 'Also at ') + other.storeName + ': ' + money(other.currency, other.latestPrice);
      if (early.otherStoreCount > 1) {
        text += ' (+' + (early.otherStoreCount - 1) + ' more store' + (early.otherStoreCount > 2 ? 's' : '') + ')';
      }
      lines.push(text);
    }
    const heading = 'PRICE PULSE: Early Tracking ' + early.checks + '/' + early.checksNeeded + ' checks';
    showBadge(adapter, info.style, heading, lines, {
      label: 'Watch Price & Track',
      run: async (button) => {
        button.disabled = true;
        button.textContent = 'Adding...';
        const reply = await sendToBackground({ type: 'WATCH_TRACK', productId: page.productId, price: page.price });
        if (reply.ok) {
          button.textContent = 'Watching - alert at ' + money('PKR', reply.data.targetPrice) + ' or when history is ready';
        } else {
          button.textContent = reply.message || 'Could not add to the watchlist';
          button.disabled = /already/i.test(reply.message || ''); // "Already in your watchlist": nothing to retry
        }
      }
    });
  }

  // page: { productId, price } of this page, for the one-click watch.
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
      numbers = 'Claimed ' + claimed + ' off | Real discount about ' + real + ' (vs 30-day median)';
    } else if (real !== null) {
      numbers = 'Real discount about ' + real + ' (vs 30-day median)';
    }
    showBadge(adapter, style, 'PRICE PULSE: ' + BADGE_STYLES[style].label, [numbers, verdict.reason]);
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
          showVerdict(adapter, verdict, { productId: again.data.productId, price: observation.price });
        }
      } catch (ignored) {
        // keep the first badge
      }
    }, RECHECK_AFTER_MS);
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
          showBadge(adapter, 'INFO', 'PRICE PULSE', ['Could not read this page.']);
        }
        return;
      }

      const reply = await sendToBackground({ type: 'OBSERVE', observation: reading.data });
      if (reply.ok && reply.data && reply.data.verdict) {
        showVerdict(adapter, reply.data.verdict, { productId: reply.data.productId, price: reading.data.price });
        if (reply.data.verdict.verdict === 'NOT_ENOUGH_DATA' && !reply.data.duplicate) {
          recheckLater(adapter, reading.data, startUrl);
        }
      } else if (reply.error === 'auth') {
        showBadge(adapter, 'INFO', 'PRICE PULSE', ['Log in to Price Pulse (toolbar icon) to see if this discount is real.']); // FR-09
      } else if (reply.error === 'invalid') {
        showBadge(adapter, 'INFO', 'PRICE PULSE', [reply.message]);
      } else {
        removeBadge(); // offline: never disturb the page (FR-42); the popup shows "Price Pulse is offline"
      }
    } catch (unexpected) {
      removeBadge();
    }
  }

  checkPage();
  setInterval(checkPage, URL_CHECK_MS);
})();
