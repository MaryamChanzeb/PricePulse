// GenericAdapter - reads product pages of ANY online shop that publishes standard product data.
//
// Most brand websites (Shopify, WooCommerce, Magento and others) describe their product pages for search engines:
//   1. schema.org "Product" inside <script type="application/ld+json">   (read first)
//   2. microdata: itemprop="price", itemprop="sku", itemprop="name"
//   3. Open Graph / product meta tags: product:price:amount, og:title, og:image
// GenericAdapter reads those, so one class covers many shops. It runs on every site except the ones the shopper
// turned off in the popup (NFR-03); only a product page is ever sent. Like every adapter it returns null when it is not sure.

class GenericAdapter extends BaseAdapter {
  // Last in the adapter list: it handles any web page that the store-specific adapters do not.
  static matches(loc) {
    return loc.protocol === 'https:' || loc.protocol === 'http:';
  }

  structured() {
    if (this.cachedProduct === undefined) {
      this.cachedProduct = this.readStructuredProduct();
    }
    return this.cachedProduct;
  }

  meta(selector) {
    const element = this.document.querySelector(selector);
    return element && element.content ? element.content.trim() : null;
  }

  // A product page has at least a name and a price we can read.
  isProductPage() {
    return this.getTitle() !== null && this.getCurrentPrice() !== null;
  }

  getSku() {
    const product = this.structured();
    if (product) {
      for (const key of ['sku', 'productID', 'mpn', 'gtin13', 'gtin12', 'gtin14', 'gtin8', 'gtin']) {
        const value = product[key];
        if ((typeof value === 'string' && value.trim()) || typeof value === 'number') {
          return String(value).trim().slice(0, 100);
        }
      }
    }
    const microdata = this.document.querySelector('[itemprop="sku"]');
    if (microdata) {
      const value = (microdata.getAttribute('content') || microdata.textContent || '').trim();
      if (value) {
        return value.slice(0, 100);
      }
    }
    // No product code published: the page address identifies the product on this site.
    const path = this.location.pathname.replace(/\/+$/, '');
    return path ? ('page:' + path).slice(0, 100) : null;
  }

  getTitle() {
    const product = this.structured();
    if (product && typeof product.name === 'string' && product.name.trim()) {
      return product.name.trim();
    }
    return this.meta('meta[property="og:title"]') || this.textOf(['[itemprop="name"]', 'h1']);
  }

  getCurrentPrice() {
    const fromStructured = BaseAdapter.structuredPrice(this.structured());
    if (fromStructured) {
      return fromStructured;
    }
    const microdata = this.document.querySelector('[itemprop="price"]');
    if (microdata) {
      const value = BaseAdapter.parsePrice(microdata.getAttribute('content') || microdata.textContent);
      if (value) {
        return value;
      }
    }
    const fromMeta = BaseAdapter.parsePrice(this.meta('meta[property="product:price:amount"]') ||
      this.meta('meta[property="og:price:amount"]'));
    if (fromMeta) {
      return fromMeta;
    }
    // 4. Last fallback for shops that publish no product data (for example Sapphire): the visible price.
    const visible = this.visibleMainPrice();
    return visible ? BaseAdapter.parsePrice(visible.textContent) : null;
  }

  // ---------- visible-price fallback ----------
  // Rules, so that a wrong number is not sent (a wrong price would spoil the shared history):
  //  - the page must have a product title (h1) AND an "Add to cart / bag / Buy now" button (not a category page);
  //  - take the FIRST visible element after the title that contains exactly ONE amount with a currency (Rs, PKR, $, ...);
  //  - skip instalment prices, "shop the look" / related products, menus, header and footer, and crossed-out prices;
  //  - skip everything inside a product tile: a category page lists products in tiles, each with its own price and
  //    often its own "Add to bag" button shown on mouse-over, so neither counts for the page itself (bug B10).

  static get TILE() {
    return '[class*="product-tile"], [class*="product-item"], [class*="product-card"], [class*="grid-tile"], ' +
      '[class*="productTile"], [class*="productCard"]';
  }

  visibleMainPrice() {
    if (this.cachedMainPrice !== undefined) {
      return this.cachedMainPrice;
    }
    this.cachedMainPrice = this.findVisibleMainPrice();
    return this.cachedMainPrice;
  }

  // Where the product's own section starts: its title. Some shops (for example Sapphire) hide the h1 and show the
  // name in another element; a hidden h1 still marks the right place in the page, so it is used as the anchor.
  titleAnchor() {
    const candidates = this.document.querySelectorAll('h1, [class*="product-name"], [class*="product-title"], ' +
      '[class*="product__title"], [class*="productName"], [itemprop="name"]');
    for (const element of candidates) {
      if (this.isVisible(element) && (element.textContent || '').trim()) {
        return element;
      }
    }
    return this.document.querySelector('h1');
  }

  findVisibleMainPrice() {
    const title = this.titleAnchor();
    if (!title || !this.hasBuyButton()) {
      return null;
    }
    const skip = 'header, footer, nav, [class*="install"], [class*="baadmay"], [class*="emi"], [class*="related"], ' +
      '[class*="recommend"], [class*="upsell"], [class*="look"], [class*="carousel"], [class*="slider"], ' +
      '[class*="minicart"], [class*="mini-cart"], [class*="drawer"], [class*="total"]';
    const amountPattern = /(?:(?:Rs\.?|PKR|₨|Rupees|USD|AED|SAR|INR|EUR|GBP|\$|€|£|₹)\s*\d[\d,]*(?:\.\d+)?|\d[\d,]*(?:\.\d+)?\s*(?:PKR|Rs\.?|USD|AED|SAR))/gi;
    const candidates = this.document.querySelectorAll('[class*="price"], [itemprop="price"], [data-price]');
    for (const element of candidates) {
      if (!(title.compareDocumentPosition(element) & Node.DOCUMENT_POSITION_FOLLOWING)) {
        continue; // before the title: menus, banners
      }
      if (!this.isVisible(element) || element.closest(skip) || element.closest(GenericAdapter.TILE) ||
          this.isCrossedOut(element)) {
        continue;
      }
      const text = (element.textContent || '').trim();
      const amounts = text.match(amountPattern) || [];
      if (amounts.length === 1 && text.length <= 40) {
        return element;
      }
    }
    return null;
  }

  hasBuyButton() {
    const buttons = this.document.querySelectorAll('button, input[type="submit"], a[role="button"], [class*="add-to-cart"]');
    for (const button of buttons) {
      const text = ((button.textContent || '') + ' ' + (button.value || '')).trim();
      if (/add\s+to\s+(cart|bag|basket)|buy\s+now/i.test(text) && this.isVisible(button) &&
          !button.closest(GenericAdapter.TILE)) {
        return true;
      }
    }
    return false;
  }

  isCrossedOut(element) {
    if (element.closest('del, s, strike')) {
      return true;
    }
    const view = this.document.defaultView;
    return !!view && /line-through/.test(view.getComputedStyle(element).textDecorationLine || '');
  }

  // The crossed-out "was" price. Structured data first (Google's StrikethroughPrice / ListPrice),
  // then the usual crossed-out elements next to the price.
  getClaimedOriginalPrice() {
    const now = this.getCurrentPrice();
    if (!now) {
      return null;
    }
    const candidates = [];
    const product = this.structured();
    const offers = product && product.offers ? (Array.isArray(product.offers) ? product.offers[0] : product.offers) : null;
    const specs = offers && offers.priceSpecification
      ? (Array.isArray(offers.priceSpecification) ? offers.priceSpecification : [offers.priceSpecification]) : [];
    for (const spec of specs) {
      const type = String(spec.priceType || '');
      if (/Strikethrough|ListPrice|SRP|MSRP/i.test(type)) {
        candidates.push(BaseAdapter.parsePrice(spec.price));
      }
    }
    // Only next to THIS product's price: the whole page also has other products' crossed-out prices (bug B6).
    const area = this.priceArea();
    const selectors = ['del', 's', '[class*="compare-at"]', '[class*="compare_at"]', '[class*="old-price"]',
      '[class*="was-price"]', '[class*="price-was"]', '[class*="original-price"]', '[class*="regular-price"]',
      '[class*="price--compare"]', '[class*="strike"]'];
    if (area) {
      for (const selector of selectors) {
        for (const element of area.querySelectorAll(selector)) {
          if (this.isVisible(element)) {
            candidates.push(BaseAdapter.parsePrice(element.textContent));
            break;
          }
        }
      }
      // Shops that cross the old price out with CSS (text-decoration: line-through) instead of <del> or <s>.
      let checked = 0;
      for (const element of area.querySelectorAll('span, div, p, small, strong, b')) {
        if (++checked > 150) {
          break;
        }
        const text = (element.textContent || '').trim();
        if (element.children.length === 0 && text.length <= 30 && /\d/.test(text) &&
            this.isVisible(element) && this.isCrossedOut(element)) {
          candidates.push(BaseAdapter.parsePrice(text));
        }
      }
    }
    for (const candidate of candidates) {
      if (candidate && Number(candidate) > Number(now)) {
        return candidate;
      }
    }
    return null;
  }

  // A small label such as "-20%", "20% OFF" or "Sale" NEXT TO THE PRICE. Searching the whole page found the
  // shop's "SALE" menu link on a product that was not on sale (bug B6), so only the price area is searched.
  hasDiscountBadge() {
    const area = this.priceArea();
    if (!area) {
      return false;
    }
    const elements = area.querySelectorAll('[class*="sale"], [class*="discount"], [class*="badge"], [class*="saving"]');
    let checked = 0;
    for (const element of elements) {
      if (++checked > 60) {
        break;
      }
      const text = (element.textContent || '').trim();
      // Shop themes keep a hidden "Sale" badge in every page and only show it during a sale: count visible ones only.
      if (text.length > 0 && text.length <= 30 && /(\d+\s*%|\bsale\b|\boff\b|\bsave\b)/i.test(text) && this.isVisible(element)) {
        return true;
      }
    }
    return false;
  }

  // Same fallback chain as the price: structured data, meta tags, microdata, then the visible price text.
  getCurrency() {
    const product = this.structured();
    const offers = product && product.offers ? (Array.isArray(product.offers) ? product.offers[0] : product.offers) : null;
    const fromData = (offers && offers.priceCurrency) || this.meta('meta[property="product:price:currency"]') ||
      this.meta('meta[property="og:price:currency"]') || this.meta('meta[itemprop="priceCurrency"]');
    if (typeof fromData === 'string' && /^[A-Za-z]{3}$/.test(fromData.trim())) {
      return fromData.trim().toUpperCase();
    }
    const price = this.getPriceElement();
    return BaseAdapter.detectCurrency(price ? price.textContent : null);
  }

  getImageUrl() {
    const product = this.structured();
    if (product && product.image) {
      const image = Array.isArray(product.image) ? product.image[0] : product.image;
      if (typeof image === 'string') {
        return image;
      }
      if (image && typeof image.url === 'string') {
        return image.url;
      }
    }
    return this.meta('meta[property="og:image"]');
  }

  // The element the badge is drawn after: the visible price.
  getPriceElement() {
    const main = this.visibleMainPrice();
    if (main) {
      return main;
    }
    for (const selector of ['[itemprop="price"]:not(meta)', '[class*="product"] [class*="price"]', '[class*="price"]']) {
      for (const element of this.document.querySelectorAll(selector)) {
        if (this.isVisible(element)) {
          return element;
        }
      }
    }
    return null;
  }

  // The price element and the two levels around it: where the "was" price and the sale label of THIS product sit.
  priceArea() {
    const price = this.getPriceElement();
    if (!price) {
      return null;
    }
    let area = price;
    for (let level = 0; level < 2 && area.parentElement; level++) {
      area = area.parentElement;
    }
    return area;
  }

  // Shown on the screen (not display:none, not visibility:hidden)?
  isVisible(element) {
    const view = this.document.defaultView;
    if (!element || element.getClientRects().length === 0 || !view) {
      return false;
    }
    return view.getComputedStyle(element).visibility !== 'hidden';
  }
}
