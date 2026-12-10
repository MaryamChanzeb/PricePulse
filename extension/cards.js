// Price Pulse product cards: passive tracking on shop grids, a small badge on each card, and the price history
// popover (also opened from the product page badge).
//
// 1. Find product cards: a link to one of this shop's product pages (the adapter decides which links are product
//    pages) and the smallest block around it that shows a price and no other product.
// 2. Read the card's price and crossed-out price. A card with two different prices (a range, "from ...") is skipped:
//    never send a guess.
// 3. When a card is scrolled into view, send it to background.js (in batches): saved in this browser, and recorded on
//    the server when logged in, without pressing Watch and whether or not the product is on sale.
// 4. Put a small "Price Pulse" badge on a free corner of the card's product picture (never on the title, the price, a
//    sale label or a wishlist heart); clicking it opens the history popover.
//
// Work is done in idle time in small slices, and new cards (infinite scroll) are picked up after the page settles,
// so scrolling is never slowed down. Every step is wrapped: a failure never breaks the shop page (SDS 8).

const PricePulseCards = (() => {
  'use strict';

  const MAX_CARDS_PER_PAGE = 1000;
  const BATCH_SIZE = 40;              // the server takes at most 40 cards per request
  const PAUSE_BETWEEN_BATCHES_MS = 1200; // the server takes one batch per second
  const COLLECT_MS = 400;             // cards that scroll into view together travel together
  const SCAN_AFTER_CHANGE_MS = 900;   // the page stopped changing for this long: look for new cards
  const SLICE_MS = 8;                 // idle-time work per slice
  const MAX_CARD_TEXT = 700;          // a block with more text than this is more than one product card
  const MAX_LEVELS = 8;

  const PRICE_TEXT = /^(?:(?:Rs\.?|PKR|₨|USD|US\$|\$|AED|£|€|₹)\s*\d[\d,]*(?:\.\d+)?|\d[\d,]*(?:\.\d+)?\s*(?:PKR|Rs\.?))$/i;
  const CROSSED = 'del, s, strike, [class*="compare-at"], [class*="compare_at"], [class*="was-price"], ' +
    '[class*="old-price"], [class*="original-price"], [class*="price--compare"], [class*="strike"]';
  const VERDICT_WORDS = {
    GENUINE: { label: 'Genuine', dot: '#16A34A' },
    INFLATED_ORIGINAL: { label: 'Inflated', dot: '#DC2626' },
    PRICE_HIKE_BEFORE_SALE: { label: 'Inflated', dot: '#DC2626' },
    PERPETUAL_SALE: { label: 'Always on sale', dot: '#D97706' },
    NOT_ENOUGH_DATA: { label: 'Tracking', dot: '#9CA3AF' }
  };

  let adapterClass = null;
  let send = null;
  const handled = new Set();          // card links already read on this page
  const badges = new Map();           // link -> [{ host, setState }] (colour variants show the same product twice)
  const known = new Map();            // link -> the answer for that product, for cards found later
  const recorded = new Set();         // links already queued or sent
  const queue = [];
  let sending = false;
  let viewObserver = null;
  const waiting = new Map();          // card element -> what was read, until the card scrolls into view
  let scanTimer = null;
  let observer = null;

  // ---------- finding cards ----------

  function cardLink(href) {
    try {
      const url = new URL(href, window.location.href);
      if (url.origin !== window.location.origin || !adapterClass.isProductLink(url)) {
        return null;
      }
      const path = url.pathname.replace(/\/+$/, '').replace(/^\/collections\/[^/]+(?=\/products\/)/, '');
      return { url: url.origin + path, sku: adapterClass.skuFromLink(url) };
    } catch (notALink) {
      return null;
    }
  }

  function thisPage() {
    return window.location.origin + window.location.pathname.replace(/\/+$/, '')
      .replace(/^\/collections\/[^/]+(?=\/products\/)/, '');
  }

  function visible(element) {
    if (typeof element.checkVisibility === 'function') {
      return element.checkVisibility({ checkVisibilityCSS: true });
    }
    return element.getClientRects().length > 0;
  }

  // The deepest elements whose whole text is one price ("Rs. 5,490", or "Rs." and "5,490" in two spans).
  function priceElements(root) {
    const found = [];
    for (const element of root.querySelectorAll('*')) {
      const text = element.textContent.trim();
      if (text.length > 24 || !PRICE_TEXT.test(text)) {
        continue;
      }
      if (Array.from(element.children).some((child) => PRICE_TEXT.test(child.textContent.trim()))) {
        continue; // a child holds the same price: use the child
      }
      found.push(element);
    }
    return found;
  }

  // Text length without <script> and <style> (some themes put scripts inside every card), and with every run of
  // spaces and line breaks counted once (some shops indent their markup heavily, which is not text a shopper sees).
  function textLength(element) {
    const squeeze = (text) => text.replace(/\s+/g, ' ').length;
    let length = squeeze(element.textContent);
    for (const hidden of element.querySelectorAll('script, style, noscript, template')) {
      length -= squeeze(hidden.textContent) - 1;
    }
    return length;
  }

  function visibleText(element) {
    const copy = element.cloneNode(true);
    copy.querySelectorAll('script, style, noscript, template').forEach((node) => node.remove());
    return copy.textContent;
  }

  // The product picture, not a colour swatch.
  function hasPicture(element) {
    return Array.from(element.querySelectorAll('img')).some((image) => image.getBoundingClientRect().width >= 80);
  }

  function hasOtherProduct(element, link) {
    for (const anchor of element.querySelectorAll('a[href]')) {
      const other = cardLink(anchor.getAttribute('href'));
      if (other && other.url !== link.url) {
        return true;
      }
    }
    return false;
  }

  // The smallest block around the link that shows a price and no other product; then up to the block with the
  // picture, so the badge sits in the card's corner.
  function cardAround(anchor, link) {
    let element = anchor;
    let card = null;
    for (let level = 0; level < MAX_LEVELS && element && element !== document.body; level++) {
      if (textLength(element) > MAX_CARD_TEXT || hasOtherProduct(element, link)) {
        return null;
      }
      if (priceElements(element).length > 0) {
        card = element;
        break;
      }
      element = element.parentElement;
    }
    for (let level = 0; card && level < 3 && !hasPicture(card); level++) {
      const parent = card.parentElement;
      if (!parent || parent === document.body || textLength(parent) > MAX_CARD_TEXT || hasOtherProduct(parent, link)) {
        break;
      }
      card = parent;
    }
    return card;
  }

  function lineThrough(element) {
    for (let node = element, level = 0; node && node.nodeType === 1 && level < 6; node = node.parentElement, level++) {
      if (/line-through/.test(window.getComputedStyle(node).textDecorationLine)) {
        return true;
      }
      if (node.hasAttribute('data-price-pulse-card')) {
        break;
      }
    }
    return false;
  }

  const TITLE_PLACES = ['[class*="title"], [class*="name"], h2, h3, h4', 'a[href]'];

  function usableTitle(text) {
    return text.length >= 3 && text.length <= 200 && !/(?:Rs\.?|PKR|₨|\$|USD|AED|£|€|₹)\s*\d/i.test(text) &&
      !/^(?:sale|new|sold out|add to (?:cart|bag)|quick (?:view|add)|product image|-?\d+\s*%.*)$/i.test(text);
  }

  // A heading or "title" element first, then the text of a link (the picture's link often holds only an image),
  // then the picture's alt text.
  function titleOf(card, anchor) {
    for (const places of TITLE_PLACES) {
      for (const element of card.querySelectorAll(places)) {
        const text = element.textContent.replace(/\s+/g, ' ').trim();
        if (usableTitle(text)) {
          return text;
        }
      }
    }
    const image = card.querySelector('img[alt]');
    const alt = image ? image.getAttribute('alt').trim() : '';
    return usableTitle(alt) ? alt : (anchor.getAttribute('title') || null);
  }

  function imageOf(card) {
    const image = card.querySelector('img');
    if (!image) {
      return null;
    }
    const source = image.currentSrc || image.getAttribute('src') || image.getAttribute('data-src') || '';
    try {
      const url = new URL(source, window.location.href);
      return /^https?:$/.test(url.protocol) ? url.href : null;
    } catch (notAUrl) {
      return null;
    }
  }

  // { url, sku, title, imageUrl, price, was, currency } or null when the card is not clear.
  function readCard(card, anchor, link) {
    if (/\b(from|starting at)\b/i.test(visibleText(card))) {
      return null; // a price range: not one price
    }
    const now = new Set();
    const crossed = [];
    let currency = null;
    for (const element of priceElements(card)) {
      if (!visible(element)) {
        continue; // shop themes keep the regular and the sale price block and hide one of them
      }
      const text = element.textContent.trim();
      const value = BaseAdapter.parsePrice(text);
      if (!value) {
        continue;
      }
      currency = currency || BaseAdapter.detectCurrency(text);
      if (element.closest(CROSSED) || lineThrough(element)) {
        crossed.push(Number(value));
      } else {
        now.add(value);
      }
    }
    if (now.size !== 1) {
      return null; // no price, or two different prices: do not guess
    }
    const price = Array.from(now)[0];
    const highest = crossed.length ? Math.max(...crossed) : null;
    const title = titleOf(card, anchor);
    if (!title) {
      return null;
    }
    return {
      url: link.url, sku: link.sku, title: title, imageUrl: imageOf(card), price: price,
      was: highest !== null && highest > Number(price) ? String(highest) : null, currency: currency || 'PKR'
    };
  }

  // ---------- scanning in idle time ----------

  function idle(callback) {
    if (typeof window.requestIdleCallback === 'function') {
      window.requestIdleCallback(callback, { timeout: 2000 });
    } else {
      setTimeout(() => callback({ timeRemaining: () => SLICE_MS }), 50);
    }
  }

  function scan() {
    const anchors = Array.from(document.querySelectorAll('a[href]'));
    const own = thisPage();
    let index = 0;
    const step = (deadline) => {
      const started = performance.now();
      try {
        while (index < anchors.length && handled.size < MAX_CARDS_PER_PAGE &&
               (performance.now() - started < SLICE_MS || deadline.timeRemaining() > 2)) {
          const anchor = anchors[index++];
          if (!anchor.isConnected || anchor.closest('[data-price-pulse], [data-price-pulse-card]')) {
            continue; // our own badge, or a card that already has one (its picture link and its title link)
          }
          const link = cardLink(anchor.getAttribute('href'));
          if (!link || link.url === own) {
            continue;
          }
          const card = cardAround(anchor, link);
          const read = card ? readCard(card, anchor, link) : null;
          if (read) {
            card.setAttribute('data-price-pulse-card', '');
            addBadge(card, read);
            if (!handled.has(link.url)) { // colour variants: one card each, one product to record
              handled.add(link.url);
            }
            if (!known.has(link.url)) {
              waiting.set(card, read);
              viewObserver.observe(card);
            } else {
              const answer = known.get(link.url);
              badges.get(link.url).forEach((badge) => badge.setState(answer.result, answer.loggedIn));
            }
          }
        }
      } catch (unexpected) {
        index = anchors.length; // stop this scan; the page stays as it is
      }
      if (index < anchors.length && handled.size < MAX_CARDS_PER_PAGE) {
        idle(step);
      }
    };
    idle(step);
  }

  // A card came into view: record its product once.
  function onView(entries) {
    for (const entry of entries) {
      const read = entry.isIntersecting ? waiting.get(entry.target) : null;
      if (read) {
        viewObserver.unobserve(entry.target);
        waiting.delete(entry.target);
        if (!recorded.has(read.url)) { // a colour variant of the same product may already be recorded
          recorded.add(read.url);
          queue.push(read);
        }
      }
    }
    if (queue.length > 0) {
      sendQueued();
    }
  }

  function scanSoon() {
    clearTimeout(scanTimer);
    scanTimer = setTimeout(scan, SCAN_AFTER_CHANGE_MS);
  }

  async function sendQueued() {
    if (sending) {
      return;
    }
    sending = true;
    try {
      await new Promise((resolve) => setTimeout(resolve, COLLECT_MS));
      while (queue.length > 0) {
        const batch = queue.splice(0, BATCH_SIZE);
        const reply = await send({ type: 'RECORD_CARDS', pageUrl: window.location.origin + window.location.pathname,
          cards: batch });
        for (const card of batch) {
          const result = reply.ok && reply.data ? reply.data.results[card.url] : null;
          const loggedIn = !!(reply.ok && reply.data && reply.data.loggedIn);
          known.set(card.url, { result: result, loggedIn: loggedIn });
          (badges.get(card.url) || []).forEach((badge) => badge.setState(result, loggedIn));
        }
        await new Promise((resolve) => setTimeout(resolve, PAUSE_BETWEEN_BATCHES_MS));
      }
    } finally {
      sending = false;
    }
  }

  // ---------- card badge ----------

  const PULSE_ICON = '<svg viewBox="0 0 24 24" width="13" height="13" aria-hidden="true"><path d="M2 12h4l2.5-6 4 12 ' +
    '3-9 2 3H22" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round"/></svg>';

  function host(attribute) {
    const element = document.createElement('div');
    element.setAttribute('data-price-pulse', attribute);
    // Shop themes hide empty divs ("div:empty { display:none }"): inline !important wins (bug B12)
    element.style.setProperty('all', 'initial', 'important');
    element.style.setProperty('display', 'block', 'important');
    return element;
  }

  // Events from the badge must not reach the card: it is often a link, and shops open products on mousedown.
  function keepToBadge(element) {
    for (const type of ['click', 'mousedown', 'mouseup', 'pointerdown', 'pointerup', 'touchstart', 'touchend']) {
      element.addEventListener(type, (event) => {
        event.stopPropagation();
        if (type === 'click' || type === 'mouseup' || type === 'pointerup' || type === 'touchend') {
          event.preventDefault();
        }
      });
    }
  }

  // Would the badge cover the card's text, a button or a field? Text is measured line by line (a title element
  // is often as wide as the card while its words are not), so empty space next to short text still counts as free.
  function coversContent(card, badgeHost) {
    const badge = badgeHost.getBoundingClientRect();
    if (!badge.width) {
      return false;
    }
    const hits = (rect) => rect.width > 0 && rect.height > 0 && rect.left < badge.right - 2 &&
      rect.right > badge.left + 2 && rect.top < badge.bottom - 2 && rect.bottom > badge.top + 2;
    for (const control of card.querySelectorAll('button, input, select, textarea, [role="button"]')) {
      if (!badgeHost.contains(control) && hits(control.getBoundingClientRect())) {
        return true;
      }
    }
    const walker = document.createTreeWalker(card, NodeFilter.SHOW_TEXT);
    const range = document.createRange();
    for (let node = walker.nextNode(); node; node = walker.nextNode()) {
      const parent = node.parentElement;
      if (!node.textContent.trim() || (parent && typeof parent.checkVisibility === 'function' &&
          !parent.checkVisibility({ opacityProperty: true, visibilityProperty: true }))) {
        continue; // hidden text (an "Add to basket" bar shown only on hover) does not take the place
      }
      range.selectNodeContents(node);
      for (const rect of range.getClientRects()) {
        if (hits(rect)) {
          return true;
        }
      }
    }
    return false;
  }

  // ---------- where the badge goes ----------

  // The card's main product picture: the largest visible image (at least 80 x 80 px).
  function pictureOf(card) {
    let best = null;
    let bestArea = 0;
    for (const image of card.querySelectorAll('img')) {
      const box = image.getBoundingClientRect();
      const area = box.width * box.height;
      if (box.width >= 80 && box.height >= 80 && area > bestArea && visible(image)) {
        best = image;
        bestArea = area;
      }
    }
    return best;
  }

  // The card's picture, also when the shop keeps it outside the price block: then it is the picture inside a link to
  // the same product, a few levels up (colour swatches link to other products, so the card itself stops below it).
  // { image, area } where area holds both, or null.
  function pictureFor(card, url) {
    const own = pictureOf(card);
    if (own) {
      return { image: own, area: card };
    }
    let area = card.parentElement;
    for (let level = 0; level < 5 && area && area !== document.body; level++, area = area.parentElement) {
      for (const anchor of area.querySelectorAll('a[href]')) {
        const link = anchor.querySelector('img') ? cardLink(anchor.getAttribute('href')) : null;
        const image = link && link.url === url ? pictureOf(anchor) : null;
        if (image) {
          return { image: image, area: area };
        }
      }
    }
    return null;
  }

  // The outermost box around the picture that has the picture's size (the shop's image frame).
  function frameOf(card, image) {
    const box = image.getBoundingClientRect();
    let frame = image.parentElement;
    for (let element = frame; element && element !== card && card.contains(element); element = element.parentElement) {
      const around = element.getBoundingClientRect();
      if (Math.abs(around.width - box.width) > 8 || Math.abs(around.height - box.height) > 8) {
        break;
      }
      frame = element;
    }
    return frame;
  }

  // Is the badge sitting on nothing but the picture? The page is asked what is drawn under the badge's middle and
  // corners: a sale label, a heart, a button or text there means this corner is taken.
  function onPictureOnly(badgeHost, image) {
    const box = badgeHost.getBoundingClientRect();
    const picture = image.getBoundingClientRect();
    if (!box.width) {
      return false;
    }
    const points = [[box.left + box.width / 2, box.top + box.height / 2], [box.left + 3, box.top + 3],
      [box.right - 3, box.top + 3], [box.left + 3, box.bottom - 3], [box.right - 3, box.bottom - 3]];
    for (const [x, y] of points) {
      if (x < 0 || y < 0 || x > window.innerWidth || y > window.innerHeight) {
        continue; // outside the window: the page cannot say; the other points decide
      }
      const under = document.elementsFromPoint(x, y).find((element) => element !== badgeHost && !badgeHost.contains(element));
      if (!under || under === image || under.tagName === 'IMG' || under.tagName === 'PICTURE' || under.contains(image)) {
        continue;
      }
      const around = under.getBoundingClientRect();
      const coversPicture = around.left <= picture.left + 2 && around.top <= picture.top + 2 &&
        around.right >= picture.right - 2 && around.bottom >= picture.bottom - 2;
      if (coversPicture && !under.textContent.trim()) {
        continue; // a clear link or layer over the whole picture (many themes make the picture clickable that way)
      }
      return false;
    }
    return true;
  }

  const CORNERS = [['top', 'right'], ['top', 'left'], ['bottom', 'right'], ['bottom', 'left']];

  function setCorner(badgeHost, corner) {
    for (const side of ['top', 'right', 'bottom', 'left']) {
      badgeHost.style.setProperty(side, corner.includes(side) ? '8px' : 'auto', 'important');
    }
  }

  // Puts the badge on the first free corner of the picture (top right first: bottom corners are where shops show
  // "Add to basket" on hover). Without a free corner or a picture, it gets its own line under the card's content.
  function placeBadge(card, badgeHost, url) {
    try {
      const found = pictureFor(card, url);
      if (found) {
        const image = found.image;
        const frame = frameOf(found.area, image);
        if (window.getComputedStyle(frame).position === 'static') {
          frame.style.position = 'relative';
        }
        badgeHost.style.setProperty('position', 'absolute', 'important');
        badgeHost.style.setProperty('display', 'block', 'important');
        badgeHost.style.setProperty('margin', '0', 'important');
        frame.appendChild(badgeHost);
        for (const corner of CORNERS) {
          setCorner(badgeHost, corner);
          if (onPictureOnly(badgeHost, image) && !coversContent(found.area, badgeHost)) {
            badgeHost.style.setProperty('visibility', 'visible', 'important');
            return;
          }
        }
      }
      card.appendChild(badgeHost);
      badgeHost.style.setProperty('position', 'static', 'important');
      badgeHost.style.setProperty('display', 'flex', 'important');
      badgeHost.style.setProperty('justify-content', 'flex-end', 'important');
      badgeHost.style.setProperty('margin', '6px 8px 8px', 'important');
    } catch (unexpected) {
      // keep it wherever it is
    }
    badgeHost.style.setProperty('visibility', 'visible', 'important');
  }

  // The badge is placed when its card first comes into view (the page can then say what is drawn where), and once
  // more a moment later, after late pictures and labels have loaded.
  let placeObserver = null;
  const toPlace = new Map();          // card -> { badgeHost, url }

  function onPlaceView(entries) {
    for (const entry of entries) {
      const waitingBadge = entry.isIntersecting ? toPlace.get(entry.target) : null;
      if (waitingBadge) {
        const { badgeHost, url } = waitingBadge;
        placeObserver.unobserve(entry.target);
        toPlace.delete(entry.target);
        placeBadge(entry.target, badgeHost, url);
        setTimeout(() => {
          const found = badgeHost.isConnected ? pictureFor(entry.target, url) : null;
          const stillFree = found && badgeHost.parentElement !== entry.target && onPictureOnly(badgeHost, found.image) &&
            !coversContent(found.area, badgeHost);
          if (badgeHost.isConnected && !stillFree) {
            placeBadge(entry.target, badgeHost, url);
          }
        }, 1500);
      }
    }
  }

  function addBadge(card, read) {
    const badgeHost = host('card');
    badgeHost.style.setProperty('position', 'absolute', 'important');
    badgeHost.style.setProperty('top', '8px', 'important');
    badgeHost.style.setProperty('right', '8px', 'important');
    badgeHost.style.setProperty('z-index', '5', 'important');
    badgeHost.style.setProperty('visibility', 'hidden', 'important'); // shown once it has a free place
    const shadow = badgeHost.attachShadow({ mode: 'closed' });
    const css = document.createElement('style');
    css.textContent =
      'button{all:initial;box-sizing:border-box;display:inline-flex;align-items:center;gap:4px;height:24px;' +
      'padding:0 8px 0 6px;border-radius:12px;background:rgba(255,255,255,.94);border:1px solid #9CCFC6;color:#0F5C54;' +
      'font:600 11px/1 "Segoe UI",Arial,sans-serif;cursor:pointer;box-shadow:0 1px 4px rgba(15,92,84,.18);' +
      'opacity:.88;transition:opacity .15s,box-shadow .15s;white-space:nowrap}' +
      'button:hover{opacity:1;box-shadow:0 2px 8px rgba(15,92,84,.28)}' +
      'button:focus-visible{outline:2px solid #0F5C54;outline-offset:2px;opacity:1}' +
      '.dot{width:7px;height:7px;border-radius:50%;background:#9CA3AF;display:none}' +
      '.dot.on{display:inline-block}';
    shadow.appendChild(css);
    const button = document.createElement('button');
    button.type = 'button';
    button.innerHTML = PULSE_ICON; // fixed markup, no page text
    const dot = document.createElement('span');
    dot.className = 'dot';
    const label = document.createElement('span');
    label.textContent = 'Price Pulse';
    button.append(dot, label);
    button.setAttribute('aria-label', 'Price Pulse is tracking ' + read.title + '. Show its price history');
    button.title = 'Price Pulse is tracking this product. Click for its price history.';
    shadow.appendChild(button);
    keepToBadge(badgeHost);
    let productId = null;
    button.addEventListener('click', () => {
      openHistory(button, { url: read.url, productId: productId, title: read.title, price: read.price,
        was: read.was, currency: read.currency, onProductPage: false });
    });
    if (window.getComputedStyle(card).position === 'static') {
      card.style.position = 'relative';
    }
    card.appendChild(badgeHost);
    toPlace.set(card, { badgeHost: badgeHost, url: read.url });
    placeObserver.observe(card);
    if (!badges.has(read.url)) {
      badges.set(read.url, []);
    }
    badges.get(read.url).push({
      host: badgeHost,
      setState(result, loggedIn) {
        productId = result && result.productId ? result.productId : productId;
        // "Genuine" is about a discount: a card without one is simply tracked
        const noSale = result && result.verdict === 'GENUINE' && !read.was;
        const words = result && result.verdict && !noSale ? VERDICT_WORDS[result.verdict] : null;
        if (words) {
          dot.style.background = words.dot;
          dot.classList.add('on');
          label.textContent = words.label;
        } else if (result && result.count > 1) {
          label.textContent = result.count + ' prices';
        } else {
          label.textContent = 'Tracked'; // saved on this computer, and on the account when signed in
        }
      }
    });
  }

  // ---------- history popover ----------

  let popover = null;

  function closeHistory() {
    if (popover) {
      popover.remove();
      popover = null;
      document.removeEventListener('keydown', onKey, true);
      document.removeEventListener('mousedown', onOutside, true);
    }
  }

  function onKey(event) {
    if (event.key === 'Escape') {
      closeHistory();
    }
  }

  function onOutside(event) {
    if (popover && !event.composedPath().includes(popover)) {
      closeHistory();
    }
  }

  function money(currency, value) {
    if (value === null || value === undefined || value === '') {
      return '-';
    }
    const amount = Number(value).toLocaleString('en-PK', { maximumFractionDigits: 2 });
    return (!currency || currency === 'PKR' ? 'Rs ' : currency + ' ') + amount;
  }

  function day(value) {
    const date = new Date(value);
    return Number.isNaN(date.getTime()) ? '-' : date.toLocaleDateString('en-PK', { day: 'numeric', month: 'short', year: 'numeric' });
  }

  const SVG = 'http://www.w3.org/2000/svg';

  function sparkline(prices) {
    const svg = document.createElementNS(SVG, 'svg');
    svg.setAttribute('viewBox', '0 0 280 56');
    svg.setAttribute('class', 'spark');
    svg.setAttribute('role', 'img');
    svg.setAttribute('aria-label', 'Price trend');
    if (prices.length < 2) {
      return svg;
    }
    const low = Math.min(...prices);
    const high = Math.max(...prices);
    const span = high - low || 1;
    const points = prices.map((p, i) => [4 + i * (272 / (prices.length - 1)), 50 - ((p - low) / span) * 44]);
    const line = document.createElementNS(SVG, 'polyline');
    line.setAttribute('points', points.map((p) => p[0].toFixed(1) + ',' + p[1].toFixed(1)).join(' '));
    line.setAttribute('fill', 'none');
    line.setAttribute('stroke', '#136F63');
    line.setAttribute('stroke-width', '2');
    line.setAttribute('stroke-linejoin', 'round');
    svg.appendChild(line);
    const last = points[points.length - 1];
    const end = document.createElementNS(SVG, 'circle');
    end.setAttribute('cx', last[0]);
    end.setAttribute('cy', last[1]);
    end.setAttribute('r', '3.2');
    end.setAttribute('fill', '#D97706');
    svg.appendChild(end);
    return svg;
  }

  function element(tag, className, text) {
    const node = document.createElement(tag);
    if (className) {
      node.className = className;
    }
    if (text !== undefined && text !== null) {
      node.textContent = text;
    }
    return node;
  }

  // "Before Rs 5,000 -> Raised to Rs 6,500 -> Sale Rs 5,200", and what the discount is really worth.
  function saleSteps(story, currency) {
    const wrap = element('div', 'story');
    const steps = element('div', 'steps');
    const step = (label, price, at, css) => {
      const cell = element('div', 'step ' + css);
      cell.append(element('small', null, label), element('b', null, money(currency, price)),
        element('small', null, new Date(at).toLocaleDateString('en-PK', { day: 'numeric', month: 'short' })));
      steps.appendChild(cell);
    };
    step('Before', story.earlierPrice, story.earlierAt, '');
    if (story.peakPrice) {
      step('Raised to', story.peakPrice, story.peakAt, 'up');
    }
    step('Sale', story.salePrice, story.saleSince, 'now-step');
    const real = Math.round(Number(story.realPct));
    const claim = story.claimedPct === null || story.claimedPct === undefined ? '' : 'Claims ' + Math.round(Number(story.claimedPct)) + '% off · ';
    wrap.append(steps, element('span', 'worth', claim + (real > 0 ? 'really ' + real + '% cheaper'
      : real < 0 ? 'really ' + -real + '% more expensive' : 'really no cheaper')));
    return wrap;
  }

  const POPOVER_CSS =
    '.box{all:initial;box-sizing:border-box;display:block;width:320px;max-height:min(520px,calc(100vh - 24px));overflow:auto;' +
    'background:#FFFFFF;color:#1B2B2A;border:1px solid #CFE3DF;border-radius:14px;box-shadow:0 12px 32px rgba(15,92,84,.22);' +
    'font:13px/1.45 "Segoe UI",Arial,sans-serif;padding:14px 16px}' +
    '.top{display:flex;align-items:center;justify-content:space-between;color:#0F5C54;font-weight:700;font-size:12px;' +
    'letter-spacing:.02em}' +
    '.top span{display:inline-flex;align-items:center;gap:5px}' +
    '.x{all:initial;cursor:pointer;color:#5B6B69;font:20px/1 Arial,sans-serif;padding:2px 6px;border-radius:6px}' +
    '.x:hover{background:#F2F8F7}.x:focus-visible{outline:2px solid #0F5C54}' +
    '.title{display:block;margin:8px 0 2px;font-weight:600;font-size:14px;overflow:hidden;display:-webkit-box;' +
    '-webkit-line-clamp:2;-webkit-box-orient:vertical}' +
    '.host{display:block;color:#5B6B69;font-size:12px}' +
    '.now{display:flex;align-items:baseline;gap:8px;margin-top:10px;flex-wrap:wrap}' +
    '.price{font-size:22px;font-weight:700;color:#0F5C54}.was{color:#7A8A88;text-decoration:line-through}' +
    '.chip{display:inline-block;padding:2px 9px;border-radius:999px;font-size:11px;font-weight:700;margin-left:auto}' +
    '.story{display:block;margin-top:10px;padding:8px;border-radius:10px;background:#FFFBEB;border:1px solid #FDE68A}' +
    '.steps{display:flex;gap:6px}.step{flex:1;min-width:0;background:#FFFFFF;border-radius:8px;padding:5px 7px;border-top:3px solid #136F63}' +
    '.step.up{border-top-color:#DC2626}.step.now-step{border-top-color:#D97706}.step b{display:block;font-size:13px}' +
    '.step small{display:block;color:#5B6B69;font-size:10.5px}.worth{display:block;margin-top:6px;font-size:12px;font-weight:600;color:#78350F}' +
    '.spark{display:block;width:100%;height:56px;margin:10px 0 4px;background:#F7FBFA;border-radius:8px}' +
    '.stats{display:grid;grid-template-columns:1fr 1fr;gap:6px;margin:8px 0}' +
    '.stat{background:#F2F8F7;border-radius:8px;padding:6px 8px}.stat b{display:block;font-size:13px;color:#1B2B2A}' +
    '.stat small{color:#5B6B69;font-size:11px}' +
    '.note{display:block;color:#5B6B69;font-size:12px;margin:6px 0}' +
    '.list{display:block;margin:6px 0 0;padding:0;list-style:none}' +
    '.list li{display:flex;justify-content:space-between;gap:8px;padding:4px 0;border-top:1px solid #EEF4F3;font-size:12px}' +
    '.list li span:last-child{font-weight:600}' +
    '.actions{display:flex;gap:8px;margin-top:12px;flex-wrap:wrap}' +
    '.btn{all:initial;cursor:pointer;padding:7px 12px;border-radius:999px;font:600 12px/1.2 "Segoe UI",Arial,sans-serif;' +
    'background:#0F5C54;color:#FFFFFF}.btn.light{background:#FFFFFF;color:#0F5C54;border:1px solid #9CCFC6}' +
    '.btn:focus-visible{outline:2px solid #D97706;outline-offset:2px}.btn:disabled{opacity:.6;cursor:default}';

  const CHIPS = {
    GENUINE: ['Genuine Deal', '#DCFCE7', '#166534'], INFLATED_ORIGINAL: ['Inflated Discount', '#FEE2E2', '#991B1B'],
    PRICE_HIKE_BEFORE_SALE: ['Inflated Discount', '#FEE2E2', '#991B1B'], PERPETUAL_SALE: ['Permanent Sale', '#FEF3C7', '#92400E'],
    NOT_ENOUGH_DATA: ['Tracking', '#F3F4F6', '#374151']
  };

  function place(anchor) {
    const rect = anchor.getBoundingClientRect();
    const width = 320;
    const left = Math.min(Math.max(8, rect.right - width), window.innerWidth - width - 8);
    const below = rect.bottom + 8;
    const top = below + 300 < window.innerHeight ? below : Math.max(8, rect.top - 8 - Math.min(520, window.innerHeight - 24));
    popover.style.setProperty('left', left + 'px', 'important');
    popover.style.setProperty('top', top + 'px', 'important');
  }

  // info: { url, productId, title, price, was, currency, onProductPage }
  async function openHistory(anchor, info) {
    closeHistory();
    popover = host('history');
    popover.style.setProperty('position', 'fixed', 'important');
    popover.style.setProperty('z-index', '2147483647', 'important');
    const shadow = popover.attachShadow({ mode: 'closed' });
    const css = document.createElement('style');
    css.textContent = POPOVER_CSS;
    shadow.appendChild(css);
    const box = element('div', 'box');
    box.setAttribute('role', 'dialog');
    box.setAttribute('aria-label', 'Price history');
    shadow.appendChild(box);
    keepToBadge(popover);
    document.documentElement.appendChild(popover);
    place(anchor);
    document.addEventListener('keydown', onKey, true);
    document.addEventListener('mousedown', onOutside, true);

    const render = (data, loading) => {
      box.textContent = '';
      const top = element('div', 'top');
      const brand = element('span');
      brand.innerHTML = PULSE_ICON;
      brand.append('PRICE PULSE · PRICE HISTORY');
      const close = element('button', 'x', '×');
      close.type = 'button';
      close.setAttribute('aria-label', 'Close');
      close.addEventListener('click', closeHistory);
      top.append(brand, close);
      box.appendChild(top);

      const local = data && data.local;
      const server = data && data.server;
      const history = server && server.history;
      const summary = local && local.summary;
      const currency = info.currency || (summary && summary.currency) || 'PKR';
      box.appendChild(element('span', 'title', (history && history.title) || info.title || (summary && summary.title) || 'This product'));
      box.appendChild(element('span', 'host', (history && history.storeName) || (summary && summary.host) || window.location.host));

      const now = element('div', 'now');
      const latestServer = history && history.points.length ? history.points[history.points.length - 1] : null;
      const price = info.price || (latestServer && latestServer.price) || (summary && summary.lastPrice);
      const was = info.was || (latestServer && latestServer.claimedOriginalPrice) || (summary && summary.lastWas);
      now.appendChild(element('span', 'price', money(currency, price)));
      if (was && Number(was) > Number(price)) {
        now.appendChild(element('span', 'was', money(currency, was)));
      }
      const verdict = (server && server.verdict && server.verdict.verdict) || (summary && summary.verdict);
      const onSale = was && Number(was) > Number(price);
      if (verdict && CHIPS[verdict] && !(verdict === 'GENUINE' && !onSale)) {
        const chip = element('span', 'chip', CHIPS[verdict][0]);
        chip.style.background = CHIPS[verdict][1];
        chip.style.color = CHIPS[verdict][2];
        now.appendChild(chip);
      }
      box.appendChild(now);

      const story = server && server.verdict && server.verdict.saleStory;
      if (story) {
        box.appendChild(saleSteps(story, currency));
      }

      // the shared history of all shoppers when the server has it, else what this browser saw
      const shared = history && history.points.length > 0;
      const points = shared
        ? history.points.map((p) => ({ price: Number(p.price), was: p.claimedOriginalPrice ? Number(p.claimedOriginalPrice) : null, at: p.observedAt }))
        : (local ? local.points.map((p) => ({ price: p.price, was: p.was, at: p.at })) : []);
      const prices = points.map((p) => p.price);
      box.appendChild(sparkline(prices));
      const stats = element('div', 'stats');
      const stat = (value, label) => {
        const cell = element('div', 'stat');
        cell.append(element('b', null, value), element('small', null, label));
        stats.appendChild(cell);
      };
      stat(prices.length ? money(currency, Math.min(...prices)) : '-', 'Lowest');
      stat(prices.length ? money(currency, Math.max(...prices)) : '-', 'Highest');
      stat(String(shared ? history.acceptedCount : prices.length), shared ? 'Prices, last 90 days' : 'Prices seen here');
      stat(points.length ? day(points[0].at) : '-', 'Tracked since');
      box.appendChild(stats);

      if (summary) {
        box.appendChild(element('span', 'note', 'On this computer: seen ' + summary.visits + ' time' +
          (summary.visits === 1 ? '' : 's') + ' since ' + day(summary.firstSeen) + '.'));
      }
      if (loading) {
        box.appendChild(element('span', 'note', 'Loading the shared history...'));
      } else if (!server && data && !data.productId) {
        box.appendChild(element('span', 'note', 'Log in to Price Pulse (toolbar icon) to add this product to the shared history.'));
      }
      if (points.length) {
        const list = element('ul', 'list');
        for (const point of points.slice(-6).reverse()) {
          const row = element('li');
          row.append(element('span', null, day(point.at)),
            element('span', null, money(currency, point.price) + (point.was ? '  (was ' + money(currency, point.was) + ')' : '')));
          list.appendChild(row);
        }
        box.appendChild(list);
      } else if (!loading) {
        box.appendChild(element('span', 'note', 'No price recorded yet.'));
      }

      const actions = element('div', 'actions');
      if (!info.onProductPage) {
        const open = element('button', 'btn light', 'Open product');
        open.type = 'button';
        open.addEventListener('click', () => { window.location.href = info.url; });
        actions.appendChild(open);
      }
      const productId = (data && data.productId) || info.productId;
      if (productId) {
        const full = element('button', 'btn', 'Full history');
        full.type = 'button';
        full.addEventListener('click', async () => {
          full.disabled = true;
          await send({ type: 'OPEN_PRODUCT_HISTORY', productId: productId });
          full.disabled = false;
        });
        actions.appendChild(full);
      }
      box.appendChild(actions);
    };

    const quick = await send({ type: 'LOCAL_SUMMARY', url: info.url });
    if (!popover) {
      return;
    }
    render({ local: quick.ok && quick.data ? { summary: quick.data, points: [] } : null, server: null,
      productId: info.productId }, true);
    const reply = await send({ type: 'GET_HISTORY', url: info.url, productId: info.productId });
    if (popover) {
      render(reply.ok ? reply.data : null, false);
      place(anchor);
    }
  }

  // ---------- start ----------

  // AdapterClass: the adapter of this shop; sendToBackground: content.js's message function.
  function start(AdapterClass, sendToBackground) {
    if (adapterClass || !AdapterClass || typeof AdapterClass.isProductLink !== 'function') {
      return;
    }
    adapterClass = AdapterClass;
    send = sendToBackground;
    viewObserver = new IntersectionObserver(onView, { threshold: 0.2 });
    placeObserver = new IntersectionObserver(onPlaceView, { threshold: 0.6 });
    window.addEventListener('pagehide', () => { // leaving the page: do not lose the cards just seen
      if (queue.length > 0) {
        send({ type: 'RECORD_CARDS', pageUrl: window.location.origin + window.location.pathname, cards: queue.splice(0, BATCH_SIZE) });
      }
    });
    scan();
    observer = new MutationObserver((changes) => {
      // our own badges do not count as a page change
      if (changes.some((change) => !(change.target instanceof Element && change.target.closest('[data-price-pulse]')) &&
          Array.from(change.addedNodes).some((node) => node.nodeType === 1 && !node.hasAttribute('data-price-pulse')))) {
        scanSoon();
      }
    });
    observer.observe(document.body || document.documentElement, { childList: true, subtree: true });
    window.addEventListener('scroll', () => { if (popover) { closeHistory(); } }, { passive: true });
  }

  return { start: start, openHistory: openHistory };
})();
