// Reloads an open Sample Store page when an admin raised a price, started a sale or reset the store. The extension then
// reads the new price like on any page load. Asks only while the page is visible; offline: try again next time.
(function () {
  'use strict';

  // A product photo that cannot load (no internet during a presentation) is replaced by the shop's own drawing.
  function useFallback(image) {
    if (image.dataset.fallback && image.getAttribute('src') !== image.dataset.fallback) {
      image.src = image.dataset.fallback;
    }
  }
  for (const image of document.querySelectorAll('img[data-fallback]')) {
    image.addEventListener('error', () => useFallback(image));
    if (image.complete && image.naturalWidth === 0) {
      useFallback(image); // failed before this script ran
    }
  }
  const EVERY_MS = 3000;
  const shown = document.body.dataset.version;
  async function check() {
    if (document.visibilityState !== 'visible') {
      return;
    }
    try {
      const response = await fetch('/api/sample-store', { cache: 'no-store' });
      if (response.ok && (await response.json()).version !== shown) {
        window.location.reload();
      }
    } catch (offline) {
      // the shop page stays as it is
    }
  }
  setInterval(check, EVERY_MS);
  document.addEventListener('visibilitychange', check);
})();
