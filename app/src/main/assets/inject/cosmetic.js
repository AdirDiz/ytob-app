// Ytob ad blocking, part 3: cosmetic filtering.
// Hides ad cards, banners and promo shelves with CSS. Every selector becomes its own rule,
// so one selector the WebView does not understand cannot disable the others.
// The style is built with textContent only (no innerHTML), which YouTube's Trusted Types
// policy allows.

(function () {
  var selectors = RULES.cosmetic || [];
  if (!selectors.length) return;
  var css = selectors.map(function (sel) {
    return sel + '{display:none!important}';
  }).join('\n');

  var style = document.createElement('style');
  style.setAttribute('data-ytob', 'cosmetic');
  style.textContent = css;

  function attach() {
    var parent = document.head || document.documentElement;
    if (!parent) return false;
    if (style.parentNode !== parent) parent.appendChild(style);
    return true;
  }

  if (!attach()) {
    document.addEventListener('readystatechange', attach, { once: true });
  }
  // YouTube rewrites <head> on some navigations; put the style back if it disappears.
  document.addEventListener('DOMContentLoaded', function () {
    attach();
    var observer = new MutationObserver(function () {
      if (!style.isConnected) attach();
    });
    observer.observe(document.documentElement, { childList: true, subtree: false });
    if (document.head) observer.observe(document.head, { childList: true });
  });
})();
