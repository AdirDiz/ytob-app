// Ytob look, part 2: applies the styling.
// - compact: bottom sheets (the "⋮" menus, share, quality...) float above the page with side
//   margins, rounded corners and a width limit, with smaller rows and text, like the native
//   app; comments and description get smaller text and spacing.
// - hideShorts / hideClutter: hide the blocks listed in layout.js.
// - userCss: the user's own user.css, added last so it wins over everything else.
// Changes from the app menu arrive through window.__ytobStyle.setConfig(...) without a reload.
// Styles are built with textContent only (no innerHTML), which YouTube's Trusted Types allow.
//
// The injector provides STYLE_CONFIG ({ compact, hideShorts, hideClutter, userCss }).

(function () {
  if (window.top !== window) return;
  var L = YT_LAYOUT;
  var config = (typeof STYLE_CONFIG === 'object' && STYLE_CONFIG) || {};
  var SHEET = 'data-ytob-sheet';

  function log(text) {
    try {
      if (typeof YTOB_EXTRAS === 'object' && YTOB_EXTRAS) YTOB_EXTRAS.log('layout: ' + text);
    } catch (e) { /* no bridge */ }
  }

  // One rule per selector: a selector the WebView does not understand only loses its own rule.
  function rules(selectors, body) {
    return selectors.map(function (sel) { return sel + '{' + body + '}'; }).join('\n');
  }

  function within(prefix, selectors) {
    return selectors.map(function (sel) { return prefix + ' ' + sel; });
  }

  function compactCss() {
    var sheet = '[' + SHEET + ']';
    var items = within(sheet, L.sheetItems);
    var parts = [
      ':root{' +
        '--ytob-sheet-margin:8px;--ytob-sheet-radius:16px;--ytob-sheet-max-width:560px;' +
        '--ytob-item-height:44px;--ytob-item-font:14px;--ytob-item-icon:20px;--ytob-item-pad:16px;' +
        '--ytob-comment-font:13.5px;--ytob-comment-meta:12px;--ytob-comment-avatar:28px;' +
        '--ytob-panel-title:16px;--ytob-description-font:14px}',
      // A sheet fixed to the bottom: floating card with margins, centred and not wider than a phone.
      '[' + SHEET + '="float"]{left:var(--ytob-sheet-margin)!important;right:var(--ytob-sheet-margin)!important;' +
        'bottom:var(--ytob-sheet-margin)!important;width:auto!important;max-width:var(--ytob-sheet-max-width)!important;' +
        'margin-left:auto!important;margin-right:auto!important;border-radius:var(--ytob-sheet-radius)!important;' +
        'overflow:hidden!important;max-height:calc(100% - 2 * var(--ytob-sheet-margin) - 48px)!important}',
      // A sheet placed some other way: only centred and limited in width.
      '[' + SHEET + '="wide"]{max-width:var(--ytob-sheet-max-width)!important;margin-left:auto!important;' +
        'margin-right:auto!important;border-top-left-radius:var(--ytob-sheet-radius)!important;' +
        'border-top-right-radius:var(--ytob-sheet-radius)!important}',
      rules(items, 'min-height:var(--ytob-item-height)!important;font-size:var(--ytob-item-font)!important;' +
        'line-height:20px!important'),
      rules(within(sheet, ['.menu-item-button', '[role="menuitem"]', '[role="option"]']),
        'padding-top:0!important;padding-bottom:0!important;padding-left:var(--ytob-item-pad)!important;' +
        'padding-right:var(--ytob-item-pad)!important;min-height:var(--ytob-item-height)!important'),
      rules(items.map(function (s) { return s + ' :is(span,div,p,h3,h4,a,button)'; }),
        'font-size:inherit!important;line-height:inherit!important'),
      rules(items.map(function (s) { return s + ' :is(yt-icon,c3-icon,.yt-icon-shape)'; }),
        'width:var(--ytob-item-icon)!important;height:var(--ytob-item-icon)!important'),
      // Comments.
      rules(L.commentText, 'font-size:var(--ytob-comment-font)!important;line-height:1.45!important'),
      rules(L.commentHeader, 'font-size:var(--ytob-comment-meta)!important;line-height:1.4!important'),
      rules(L.commentAvatar, 'width:var(--ytob-comment-avatar)!important;height:var(--ytob-comment-avatar)!important;' +
        'min-width:var(--ytob-comment-avatar)!important'),
      rules(L.commentAvatar.map(function (s) { return s + ' img'; }),
        'width:100%!important;height:100%!important'),
      rules(L.commentBlock, 'padding-top:6px!important;padding-bottom:6px!important'),
      // Comments / description panel header and description text.
      rules(L.panelTitle, 'font-size:var(--ytob-panel-title)!important;line-height:22px!important'),
      rules(L.panelHeader, 'min-height:44px!important;padding-top:4px!important;padding-bottom:4px!important'),
      rules(L.descriptionText, 'font-size:var(--ytob-description-font)!important;line-height:1.45!important')
    ];
    return parts.concat(L.compactExtra).join('\n');
  }

  function hideCss(selectors) {
    return rules(selectors, 'display:none!important');
  }

  var styles = {};
  function style(name) {
    var el = styles[name];
    if (!el) {
      el = document.createElement('style');
      el.setAttribute('data-ytob', name);
      styles[name] = el;
    }
    return el;
  }

  // Order of the styles in <head>: ours first, the user's last.
  var ORDER = ['layout-compact', 'layout-shorts', 'layout-clutter', 'user-css'];

  function attach() {
    var parent = document.head || document.documentElement;
    if (!parent) return false;
    var wanted = [];
    ORDER.forEach(function (name) {
      var el = styles[name];
      if (!el) return;
      if (el.textContent) {
        wanted.push(el);
      } else if (el.parentNode) {
        el.parentNode.removeChild(el);
      }
    });
    var inPlace = wanted.every(function (el, i) {
      if (el.parentNode !== parent) return false;
      return i === 0 || !!(wanted[i - 1].compareDocumentPosition(el) & Node.DOCUMENT_POSITION_FOLLOWING);
    });
    if (!inPlace) wanted.forEach(function (el) { parent.appendChild(el); });
    return true;
  }

  function apply() {
    style('layout-compact').textContent = config.compact ? compactCss() : '';
    style('layout-shorts').textContent = config.hideShorts ? hideCss(L.shorts) : '';
    style('layout-clutter').textContent = config.hideClutter ? hideCss(L.clutter) : '';
    style('user-css').textContent = typeof config.userCss === 'string' ? config.userCss : '';
    if (!config.compact) unmarkSheets();
    attach();
    if (config.compact) scheduleScan();
  }

  // --- Bottom sheets -------------------------------------------------------------------------

  var candidateSelector = L.sheetCandidates.filter(valid).join(',');
  var panelSelector = L.panels.filter(valid).join(',');

  function valid(sel) {
    try { document.createDocumentFragment().querySelector(sel); return true; } catch (e) { return false; }
  }

  function inPanel(el) {
    if (!panelSelector) return false;
    try { return !!(el.closest(panelSelector) || el.querySelector(panelSelector)); } catch (e) { return false; }
  }

  function unmarkSheets() {
    var marked = document.querySelectorAll('[' + SHEET + ']');
    for (var i = 0; i < marked.length; i++) marked[i].removeAttribute(SHEET);
  }

  var logged = {};
  function describe(el) {
    var cls = (typeof el.className === 'string' ? el.className : (el.getAttribute('class') || ''))
      .trim().split(/\s+/).slice(0, 3).join('.');
    return el.tagName.toLowerCase() + (cls ? '.' + cls : '');
  }

  function logOnce(key, text) {
    if (logged[key]) return;
    logged[key] = true;
    log(text);
  }

  function reportSheet(el, kind, rect) {
    var row = null;
    var itemSel = L.sheetItems.filter(valid).join(',');
    try { row = itemSel ? el.querySelector(itemSel) : null; } catch (e) { row = null; }
    var text = row || el.querySelector('span, a, button');
    var font = text ? getComputedStyle(text).fontSize : '?';
    logOnce('sheet:' + describe(el), 'sheet ' + kind + ' ' + describe(el) + ' ' + Math.round(rect.width) + 'x' +
      Math.round(rect.height) + (row ? ' row ' + describe(row) + ' ' + Math.round(row.getBoundingClientRect().height) +
      'px' : ' no known rows') + ' font ' + font);
  }

  function reportPanel(panel) {
    var comment = panel.querySelector('[class*="comment" i], ytm-comment-renderer, ytm-comment-view-model');
    logOnce('panel:' + describe(panel) + (comment ? ':' + describe(comment) : ''), 'panel ' + describe(panel) +
      (comment ? ' comment ' + describe(comment) + ' font ' + getComputedStyle(comment).fontSize : ''));
  }

  function scan() {
    scanTimer = 0;
    if (!config.compact || !candidateSelector || !document.body) return;
    var vw = window.innerWidth;
    var vh = window.innerHeight;
    var list;
    try { list = document.querySelectorAll(candidateSelector); } catch (e) { return; }
    for (var i = 0; i < list.length; i++) {
      var el = list[i];
      if (el.hasAttribute(SHEET)) continue;
      if (el.parentElement && el.parentElement.closest('[' + SHEET + ']')) continue;
      if (inPanel(el)) continue;
      var rect = el.getBoundingClientRect();
      if (rect.height < 80 || rect.width < vw * 0.9) continue;
      if (rect.height > vh * 0.92) continue;
      if (Math.abs(rect.bottom - vh) > 4) continue;
      var cs = getComputedStyle(el);
      if (cs.position !== 'fixed' && cs.position !== 'absolute') continue;
      if (cs.visibility === 'hidden' || cs.display === 'none') continue;
      var kind = cs.position === 'fixed' && cs.bottom !== 'auto' ? 'float' : 'wide';
      el.setAttribute(SHEET, kind);
      reportSheet(el, kind, rect);
    }
    if (panelSelector) {
      var panels;
      try { panels = document.querySelectorAll(panelSelector); } catch (e) { panels = []; }
      for (var j = 0; j < panels.length; j++) {
        if (panels[j].getBoundingClientRect().height > 80) reportPanel(panels[j]);
      }
    }
  }

  var scanTimer = 0;
  function scheduleScan() {
    if (scanTimer) return;
    scanTimer = setTimeout(scan, 300);
  }

  // A sheet opens after a tap; it slides in, so look again once its animation has ended.
  function afterTap() {
    if (!config.compact) return;
    setTimeout(scan, 250);
    setTimeout(scan, 700);
  }

  function start() {
    attach();
    var observer = new MutationObserver(function (mutations) {
      attach();
      if (!config.compact) return;
      for (var i = 0; i < mutations.length; i++) {
        if (mutations[i].addedNodes.length) { scheduleScan(); break; }
      }
    });
    observer.observe(document.documentElement, { childList: true, subtree: true });
    document.addEventListener('click', afterTap, true);
    document.addEventListener('transitionend', function () { if (config.compact) scheduleScan(); }, true);
    ['yt-navigate-finish', 'state-navigateend'].forEach(function (type) {
      window.addEventListener(type, function () { attach(); scheduleScan(); }, true);
    });
  }

  var api = {
    setConfig: function (next) {
      if (!next || typeof next !== 'object') return;
      config = next;
      apply();
    }
  };
  try {
    Object.defineProperty(window, '__ytobStyle', { value: api, configurable: false, enumerable: false });
  } catch (e) { /* already defined */ }

  apply();
  if (!attach()) document.addEventListener('readystatechange', attach, { once: true });
  if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', start, { once: true });
  } else {
    start();
  }
})();
