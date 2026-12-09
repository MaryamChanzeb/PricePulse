// SampleStoreAdapter - reads the Sample Store pages served by the Price Pulse server
// (http://localhost:8080/sample-store/*.html). They are test pages with labelled SAMPLE DATA, used to show
// every verdict type before real price history exists (SRS 6, "Early data").
// It overrides the same BaseAdapter methods as DarazAdapter, for a different page layout.

class SampleStoreAdapter extends BaseAdapter {
  static matches(loc) {
    return loc.hostname === 'localhost' && loc.port === '8080' && loc.pathname.startsWith('/sample-store/');
  }

  // Product pages are /sample-store/<sku>.html and /sample-store/zaydan/<sku>.html (the made-up shop Zaydan);
  // index.html and shop.html are lists.
  static isProductLink(url) {
    const match = url.pathname.match(/^\/sample-store\/(?:zaydan\/)?([\w-]+)\.html$/);
    return match !== null && match[1] !== 'index' && match[1] !== 'shop';
  }

  static skuFromLink(url) {
    const match = url.pathname.match(/^\/sample-store\/(?:zaydan\/)?([\w-]+)\.html$/);
    return match ? match[1] : null;
  }

  productRoot() {
    return this.document.querySelector('[data-product-sku]');
  }

  isProductPage() {
    return this.productRoot() !== null;
  }

  getSku() {
    const root = this.productRoot();
    const sku = root ? root.getAttribute('data-product-sku') : null;
    return sku && sku.trim() ? sku.trim() : null;
  }

  getTitle() {
    return this.textOf(['.product-title']);
  }

  getCurrentPrice() {
    return BaseAdapter.parsePrice(this.textOf(['.price-now']));
  }

  getClaimedOriginalPrice() {
    const was = BaseAdapter.parsePrice(this.textOf(['.price-was']));
    const now = this.getCurrentPrice();
    if (!was || !now || Number(was) <= Number(now)) {
      return null;
    }
    return was;
  }

  hasDiscountBadge() {
    return this.document.querySelector('.discount-badge') !== null;
  }

  getCurrency() {
    return 'PKR';
  }

  getPriceElement() {
    return this.firstElement(['.price-box']);
  }
}
