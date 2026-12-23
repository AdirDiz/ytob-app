// Ytob extras, part 4: Return YouTube Dislike.
// Like and dislike counts of the open video come from the app (returnyoutubedislikeapi.com)
// and are written into YouTube's own buttons. The dislike count is always added; the like
// count only when YouTube itself shows none. Both follow the user's own taps. All selectors
// are in selectors.js. Watch pages only (Shorts keep several videos in the page at once).

(function () {
  var X = YTOB_EXTRAS;
  if (!X.isTop) return;

  var MARK = 'data-ytob-count';          // our count element
  var BUTTON_MARK = 'data-ytob-count-btn';
  var votes = null;           // { id, likes, dislikes }
  var requestedFor = '';
  var pressedAtLoad = {};     // kind -> was it pressed when the counts arrived
  var misses = 0;
  var loggedFor = '';
  var touched = [];           // [{ button, removed: [classes], added: [classes] }]

  // Compact numbers that fit the narrow buttons of the mobile page.
  var CSS = [
    '[' + BUTTON_MARK + '] { width: auto !important; min-width: 0 !important; max-width: none !important;',
    '  padding-left: 10px !important; padding-right: 10px !important; overflow: visible !important; }',
    '[' + MARK + '] { font-size: 12px !important; line-height: 16px !important; white-space: nowrap !important;',
    '  margin-left: 4px !important; margin-right: 0 !important; overflow: visible !important;',
    '  max-width: none !important; text-overflow: clip !important; flex: none !important; }'
  ].join('\n');
  var style = null;

  function ensureStyle() {
    if (!style) {
      style = document.createElement('style');
      style.setAttribute('data-ytob', 'counts');
      style.textContent = CSS;
    }
    if (!style.isConnected) (document.head || document.documentElement).appendChild(style);
  }

  function S() { return YT_SELECTORS.dislike; }

  function onWatchPage() {
    return /^\/watch/.test(location.pathname);
  }

  function request() {
    var id = X.videoId();
    if (!id || !onWatchPage() || !X.config().dislikes || requestedFor === id) return;
    requestedFor = id;
    X.post({ type: 'votes', id: id });
  }

  X.onVideo(function () {
    votes = null;
    requestedFor = '';
    pressedAtLoad = {};
    misses = 0;
    clear();
    request();
  });

  X.onConfig(function () {
    if (!X.config().dislikes) clear();
    request();
    apply();
  });

  X.onMessage('votes', function (msg) {
    if (msg.id !== X.videoId()) return;
    if (msg.error || typeof msg.dislikes !== 'number') {
      requestedFor = '';
      X.retryLater('votes', request);
      return;
    }
    votes = { id: msg.id, likes: typeof msg.likes === 'number' ? msg.likes : -1, dislikes: msg.dislikes };
    apply();
  });

  function format(n) {
    var lang = document.documentElement.lang || navigator.language || 'ru';
    try {
      return new Intl.NumberFormat(lang, { notation: 'compact', maximumFractionDigits: 1 }).format(n);
    } catch (e) {
      return String(n);
    }
  }

  function findButtons() {
    var s = S();
    var group = X.query(s.group);
    var dislike = X.query(s.button, group || document);
    var like = X.query(s.likeButton, group || document);
    if (dislike && like === dislike) like = null;
    return { dislike: dislike, like: like };
  }

  function isPressed(button) {
    if (button.getAttribute('aria-pressed') === 'true') return true;
    var holder = button.closest('[aria-pressed]');
    return !!(holder && holder.getAttribute('aria-pressed') === 'true');
  }

  // YouTube's own count in the like button (not ours), if it shows one.
  function hasOwnCount(button) {
    var nodes = [];
    try { nodes = button.querySelectorAll(S().text.join(',')); } catch (e) { /* bad selector */ }
    for (var i = 0; i < nodes.length; i++) {
      var n = nodes[i];
      if (n.hasAttribute(MARK) || n.closest('[' + MARK + ']')) continue;
      if (/\d/.test(n.textContent || '') && n.getClientRects().length) return true;
    }
    return false;
  }

  function clear() {
    var nodes = document.querySelectorAll('[' + MARK + ']');
    for (var i = 0; i < nodes.length; i++) {
      if (nodes[i].parentNode) nodes[i].parentNode.removeChild(nodes[i]);
    }
    touched.forEach(function (t) {
      t.added.forEach(function (c) { t.button.classList.remove(c); });
      t.removed.forEach(function (c) { t.button.classList.add(c); });
      t.button.removeAttribute(BUTTON_MARK);
    });
    touched = [];
  }

  function record(button) {
    for (var i = 0; i < touched.length; i++) if (touched[i].button === button) return touched[i];
    var r = { button: button, removed: [], added: [] };
    touched.push(r);
    return r;
  }

  function putCount(button, kind, base) {
    var pressed = isPressed(button);
    if (!(kind in pressedAtLoad)) pressedAtLoad[kind] = pressed;
    var count = Math.max(0, base + (pressed ? 1 : 0) - (pressedAtLoad[kind] ? 1 : 0));
    var text = format(count);
    var s = S();

    var el = button.querySelector('[' + MARK + '="' + kind + '"]');
    if (!el) {
      // A count left in another button after YouTube re-used its elements.
      var stray = document.querySelectorAll('[' + MARK + '="' + kind + '"]');
      for (var i = 0; i < stray.length; i++) stray[i].parentNode.removeChild(stray[i]);
      el = document.createElement('div');
      el.setAttribute(MARK, kind);
      el.className = s.textClass;
      var icon = button.querySelector('.yt-spec-button-shape-next__icon, c3-icon, yt-icon');
      while (icon && icon.parentNode && icon.parentNode !== button && button.contains(icon.parentNode)) {
        icon = icon.parentNode;
      }
      if (icon && icon.parentNode === button) button.insertBefore(el, icon.nextSibling);
      else button.appendChild(el);
    }
    if (el.textContent !== text) el.textContent = text;

    // An icon-only button gets the "icon with text" look.
    var r = record(button);
    button.setAttribute(BUTTON_MARK, '');
    if (s.iconOnlyClass && button.classList.contains(s.iconOnlyClass)) {
      button.classList.remove(s.iconOnlyClass);
      if (r.removed.indexOf(s.iconOnlyClass) < 0) r.removed.push(s.iconOnlyClass);
    }
    if (s.iconLeadingClass && !button.classList.contains(s.iconLeadingClass)) {
      button.classList.add(s.iconLeadingClass);
      if (r.added.indexOf(s.iconLeadingClass) < 0) r.added.push(s.iconLeadingClass);
    }
    return text;
  }

  function apply() {
    if (!X.config().dislikes || !onWatchPage() || !votes || votes.id !== X.videoId()) return;
    var b = findButtons();
    if (!b.dislike) {
      if (loggedFor !== votes.id && ++misses >= 10) {
        loggedFor = votes.id;
        X.log('dislikes: dislike button not found (see selectors.js)');
      }
      return;
    }
    ensureStyle();
    var shown = 'dislikes ' + putCount(b.dislike, 'dislike', votes.dislikes);
    if (b.like && votes.likes >= 0) {
      var ours = b.like.querySelector('[' + MARK + '="like"]');
      if (ours || !hasOwnCount(b.like)) shown += ', likes ' + putCount(b.like, 'like', votes.likes);
    }
    if (loggedFor !== votes.id) {
      loggedFor = votes.id;
      misses = 0;
      X.log('dislikes: shown ' + shown);
    }
  }

  // YouTube redraws the buttons (after a tap, a new video, a rotation): keep the counts there.
  setInterval(function () {
    if (votes) apply();
  }, 1000);
  document.addEventListener('click', function () { if (votes) setTimeout(apply, 150); }, true);
})();
