// Ytob extras, part 4: Return YouTube Dislike.
// The dislike count of the open video comes from the app (returnyoutubedislikeapi.com) and is
// written into YouTube's own dislike button, styled like the like count beside it. All
// selectors are in selectors.js. The count follows the user's own tap on "dislike".
// Watch pages only (Shorts keep several videos in the page at once).

(function () {
  var X = YTOB_EXTRAS;
  if (!X.isTop) return;

  var MARK = 'data-ytob-dislikes';
  var votes = null;           // { id, dislikes }
  var requestedFor = '';
  var pressedAtLoad = null;   // was "dislike" already pressed when the count arrived
  var misses = 0;
  var loggedFor = '';
  var touched = [];           // [{ button, removed: [classes], added: [classes] }]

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
    pressedAtLoad = null;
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
      return;
    }
    votes = { id: msg.id, dislikes: msg.dislikes };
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

  function clear() {
    var nodes = document.querySelectorAll('[' + MARK + ']');
    for (var i = 0; i < nodes.length; i++) {
      if (nodes[i].parentNode) nodes[i].parentNode.removeChild(nodes[i]);
    }
    touched.forEach(function (t) {
      t.added.forEach(function (c) { t.button.classList.remove(c); });
      t.removed.forEach(function (c) { t.button.classList.add(c); });
    });
    touched = [];
  }

  function apply() {
    if (!X.config().dislikes || !onWatchPage() || !votes || votes.id !== X.videoId()) return;
    var b = findButtons();
    var button = b.dislike;
    if (!button) {
      if (loggedFor !== votes.id && ++misses >= 10) {
        loggedFor = votes.id;
        X.log('dislikes: dislike button not found (see selectors.js)');
      }
      return;
    }

    var pressed = isPressed(button);
    if (pressedAtLoad === null) pressedAtLoad = pressed;
    var count = Math.max(0, votes.dislikes + (pressed ? 1 : 0) - (pressedAtLoad ? 1 : 0));
    var text = format(count);

    var el = button.querySelector('[' + MARK + ']');
    if (!el) {
      // Some other button kept an old count after YouTube re-used the elements.
      clear();
      el = document.createElement('div');
      el.setAttribute(MARK, '');
      var s = S();
      var likeText = b.like && X.query(s.text, b.like);
      el.className = (likeText && likeText.className) || s.textClass;
      var icon = button.querySelector('.yt-spec-button-shape-next__icon, c3-icon, yt-icon');
      while (icon && icon.parentNode && icon.parentNode !== button && button.contains(icon.parentNode)) {
        icon = icon.parentNode;
      }
      if (icon && icon.parentNode === button) button.insertBefore(el, icon.nextSibling);
      else button.appendChild(el);
    }
    if (el.textContent !== text) el.textContent = text;

    // An icon-only button gets the "icon with text" look of the like button.
    var s2 = S();
    var record = null;
    for (var i = 0; i < touched.length; i++) if (touched[i].button === button) record = touched[i];
    if (!record) {
      record = { button: button, removed: [], added: [] };
      touched.push(record);
    }
    if (s2.iconOnlyClass && button.classList.contains(s2.iconOnlyClass)) {
      button.classList.remove(s2.iconOnlyClass);
      if (record.removed.indexOf(s2.iconOnlyClass) < 0) record.removed.push(s2.iconOnlyClass);
    }
    if (s2.iconLeadingClass && !button.classList.contains(s2.iconLeadingClass)) {
      button.classList.add(s2.iconLeadingClass);
      if (record.added.indexOf(s2.iconLeadingClass) < 0) record.added.push(s2.iconLeadingClass);
    }

    if (loggedFor !== votes.id) {
      loggedFor = votes.id;
      misses = 0;
      X.log('dislikes: shown ' + text);
    }
  }

  // YouTube redraws the buttons (after a tap, a new video, a rotation): keep the count there.
  setInterval(function () {
    if (votes) apply();
  }, 1000);
  document.addEventListener('click', function () { if (votes) setTimeout(apply, 150); }, true);
})();
