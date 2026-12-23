// Ytob media module: background playback, media controls and the "video fills the window"
// mode used by picture-in-picture and the in-app mini player.
//
// 1. Page visibility. YouTube pauses the video when the page reports it is hidden. While
//    background playback is on, document.hidden / visibilityState always say "visible" and
//    visibilitychange events never reach the page.
// 2. Bridge. The current video's state (playing, position, title, artwork...) is sent to the
//    app, which shows it in the notification, on the lock screen and in PiP. The app sends
//    commands back through window.__ytobMedia.command(name, arg).
// 3. Fill mode. Shows only the video, filling the whole (small) window.
//
// The injector provides MEDIA_CONFIG ({ background: bool }) and STEALTH (prelude helpers).

(function () {
  var CFG = (typeof MEDIA_CONFIG === 'object' && MEDIA_CONFIG) || {};
  var spoof = !!CFG.background;
  var inBackground = false;
  var isTop = window.top === window;
  var commandedPauseAt = 0;   // when the app's own controls last asked for a pause

  // Short diagnostic log, readable in the app menu ("Журнал воспроизведения").
  // A line repeated many times in a row (YouTube retrying a blocked pause) is sent once,
  // then as a count when something else happens.
  var lastLog = '';
  var lastLogRepeats = 0;

  function log(text) {
    if (!isTop) return;
    text = String(text).slice(0, 900);
    if (text === lastLog) {
      lastLogRepeats++;
      return;
    }
    if (lastLogRepeats > 0) post({ type: 'log', msg: '(previous line repeated ' + lastLogRepeats + ' more times)' });
    lastLog = text;
    lastLogRepeats = 0;
    post({ type: 'log', msg: text });
  }

  function callerStack(depth) {
    var stack = '';
    try { stack = new Error().stack || ''; } catch (e) { /* ignore */ }
    return stack.split('\n').slice(2, 2 + (depth || 3)).map(function (line) {
      return line.trim().replace(/^at /, '').replace(/https:\/\/[^/]+/g, '').slice(0, 90);
    }).join(' < ');
  }


  // ---------------------------------------------------------------- 1. Page visibility

  var docProto = Document.prototype;

  function patchGetter(name, fakeValue) {
    var desc = Object.getOwnPropertyDescriptor(docProto, name);
    if (!desc || typeof desc.get !== 'function') return;
    var original = desc.get;
    var getter = function () {
      return spoof ? fakeValue : original.call(this);
    };
    STEALTH.disguise(getter, original);
    try {
      Object.defineProperty(docProto, name, {
        configurable: true,
        enumerable: desc.enumerable,
        get: getter
      });
    } catch (e) { /* keep the native getter */ }
  }

  patchGetter('hidden', false);
  patchGetter('webkitHidden', false);
  patchGetter('visibilityState', 'visible');
  patchGetter('webkitVisibilityState', 'visible');

  var nativeHasFocus = docProto.hasFocus;
  if (typeof nativeHasFocus === 'function') {
    // The window loses focus in PiP, behind the notification shade and on the lock screen.
    var hasFocus = function hasFocus() {
      if (spoof) return true;
      return nativeHasFocus.call(this);
    };
    STEALTH.disguise(hasFocus, nativeHasFocus);
    docProto.hasFocus = hasFocus;
  }

  // Registered first (document start) and in the capture phase on window, so these run
  // before any listener of the page and can stop the event for all of them.
  function stopVisibilityEvent(e) {
    log(e.type + (spoof ? ' (hidden from page)' : ''));
    if (spoof) e.stopImmediatePropagation();
  }
  window.addEventListener('visibilitychange', stopVisibilityEvent, true);
  window.addEventListener('webkitvisibilitychange', stopVisibilityEvent, true);
  ['blur', 'freeze'].forEach(function (type) {
    window.addEventListener(type, function (e) {
      if (!spoof) return;
      if (type === 'blur' && e.target !== window) return;          // an element lost focus
      log(type + ' (hidden from page)');
      e.stopImmediatePropagation();
    }, true);
  });

  function windowFocused() {
    try { return nativeHasFocus.call(document); } catch (e) { return true; }
  }

  // Everything below works on the top page only (not in iframes).
  if (!isTop) return;

  // ---------------------------------------------------------------- Pause guard
  // While background mode is on and the user cannot reach YouTube's own controls (app in
  // the background, PiP, mini player, window without focus), a pause() that the app's
  // controls did not ask for is YouTube stopping background playback: ignore it.
  var nativePause = HTMLMediaElement.prototype.pause;
  var lastPauseCallAt = 0;

  function userCannotReachPlayer() {
    return inBackground || fillOn || !windowFocused();
  }

  function shouldBlockPause(media) {
    if (!spoof || !(media instanceof HTMLVideoElement) || media.ended) return false;
    // A paused video stays paused anyway: blocking would only leave YouTube's player sure it
    // asked for a pause that never happened.
    if (media.paused) return false;
    if (Date.now() - commandedPauseAt < 1500) return false;
    // In these states YouTube's own buttons cannot be tapped (the app is hidden, the page
    // has no focus, or only the video is shown), so the pause did not come from the user.
    return userCannotReachPlayer();
  }

  // YouTube does not give up on a blocked pause: on a video opened from a list (liked videos,
  // a playlist) in PiP it asked about four times a second for minutes. Each blocked pause
  // leaves YouTube's player in the state "paused" while the video plays; back on screen its
  // buttons and the list then act on the wrong state. They are counted, and the state is put
  // right when the user can reach the player again (syncAfterBlockedPauses).
  var blockedPauses = 0;
  var blockedBurst = 0;
  var lastBlockedAt = 0;

  function playerStateText() {
    var api = playerApi();
    var s = -9;
    try { if (api && typeof api.getPlayerState === 'function') s = api.getPlayerState(); } catch (e) { /* ignore */ }
    return { '-1': 'unstarted', '0': 'ended', '1': 'playing', '2': 'paused', '3': 'buffering', '5': 'cued' }[s] || 'unknown';
  }

  var pauseHook = function pause() {
    if (shouldBlockPause(this)) {
      var now = Date.now();
      blockedPauses++;
      if (now - lastBlockedAt > 3000) {
        // The first one of a burst: where it comes from (deeper than usual) and what YouTube's
        // player thinks, once. The repeats are counted by log() without a new stack each time.
        blockedBurst = 0;
        log('blocked pause() from ' + callerStack(8) + '; player ' + playerStateText() +
          ', page ' + (location.pathname + location.search).slice(0, 60));
      }
      blockedBurst++;
      lastBlockedAt = now;
      if (blockedBurst > 1) log('blocked pause() again');
      return undefined;
    }
    lastPauseCallAt = Date.now();
    if (this instanceof HTMLVideoElement) log('pause() from ' + callerStack());
    return nativePause.apply(this, arguments);
  };
  STEALTH.disguise(pauseHook, nativePause);
  HTMLMediaElement.prototype.pause = pauseHook;

  // The user can reach the player again (back from PiP, app on screen). If YouTube's pauses
  // were blocked meanwhile, its player may still think the video is paused while it plays:
  // it is told the video plays, so its own buttons and the next page start from the truth.
  function syncAfterBlockedPauses(why) {
    if (!blockedPauses) return;
    var count = blockedPauses;
    blockedPauses = 0;
    lastBlockedAt = 0;
    var v = findVideo();
    if (!v || v.paused || v.ended) return;
    var state = playerStateText();
    log(why + ': ' + count + ' blocked pause(s) before, video plays, player ' + state);
    if (state !== 'paused') return;
    var api = playerApi();
    try {
      if (api) {
        api.playVideo();
        log('player told the video plays');
      }
    } catch (e) { /* ignore */ }
  }

  // Ytob itself stops a Short that is no longer the current one. That pause goes straight to
  // the element: it must not open a window in which YouTube's own pause() calls get through
  // (they used to, right after a Shorts switch in PiP, and the new Short stood still).
  var ownPauseAt = typeof WeakMap === 'function' ? new WeakMap() : null;

  function pauseOther(media) {
    if (!media || media.paused) return;
    if (ownPauseAt) ownPauseAt.set(media, Date.now());
    try { nativePause.call(media); } catch (e) { /* ignore */ }
  }

  // ---------------------------------------------------------------- 2. Bridge

  var pageMeta = null;      // what YouTube itself puts into navigator.mediaSession.metadata
  var handlers = {};        // navigator.mediaSession action handlers set by YouTube

  var mediaSession = navigator.mediaSession;
  if (mediaSession) {
    var msProto = Object.getPrototypeOf(mediaSession);
    var metaDesc = Object.getOwnPropertyDescriptor(msProto, 'metadata');
    if (metaDesc && typeof metaDesc.set === 'function') {
      var nativeSetMeta = metaDesc.set;
      var setMeta = function (value) {
        pageMeta = value || null;
        schedule();
        return nativeSetMeta.call(this, value);
      };
      STEALTH.disguise(setMeta, nativeSetMeta);
      try {
        Object.defineProperty(msProto, 'metadata', {
          configurable: true,
          enumerable: metaDesc.enumerable,
          get: metaDesc.get,
          set: setMeta
        });
      } catch (e) { /* keep native */ }
    }
    var nativeSetAction = msProto.setActionHandler;
    if (typeof nativeSetAction === 'function') {
      var setActionHandler = function setActionHandler(action, handler) {
        handlers[action] = typeof handler === 'function' ? handler : null;
        schedule();
        return nativeSetAction.apply(this, arguments);
      };
      STEALTH.disguise(setActionHandler, nativeSetAction);
      msProto.setActionHandler = setActionHandler;
    }
  }

  // On a Shorts page every Short can have its own <video>: the one that last started playing
  // (or that shortsStep picked) is the current one.
  var activeShort = null;

  function findVideo() {
    if (activeShort && activeShort.isConnected && /^\/shorts\//.test(location.pathname)) return activeShort;
    return document.querySelector('#movie_player video') ||
      document.querySelector('video.html5-main-video') ||
      document.querySelector('video');
  }

  function playerApi() {
    var p = document.getElementById('movie_player');
    return p && typeof p.playVideo === 'function' ? p : null;
  }

  function pageKind() {
    var path = location.pathname;
    if (/^\/(watch|live\/)/.test(path)) return 'watch';
    if (/^\/shorts\//.test(path)) return 'shorts';
    return '';
  }

  function videoId() {
    var m = /[?&]v=([\w-]{6,})/.exec(location.search);
    if (m) return m[1];
    m = /^\/(?:shorts|live)\/([\w-]{6,})/.exec(location.pathname);
    return m ? m[1] : '';
  }

  function isAdShowing() {
    var p = document.querySelector('.html5-video-player');
    return !!(p && p.classList.contains('ad-showing'));
  }

  function textOf(selector) {
    var el = document.querySelector(selector);
    return el ? (el.textContent || '').trim() : '';
  }

  function metadata() {
    var title = '';
    var artist = '';
    var artwork = '';
    if (pageMeta) {
      title = pageMeta.title || '';
      artist = pageMeta.artist || '';
      var art = pageMeta.artwork || [];
      var best = 0;
      for (var i = 0; i < art.length; i++) {
        var size = parseInt(String(art[i].sizes || '0').split('x')[0], 10) || 1;
        if (art[i].src && size >= best) { best = size; artwork = art[i].src; }
      }
    }
    if (!title) {
      title = textOf('.slim-video-information-title') ||
        textOf('h2.slim-video-metadata-title') ||
        document.title.replace(/\s*-\s*YouTube\s*$/, '');
    }
    if (!artist) {
      artist = textOf('.slim-owner-channel-name') ||
        textOf('ytm-slim-owner-renderer .yt-core-attributed-string') ||
        textOf('.slim-owner-icon-and-title h3');
    }
    var id = videoId();
    if (!artwork && id) artwork = 'https://i.ytimg.com/vi/' + id + '/hqdefault.jpg';
    return { title: title, artist: artist, artwork: artwork };
  }

  function snapshot() {
    var v = findVideo();
    var kind = pageKind();
    var meta = metadata();
    var has = !!(v && kind && (v.currentSrc || v.src));
    var duration = v && isFinite(v.duration) ? Math.round(v.duration * 1000) : 0;
    return {
      type: 'state',
      has: has,
      kind: kind,
      playing: !!(has && !v.paused && !v.ended),
      position: has ? Math.round((v.currentTime || 0) * 1000) : 0,
      duration: has ? duration : 0,
      rate: has ? (v.playbackRate || 1) : 1,
      width: has ? (v.videoWidth || 0) : 0,
      height: has ? (v.videoHeight || 0) : 0,
      title: meta.title,
      artist: meta.artist,
      artwork: meta.artwork,
      ad: isAdShowing(),
      next: !!handlers.nexttrack || kind === 'shorts',
      prev: !!handlers.previoustrack || kind === 'shorts',
      url: location.href
    };
  }

  function post(obj) {
    var text = JSON.stringify(obj);
    try {
      if (typeof ytobMedia !== 'undefined' && ytobMedia && typeof ytobMedia.postMessage === 'function') {
        ytobMedia.postMessage(text);
        return;
      }
    } catch (e) { /* fall through */ }
    try {
      if (window.YtobMediaJs && typeof window.YtobMediaJs.post === 'function') window.YtobMediaJs.post(text);
    } catch (e) { /* no bridge */ }
  }

  var lastSent = '';
  var timer = 0;

  function send(force) {
    var state = snapshot();
    // Position alone changes all the time; it only matters together with an event.
    var key = JSON.stringify([state.has, state.playing, state.duration, state.rate, state.width,
      state.height, state.title, state.artist, state.artwork, state.ad, state.next, state.prev, state.url]);
    if (!force && key === lastSent) return;
    lastSent = key;
    post(state);
    if (fillOn) applyFill();
  }

  function schedule() {
    if (timer) return;
    timer = setTimeout(function () {
      timer = 0;
      send(true);
    }, 120);
  }

  // Media events do not bubble, but they pass the document in the capture phase.
  ['play', 'playing', 'pause', 'ended', 'seeked', 'ratechange', 'durationchange',
    'loadedmetadata', 'emptied', 'resize'].forEach(function (type) {
    document.addEventListener(type, function (e) {
      if (!(e.target instanceof HTMLVideoElement)) return;
      if (type === 'pause') onPause(e.target);
      if (type === 'play') log('play');
      if (type === 'playing' && /^\/shorts\//.test(location.pathname)) activeShort = e.target;
      schedule();
    }, true);
  });

  // Title, page and artwork changes without a media event (YouTube is a single-page app).
  setInterval(function () { send(false); }, 1500);

  // Stall watch: a page that hangs runs no timers. When the app is on screen and a 1 s timer
  // comes much too late, the page was stuck that long; the log then shows what came before.
  var lastTick = Date.now();
  setInterval(function () {
    var now = Date.now();
    var late = now - lastTick - 1000;
    lastTick = now;
    if (!inBackground && late > 2000) log('page was stuck for ' + (Math.round(late / 100) / 10) + ' s');
  }, 1000);

  // While the app is in the background, a pause that did not come from the user (the app's
  // controls) is YouTube stopping the video because it thinks the page is hidden: resume it.
  var resumeTimes = [];

  function onPause(video) {
    var bySite = Date.now() - lastPauseCallAt < 300;
    var own = ownPauseAt && Date.now() - (ownPauseAt.get(video) || 0) < 1000;
    log('paused' + (video.ended ? ' (ended)' : '') + (own ? ' by Ytob' + (pageKind() === 'shorts' ? ' (not the current Short)' : '') :
      bySite ? '' : ' by the browser, not by pause()') +
      ' bg=' + inBackground + ' focus=' + windowFocused() + ' fill=' + fillOn);
    if (!spoof || video.ended || own) return;
    // In PiP the window keeps its focus, so fill mode counts too: nobody can tap YouTube's
    // own pause button there.
    if (!userCannotReachPlayer()) return;
    if (video !== findVideo()) return;   // not the current Short
    if (Date.now() - commandedPauseAt < 2000) return;
    var now = Date.now();
    resumeTimes = resumeTimes.filter(function (t) { return now - t < 60000; });
    if (resumeTimes.length >= 8) { log('auto-resume limit reached'); return; }
    resumeTimes.push(now);
    if (!bySite) {
      // Nobody called pause(): Android may have given the sound to a call or another app.
      // The app looks once the other one had time to start (see resumeAnswer). A Short also
      // stops like this when YouTube moves its element, so it waits less.
      resumeCandidate = video;
      setTimeout(function () {
        if (resumeCandidate === video && video.paused && !video.ended) post({ type: 'resumeCheck' });
      }, pageKind() === 'shorts' ? 600 : 1500);
      return;
    }
    setTimeout(function () {
      if (video.paused && !video.ended && Date.now() - commandedPauseAt >= 2000) {
        log('auto-resume');
        doPlay(video);
      }
    }, 250);
  }

  var resumeCandidate = null;

  // The app's answer to "resumeCheck": [busy] says who uses the sound now ('' = nobody).
  // After a short interruption Chromium goes on playing by itself.
  function resumeAnswer(busy) {
    var video = resumeCandidate;
    resumeCandidate = null;
    if (!video || !video.paused || video.ended || video !== findVideo()) return;
    if (Date.now() - commandedPauseAt < 2000 || !userCannotReachPlayer()) return;
    if (busy) { log('stays paused, sound is used by: ' + busy); return; }
    log('auto-resume');
    doPlay(video);
  }

  function doPlay(video) {
    var api = playerApi();
    if (api) {
      try { api.playVideo(); return; } catch (e) { /* fall back */ }
    }
    if (!video) return;
    try {
      var p = video.play();
      if (p && typeof p.catch === 'function') p.catch(function () {});
    } catch (e) { /* ignore */ }
  }

  function doPause(video) {
    commandedPauseAt = Date.now();
    var api = playerApi();
    if (api && typeof api.pauseVideo === 'function') {
      try { api.pauseVideo(); return; } catch (e) { /* fall back */ }
    }
    if (video) video.pause();
  }

  function seekTo(video, ms) {
    if (!video) return;
    var seconds = Math.max(0, ms / 1000);
    if (isFinite(video.duration) && video.duration > 0) seconds = Math.min(seconds, video.duration - 0.25);
    var api = playerApi();
    if (api && typeof api.seekTo === 'function') {
      try { api.seekTo(seconds, true); return; } catch (e) { /* fall back */ }
    }
    try { video.currentTime = seconds; } catch (e) { /* not seekable */ }
  }

  // ---------------------------------------------------------------- Shorts: previous / next
  // m.youtube.com shows Shorts as a vertical list that snaps to one Short per screen. The app's
  // rewind / forward / previous / next buttons (PiP, notification, lock screen, headset) move
  // that list one screen up or down. If the list does not move, the arrow keys are tried.

  function scrollerOf(video) {
    var vh = window.innerHeight || 1;
    var list = [];
    for (var el = video && video.parentElement; el; el = el.parentElement) list.push(el);
    var extra = document.querySelectorAll('#player-shorts-container, [class*="reel" i], [id*="shorts" i], [class*="shorts" i]');
    for (var i = 0; i < extra.length && i < 200; i++) list.push(extra[i]);
    for (var j = 0; j < list.length; j++) {
      var el2 = list[j];
      if (el2 === document.body || el2 === document.documentElement) continue;
      if (el2.scrollHeight - el2.clientHeight < vh * 0.5) continue;
      var oy = getComputedStyle(el2).overflowY;
      if (oy === 'auto' || oy === 'scroll' || oy === 'hidden') return el2;
    }
    var page = document.scrollingElement || document.documentElement;
    return page && page.scrollHeight - page.clientHeight >= vh * 0.5 ? page : null;
  }

  function describeEl(el) {
    if (!el) return 'none';
    var cls = (el.getAttribute && el.getAttribute('class') || '').trim().split(/\s+/).slice(0, 2).join('.');
    return el.tagName.toLowerCase() + (el.id ? '#' + el.id : '') + (cls ? '.' + cls : '');
  }

  var stepAt = 0;

  // The <video> whose middle is closest to the middle of the screen (the Short on screen).
  function centredVideo() {
    var list = document.querySelectorAll('video');
    var mid = window.innerHeight / 2;
    var best = null;
    var bestDist = Infinity;
    for (var i = 0; i < list.length; i++) {
      var r = list[i].getBoundingClientRect();
      if (r.height < 50 || r.width < 50) continue;
      var dist = Math.abs((r.top + r.bottom) / 2 - mid);
      if (dist < bestDist) { bestDist = dist; best = list[i]; }
    }
    return best;
  }

  // The <video> that really plays the new Short: playing, with a picture (videoWidth > 0) and
  // its time moving. Right after a switch the carousel still animates and the video in the
  // middle of the screen can be a preloaded neighbour that shows only its first frame.
  var lastTimes = typeof WeakMap === 'function' ? new WeakMap() : null;

  var bestMoving = false;

  function playingVideo() {
    bestMoving = false;
    var list = document.querySelectorAll('video');
    var best = null;
    var bestScore = -1;
    var mid = window.innerHeight / 2;
    for (var i = 0; i < list.length; i++) {
      var v = list[i];
      if (v.paused || v.ended || v.readyState < 2) continue;
      var t = v.currentTime || 0;
      var prev = lastTimes ? lastTimes.get(v) : undefined;
      if (lastTimes) lastTimes.set(v, t);
      var moving = prev !== undefined && t !== prev;
      var r = v.getBoundingClientRect();
      var score = (moving ? 4 : 0) + (v.videoWidth > 0 ? 2 : 0) + (r.height > 50 ? 1 : 0) -
        Math.min(1, Math.abs((r.top + r.bottom) / 2 - mid) / (window.innerHeight || 1));
      if (score > bestScore) { bestScore = score; best = v; bestMoving = moving; }
    }
    return best;
  }

  function settleOn(dir, why, tries) {
    var v = playingVideo();
    if (!v) {
      // Nothing plays yet: start the Short on screen.
      var c = centredVideo();
      if (c && c.paused) {
        try {
          var p = c.play();
          if (p && typeof p.catch === 'function') p.catch(function () {});
        } catch (e) { /* ignore */ }
      }
    }
    var ready = !!(v && v.videoWidth > 0 && (bestMoving || !lastTimes));
    if (!ready && tries > 0) {
      setTimeout(function () { settleOn(dir, why, tries - 1); }, 300);
      return;
    }
    if (!v) activeShort = centredVideo() || activeShort;
    if (v) {
      activeShort = v;
      // Only the new Short may play: the previous one would keep its sound otherwise.
      var list = document.querySelectorAll('video');
      for (var i = 0; i < list.length; i++) {
        if (list[i] !== v) pauseOther(list[i]);
      }
    }
    log('shorts: now ' + location.pathname + (v ? ', playing ' + (v.videoWidth || 0) + 'x' + (v.videoHeight || 0) +
      (v === centredVideo() ? '' : ' (not the centred one)') : ', nothing playing'));
    if (stepRefill) {
      stepRefill = false;
      setFill(true);
    }
    refreshFill();
    schedule();
  }

  // Fill mode shows the player of the active Short; when another <video> takes over, the
  // window follows it (otherwise it shows a still frame while the sound comes from elsewhere).
  function refreshFill() {
    if (!fillOn) return;
    var v = findVideo();
    if (v && v !== fillVideo) {
      log('shorts: window follows the playing video ' + (v.videoWidth || 0) + 'x' + (v.videoHeight || 0));
      applyFill();
    }
  }

  var stepRefill = false;

  // The carousel items: the scroller's children, or the children of its only child.
  function carouselItems(scroller) {
    if (!scroller) return [];
    var box = scroller;
    for (var depth = 0; depth < 3 && box.children.length === 1; depth++) box = box.children[0];
    var out = [];
    for (var i = 0; i < box.children.length; i++) {
      var r = box.children[i].getBoundingClientRect();
      if (r.height > 50) out.push(box.children[i]);
    }
    return out;
  }

  function currentItem(items, scroller) {
    var v = findVideo();
    for (var i = 0; i < items.length; i++) {
      if (v && items[i].contains(v)) return i;
    }
    var top = scroller.getBoundingClientRect().top;
    var best = -1;
    var dist = Infinity;
    for (var j = 0; j < items.length; j++) {
      var d = Math.abs(items[j].getBoundingClientRect().top - top);
      if (d < dist) { dist = d; best = j; }
    }
    return best;
  }

  // YouTube's own "next / previous video" button, if the page has one.
  function navButton(dir) {
    var re = dir > 0 ? /next video|следующ|navigation-button-down/i : /previous video|предыдущ|navigation-button-up/i;
    var list = document.querySelectorAll('#navigation-button-down button, #navigation-button-up button, ' +
      'button[aria-label], [class*="avigation"] button');
    for (var i = 0; i < list.length; i++) {
      var b = list[i];
      var text = (b.getAttribute('aria-label') || '') + ' ' + (b.closest('[id]') ? b.closest('[id]').id : '');
      if (re.test(text) && !/comment|коммент|like|нрав/i.test(text)) return b;
    }
    return null;
  }

  function shortId() {
    var m = /^\/shorts\/([\w-]{6,})/.exec(location.pathname);
    return m ? m[1] : '';
  }

  // Ways to move, tried in order until the Short id in the address changes.
  function shortsStep(dir, why) {
    var now = Date.now();
    if (now - stepAt < 2500) return;   // a double press, or "ended" together with the loop check
    stepAt = now;
    var startId = shortId();
    // Fill mode pins the current player over the whole window; YouTube then still sees the old
    // Short as the visible one and never starts the next. Unpin it while the list moves.
    if (fillOn) {
      stepRefill = true;
      setFill(false);
    }
    var scroller = scrollerOf(findVideo());
    var items = carouselItems(scroller);
    var index = scroller ? currentItem(items, scroller) : -1;
    log('shorts: ' + (dir > 0 ? 'next' : 'previous') + ' (' + why + '), list ' + describeEl(scroller) +
      ' ' + (scroller ? scroller.clientHeight + '/' + scroller.scrollHeight + ' top ' + Math.round(scroller.scrollTop) : '') +
      ', items ' + items.length + (index >= 0 ? ' at ' + index + ' h ' + Math.round(items[index].getBoundingClientRect().height) : ''));

    var ways = [
      ['item', function () {
        var target = items[index + dir];
        if (!target || !scroller) return false;
        var delta = target.getBoundingClientRect().top - scroller.getBoundingClientRect().top;
        try { scroller.scrollTo({ top: scroller.scrollTop + delta, behavior: 'instant' }); } catch (e) { scroller.scrollTop += delta; }
        try { target.scrollIntoView({ block: 'start', behavior: 'instant' }); } catch (e) { /* ignore */ }
        return true;
      }],
      ['button', function () {
        var b = navButton(dir);
        if (!b) return false;
        b.click();
        return true;
      }],
      ['screen', function () {
        if (!scroller) return false;
        var step = scroller.clientHeight || window.innerHeight;
        try { scroller.scrollBy({ top: dir * step, behavior: 'instant' }); } catch (e) { scroller.scrollTop += dir * step; }
        return true;
      }],
      ['key', function () {
        var key = dir > 0 ? 'ArrowDown' : 'ArrowUp';
        var code = dir > 0 ? 40 : 38;
        [scroller, document.activeElement || document.body, document].forEach(function (t) {
          if (!t) return;
          try {
            t.dispatchEvent(new KeyboardEvent('keydown', { key: key, code: key, keyCode: code, which: code, bubbles: true }));
          } catch (e) { /* ignore */ }
        });
        return true;
      }]
    ];

    function attempt(n) {
      if (n >= ways.length) {
        log('shorts: did not move, still ' + startId);
        settleOn(dir, why, 0);
        return;
      }
      var name = ways[n][0];
      var tried = false;
      try { tried = ways[n][1](); } catch (e) { tried = false; }
      if (!tried) { attempt(n + 1); return; }
      var waited = 0;
      (function check() {
        if (shortId() !== startId) {
          log('shorts: moved by ' + name + ' to ' + shortId());
          settleOn(dir, why, 12);
          return;
        }
        waited += 150;
        if (waited < 1200) { setTimeout(check, 150); return; }
        attempt(n + 1);
      })();
    }
    attempt(0);
  }

  // A Short loops forever. While it is shown minimized (PiP, background) the next one starts
  // instead: looping is switched off so "ended" fires; if YouTube loops anyway, a jump from the
  // end back to the start counts as the end too.
  var loopChanged = null;
  var lastShortTime = 0;

  function minimized() {
    return fillOn || inBackground;
  }

  function watchShortLoop() {
    var v = findVideo();
    if (pageKind() !== 'shorts' || !v) {
      if (loopChanged && loopChanged !== v) loopChanged = null;
      lastShortTime = 0;
      return;
    }
    if (minimized()) {
      if (v.loop) { v.loop = false; loopChanged = v; }
    } else if (loopChanged === v) {
      v.loop = true;
      loopChanged = null;
    }
  }

  document.addEventListener('timeupdate', function (e) {
    var v = e.target;
    if (!(v instanceof HTMLVideoElement) || pageKind() !== 'shorts') return;
    watchShortLoop();
    // The Short that really plays is the active one; the window (fill mode) follows it.
    if (!v.paused && v.videoWidth > 0 && v !== activeShort && Date.now() - stepAt > 2500) {
      activeShort = v;
      refreshFill();
    }
    var t = v.currentTime || 0;
    var d = v.duration;
    if (minimized() && isFinite(d) && d > 2 && lastShortTime > d - 1.2 && t < 1) shortsStep(1, 'looped');
    lastShortTime = t;
  }, true);

  document.addEventListener('ended', function (e) {
    if (!(e.target instanceof HTMLVideoElement) || pageKind() !== 'shorts' || !minimized()) return;
    shortsStep(1, 'ended');
  }, true);

  setInterval(watchShortLoop, 1000);

  function command(name, arg) {
    var v = findVideo();
    log('command ' + name + (arg ? ' ' + arg : ''));
    if (pageKind() === 'shorts' && (name === 'seekBy' || name === 'next' || name === 'prev')) {
      var dir = name === 'next' || (name === 'seekBy' && (arg || 0) > 0) ? 1 : -1;
      shortsStep(dir, 'button');
      schedule();
      return;
    }
    switch (name) {
      case 'play': doPlay(v); break;
      case 'pause': doPause(v); break;
      case 'toggle':
        if (v && !v.paused && !v.ended) doPause(v); else doPlay(v);
        break;
      case 'seekTo': seekTo(v, arg || 0); break;
      case 'seekBy': if (v) seekTo(v, (v.currentTime || 0) * 1000 + (arg || 0)); break;
      case 'next':
        if (handlers.nexttrack) { try { handlers.nexttrack({ action: 'nexttrack' }); } catch (e) { /* ignore */ } }
        break;
      case 'prev':
        if (handlers.previoustrack) { try { handlers.previoustrack({ action: 'previoustrack' }); } catch (e) { /* ignore */ } }
        break;
    }
    schedule();
  }

  // ---------------------------------------------------------------- 3. Fill mode

  var FILL_CLASS = 'ytob-fill';
  var VIDEO_CLASS = 'ytob-fill-video';
  var PLAYER_CLASS = 'ytob-fill-player';
  var NEUTRAL = { transform: 'none', filter: 'none', contain: 'none', perspective: 'none',
    'will-change': 'auto', 'backdrop-filter': 'none' };
  var fillOn = false;
  var fillStyle = null;
  var touched = [];   // [{ el, saved: { prop: [value, priority] } }]
  var fillVideo = null;
  var fillPlayer = null;

  function fillCss() {
    return [
      'html.' + FILL_CLASS + ', html.' + FILL_CLASS + ' body {',
      '  overflow: hidden !important; background: #000 !important; }',
      // The whole player (not just the video) covers the window and stays visible: YouTube
      // pauses a player it considers hidden, several times a second.
      'html.' + FILL_CLASS + ' .' + PLAYER_CLASS + ' {',
      '  position: fixed !important; left: 0 !important; top: 0 !important;',
      '  right: auto !important; bottom: auto !important;',
      '  width: 100vw !important; height: 100vh !important;',
      '  max-width: none !important; max-height: none !important; margin: 0 !important;',
      '  transform: none !important; z-index: 2147483647 !important; background: #000 !important; }',
      // YouTube's own controls and their dark background are not needed (and cannot be
      // tapped) while only the video is shown; they stay in place but invisible.
      'html.' + FILL_CLASS + ' .' + PLAYER_CLASS + ' > :not(.html5-video-container) {',
      '  opacity: 0 !important; pointer-events: none !important; }',
      'html.' + FILL_CLASS + ' .' + PLAYER_CLASS + ' .html5-video-container {',
      '  position: absolute !important; left: 0 !important; top: 0 !important;',
      '  width: 100% !important; height: 100% !important; transform: none !important; }',
      'html.' + FILL_CLASS + ' video.' + VIDEO_CLASS + ' {',
      '  position: absolute !important; left: 0 !important; top: 0 !important;',
      '  right: auto !important; bottom: auto !important;',
      '  width: 100% !important; height: 100% !important;',
      '  max-width: none !important; max-height: none !important; margin: 0 !important;',
      '  object-fit: contain !important; transform: none !important; background: #000 !important; }'
    ].join('\n');
  }

  function restoreAncestors() {
    for (var i = 0; i < touched.length; i++) {
      var item = touched[i];
      for (var prop in item.saved) {
        if (!Object.prototype.hasOwnProperty.call(item.saved, prop)) continue;
        // YouTube may have set its own value meanwhile (the Shorts list moves its items with
        // inline transforms): that one is current, the saved one would put a stale position
        // back and show an empty, black item while the sound comes from another.
        if (item.el.style.getPropertyValue(prop) !== NEUTRAL[prop] ||
          item.el.style.getPropertyPriority(prop) !== 'important') continue;
        var s = item.saved[prop];
        if (s[0]) item.el.style.setProperty(prop, s[0], s[1]);
        else item.el.style.removeProperty(prop);
      }
    }
    touched = [];
    if (fillVideo) fillVideo.classList.remove(VIDEO_CLASS);
    if (fillPlayer) fillPlayer.classList.remove(PLAYER_CLASS);
    fillVideo = null;
    fillPlayer = null;
  }

  // position: fixed is relative to the nearest ancestor with a transform/filter/contain,
  // not to the window. Those are switched off on the video's ancestors while filling.
  function applyFill() {
    var v = findVideo();
    if (!v) return;
    if (v === fillVideo) return;
    restoreAncestors();
    fillVideo = v;
    v.classList.add(VIDEO_CLASS);
    fillPlayer = (v.closest && v.closest('.html5-video-player, #movie_player')) || v.parentElement;
    if (fillPlayer) fillPlayer.classList.add(PLAYER_CLASS);
    // position: fixed is relative to the nearest ancestor with a transform/filter/contain.
    var start = fillPlayer ? fillPlayer.parentElement : v.parentElement;
    for (var el = start; el && el !== document.documentElement; el = el.parentElement) {
      var saved = {};
      for (var prop in NEUTRAL) {
        if (!Object.prototype.hasOwnProperty.call(NEUTRAL, prop)) continue;
        saved[prop] = [el.style.getPropertyValue(prop), el.style.getPropertyPriority(prop)];
        el.style.setProperty(prop, NEUTRAL[prop], 'important');
      }
      touched.push({ el: el, saved: saved });
    }
  }

  function setFill(on) {
    on = !!on;
    var root = document.documentElement;
    if (on) {
      if (!fillStyle) {
        fillStyle = document.createElement('style');
        fillStyle.textContent = fillCss();
      }
      if (!fillStyle.isConnected) (document.head || root).appendChild(fillStyle);
      root.classList.add(FILL_CLASS);
      fillOn = true;
      applyFill();
    } else {
      fillOn = false;
      root.classList.remove(FILL_CLASS);
      restoreAncestors();
      if (fillStyle && fillStyle.parentNode) fillStyle.parentNode.removeChild(fillStyle);
    }
  }

  // Back from PiP to the full window. After Shorts were switched in PiP, the full window could
  // stay black while the sound played. Possible causes, each checked and repaired here:
  // - the playing <video> (YouTube moves one player between the Shorts) is not on screen: it
  //   stayed in another item of the list, or the list rests on another item;
  // - something else covers it (the item's own dark cover);
  // - Chromium does not redraw a video whose layer was resized and moved until something changes.
  // The window gets its normal size a moment after PiP ends, so checks run twice, and every
  // check writes one "back from PiP" line to the log.
  var leaveTimers = [];

  function clearLeaveTimers() {
    for (var i = 0; i < leaveTimers.length; i++) clearTimeout(leaveTimers[i]);
    leaveTimers = [];
  }

  function leaveFill() {
    stepRefill = false;   // a Shorts switch still running must not pin the video again
    setFill(false);
    clearLeaveTimers();
    settlePlayer('back from PiP');
    [500, 1600].forEach(function (delay, n) {
      leaveTimers.push(setTimeout(function () {
        if (fillOn) return;
        checkAfterLeave(n);
      }, delay));
    });
  }

  // ---------------------------------------------------------------- YouTube's controls after a return
  // Back from PiP or the background YouTube's controls could stay on the screen, dead: its
  // player still believed in a pause that was blocked (or waited for data) while the video
  // played, and it hides the controls only over a video it knows to be playing.
  // The window often gets its focus a second after PiP ends, so this waits for it instead of
  // looking once. Then, each step only if the one before did not help:
  // - the player is told that the video plays (syncAfterBlockedPauses);
  // - a real, very short pause and play brings its state back in step;
  // - controls that still do not go away by themselves are closed.
  var SETTLE_STEP = 500;
  var SETTLE_LIMIT = 30000;
  var CONTROLS_IDLE = 4500;   // YouTube hides its controls after about 3 s without a touch
  var settleTimer = 0;
  var lastTouchAt = 0;

  ['pointerdown', 'touchstart', 'touchmove'].forEach(function (type) {
    window.addEventListener(type, function (e) {
      if (e.isTrusted) lastTouchAt = Date.now();
    }, { capture: true, passive: true });
  });

  // Really visible: every ancestor counts, YouTube fades the controls with opacity.
  function isShown(el) {
    if (!el || !el.isConnected) return false;
    var r = el.getBoundingClientRect();
    if (r.width < 2 || r.height < 2 || getComputedStyle(el).visibility !== 'visible') return false;
    var opacity = 1;
    for (var e = el; e && e.nodeType === 1; e = e.parentElement) {
      var style = getComputedStyle(e);
      if (style.display === 'none') return false;
      opacity *= parseFloat(style.opacity);
    }
    return opacity > 0.3;
  }

  // The dark layer YouTube puts under its controls, if it shows over the video.
  function shownControls() {
    var list = document.querySelectorAll('.player-controls-background');
    for (var i = 0; i < list.length; i++) if (isShown(list[i])) return list[i];
    return null;
  }

  function chainText(el) {
    var out = [];
    for (var e = el; e && e !== document.body && out.length < 6; e = e.parentElement) out.push(describeEl(e));
    return out.join(' < ');
  }

  function restartPlayback(v) {
    commandedPauseAt = Date.now();
    if (ownPauseAt) ownPauseAt.set(v, Date.now());
    try { nativePause.call(v); } catch (e) { return; }
    setTimeout(function () { doPlay(v); }, 150);
    setTimeout(function () {
      if (!v.paused || v.ended) return;
      try {
        var p = v.play();
        if (p && typeof p.catch === 'function') p.catch(function () {});
      } catch (e) { /* ignore */ }
    }, 900);
  }

  function settlePlayer(why) {
    clearTimeout(settleTimer);
    var startedAt = Date.now();
    var reachableAt = 0;
    var video = null;
    var lastTime = -1;
    var stale = 0;
    var restarted = false;
    var closeStep = 0;

    function next() { settleTimer = setTimeout(step, SETTLE_STEP); }

    function step() {
      var now = Date.now();
      // Minimized again: the next return starts over.
      if (fillOn || inBackground || now - startedAt > SETTLE_LIMIT) return;
      if (userCannotReachPlayer()) { next(); return; }
      if (!reachableAt) {
        reachableAt = now;
        syncAfterBlockedPauses(why);
      }
      if (pageKind() !== 'watch') return;
      var v = findVideo();
      // Over a paused video the controls stay on purpose.
      if (!v || ((v.paused || v.ended) && !restarted)) return;
      if (v !== video) { video = v; lastTime = -1; }
      var moving = lastTime >= 0 && v.currentTime !== lastTime && !v.paused;
      lastTime = v.currentTime;
      if (!moving || isAdShowing()) { stale = 0; next(); return; }

      var state = playerStateText();
      stale = state === 'paused' || state === 'buffering' ? stale + 1 : 0;
      if (stale >= 3 && !restarted) {
        restarted = true;
        stale = 0;
        reachableAt = now;   // the controls show again for a moment
        log(why + ': the video plays but the player says ' + state + ', short pause and play');
        restartPlayback(v);
        next();
        return;
      }

      var controls = shownControls();
      if (now - reachableAt < CONTROLS_IDLE) { next(); return; }
      if (!controls) {
        if (closeStep) log(why + ': controls closed');
        if (stale) next();
        return;
      }
      if (stale || now - lastTouchAt < CONTROLS_IDLE) { next(); return; }
      closeStep++;
      if (closeStep === 1) {
        log(why + ': controls stay on screen, player ' + state + ', closing: ' + chainText(controls));
        // The same as a tap beside the buttons.
        controls.click();
        setTimeout(function () { if (v.paused && !v.ended) doPlay(v); }, 250);
      } else if (closeStep === 3) {
        // A second after the tap. YouTube shows its controls with this class.
        var overlay = controls.closest('.fadein');
        if (!overlay) { log(why + ': controls still on screen, no way to close them'); return; }
        overlay.classList.remove('fadein');
        log(why + ': controls hidden by class');
      } else if (closeStep > 4) {
        log(why + ': controls still on screen');
        return;
      }
      next();
    }
    next();
  }

  function rectText(r) {
    return Math.round(r.left) + ',' + Math.round(r.top) + ' ' + Math.round(r.width) + 'x' + Math.round(r.height);
  }

  // Share of the window the video covers (0..1).
  function onScreenShare(v) {
    var r = v.getBoundingClientRect();
    var w = window.innerWidth || 1;
    var h = window.innerHeight || 1;
    var visW = Math.max(0, Math.min(r.right, w) - Math.max(r.left, 0));
    var visH = Math.max(0, Math.min(r.bottom, h) - Math.max(r.top, 0));
    return (visW * visH) / (w * h);
  }

  // The element on top in the middle of the video, if it is not the video or its own player.
  function coverOf(v) {
    var r = v.getBoundingClientRect();
    var x = Math.min(Math.max((r.left + r.right) / 2, 1), (window.innerWidth || 2) - 1);
    var y = Math.min(Math.max((r.top + r.bottom) / 2, 1), (window.innerHeight || 2) - 1);
    var el = document.elementFromPoint(x, y);
    if (!el || el === v) return null;
    var player = v.closest && v.closest('.html5-video-player, #movie_player');
    if (player && player.contains(el)) return null;
    return el;
  }

  // The item the list rests on, by position only.
  function itemOnScreen(items, scroller) {
    var top = scroller.getBoundingClientRect().top;
    var best = -1;
    var dist = Infinity;
    for (var i = 0; i < items.length; i++) {
      var d = Math.abs(items[i].getBoundingClientRect().top - top);
      if (d < dist) { dist = d; best = i; }
    }
    return best;
  }

  function itemIndexOf(items, el) {
    for (var i = 0; i < items.length; i++) if (items[i].contains(el)) return i;
    return -1;
  }

  function checkAfterLeave(round) {
    var v = findVideo();
    if (!v) { log('back from PiP: no video'); return; }
    var drawn = false;
    if (typeof v.requestVideoFrameCallback === 'function') {
      try { v.requestVideoFrameCallback(function () { drawn = true; }); } catch (e) { drawn = true; }
    } else {
      drawn = true;
    }
    setTimeout(function () {
      if (fillOn) return;
      var playing = !v.paused && !v.ended;
      var shorts = pageKind() === 'shorts';
      var share = onScreenShare(v);
      var cover = coverOf(v);
      var scroller = shorts ? scrollerOf(v) : null;
      var items = carouselItems(scroller);
      var at = scroller ? itemOnScreen(items, scroller) : -1;
      var own = itemIndexOf(items, v);
      var offset = at >= 0 ? Math.round(items[at].getBoundingClientRect().top - scroller.getBoundingClientRect().top) : 0;
      log('back from PiP (' + (round + 1) + '): ' + document.querySelectorAll('video').length + ' video(s), ' +
        (playing ? 'playing' : 'paused') + ' ' + (v.videoWidth || 0) + 'x' + (v.videoHeight || 0) +
        ' at ' + rectText(v.getBoundingClientRect()) + ' in ' + window.innerWidth + 'x' + window.innerHeight +
        ', on screen ' + Math.round(share * 100) + '%' + (cover ? ', covered by ' + describeEl(cover) : '') +
        (shorts ? ', list item ' + at + ', video in item ' + own +
          (scroller ? ', list h ' + scroller.clientHeight + ', item h ' +
            (at >= 0 ? Math.round(items[at].getBoundingClientRect().height) : 0) + ' off ' + offset : '') : '') +
        ', frames ' + (drawn ? 'yes' : 'NO') + ', opacity ' + getComputedStyle(v).opacity +
        ', visibility ' + getComputedStyle(v).visibility);
      if (!playing) return;
      if (shorts && share < 0.2) {
        repairShortPosition(v, scroller, items, own);
      } else if (shorts && fixShortLayout(v, scroller, items, at, offset)) {
        // fixed: the list or the player was left at the size of the PiP window
      } else if (!drawn) {
        redrawVideo(v, round);
      }
    }, 800);
  }

  // The playing video is not on screen. First YouTube is asked to place its player again (the
  // list "moves" by one pixel and the window "resizes"); if that does not help, the list goes
  // to the item that holds the video.
  function repairShortPosition(v, scroller, items, own) {
    stepAt = Date.now();   // no takeover by another <video> while the list moves
    if (scroller) {
      var top = scroller.scrollTop;
      try { scroller.scrollTop = top + 1; } catch (e) { /* ignore */ }
      setTimeout(function () { try { scroller.scrollTop = top; } catch (e) { /* ignore */ } }, 50);
    }
    try { window.dispatchEvent(new Event('resize')); } catch (e) { /* ignore */ }
    log('shorts: back from PiP, video not on screen: asked the page to place its player again');
    setTimeout(function () {
      if (fillOn || onScreenShare(v) >= 0.2) {
        log('shorts: back from PiP, video on screen again');
        return;
      }
      if (scroller && own >= 0 && items[own]) {
        var delta = items[own].getBoundingClientRect().top - scroller.getBoundingClientRect().top;
        stepAt = Date.now();
        try { scroller.scrollTo({ top: scroller.scrollTop + delta, behavior: 'instant' }); } catch (e) { scroller.scrollTop += delta; }
        log('shorts: back from PiP, list moved to the item with the video (' + own + ')');
        return;
      }
      // The video is in no item: start the Short on screen instead.
      var c = centredVideo();
      if (c && c !== v) {
        log('shorts: back from PiP, playing video not in the list, starting the one on screen');
        activeShort = c;
        pauseOther(v);
        try {
          var p = c.play();
          if (p && typeof p.catch === 'function') p.catch(function () {});
        } catch (e) { /* ignore */ }
        schedule();
      } else {
        log('shorts: back from PiP, video still not on screen, nothing else to try');
      }
    }, 600);
  }

  // In PiP the page has the PiP window's proportions (360x640 for a vertical Short, 360x480 for
  // a 3:4 one), and YouTube sizes its list items and its player to that. Back in the full
  // window it does not always size them again: the list then rests between two items, or the
  // player keeps the small height, and a black strip shows above or below the Short.
  var layoutFixAt = 0;

  function fixShortLayout(v, scroller, items, at, offset) {
    var h = window.innerHeight || 0;
    var r = v.getBoundingClientRect();
    var itemH = at >= 0 ? items[at].getBoundingClientRect().height : 0;
    // A vertical video is shown cropped to the full height; one at 3:4 or wider has black
    // bars in YouTube too, that is how such a Short looks.
    var vertical = v.videoWidth > 0 && v.videoHeight / v.videoWidth > 1.5;
    var problems = [];
    if (scroller && at >= 0 && Math.abs(offset) > 2 && Math.abs(offset) < itemH) problems.push('list between items (' + offset + ')');
    if (scroller && itemH > 0 && Math.abs(itemH - scroller.clientHeight) > 2) {
      problems.push('item ' + Math.round(itemH) + ' high in a list ' + scroller.clientHeight + ' high');
    }
    if (vertical && (r.top > 2 || r.bottom < h - 2)) problems.push('player ' + rectText(r) + ' in ' + window.innerWidth + 'x' + h);
    if (!problems.length) return false;
    if (Date.now() - layoutFixAt < 1000) return true;   // the first round already asked
    layoutFixAt = Date.now();
    stepAt = Date.now();   // no takeover by another <video> while the list moves
    log('shorts: back from PiP, black strip likely: ' + problems.join(', ') + '; laying out again');
    // YouTube sizes its list and player on "resize".
    try { window.dispatchEvent(new Event('resize')); } catch (e) { /* ignore */ }
    setTimeout(function () {
      if (fillOn || !scroller) return;
      var list = carouselItems(scroller);
      var i = itemOnScreen(list, scroller);
      if (i < 0) return;
      var delta = list[i].getBoundingClientRect().top - scroller.getBoundingClientRect().top;
      if (Math.abs(delta) <= 2) return;
      try { scroller.scrollTo({ top: scroller.scrollTop + delta, behavior: 'instant' }); } catch (e) { scroller.scrollTop += delta; }
      log('shorts: back from PiP, list put back on item ' + i + ' (was ' + Math.round(delta) + ' px off)');
    }, 300);
    return true;
  }

  // A playing video on screen that shows no new frame: first a new compositing layer, then a
  // seek in place (a fresh frame).
  function redrawVideo(v, round) {
    log('picture: no new frame after PiP, redraw (' + (round === 0 ? 'layer' : 'seek') + ')');
    if (round === 0) {
      var saved = [v.style.getPropertyValue('transform'), v.style.getPropertyPriority('transform')];
      v.style.setProperty('transform', 'translateZ(0)', 'important');
      setTimeout(function () {
        if (saved[0]) v.style.setProperty('transform', saved[0], saved[1]);
        else v.style.removeProperty('transform');
      }, 100);
    } else {
      try { v.currentTime = v.currentTime; } catch (e) { /* not seekable */ }
    }
  }

  // ---------------------------------------------------------------- Leaving a playing video
  // A tap on the YouTube logo, a channel name or another page link while a video plays: the
  // app keeps the video in its mini player and opens that page below it.
  var miniEnabled = CFG.mini !== false;

  var PIVOT_URLS = { 'pivot-w2w': '/', 'pivot-shorts': '/shorts', 'pivot-subs': '/feed/subscriptions',
    'pivot-library': '/feed/library', 'pivot-you': '/feed/you' };

  function isPlayerPath(path) {
    return /^\/(watch|live\/|shorts\/)/.test(path);
  }

  function targetUrlOf(el) {
    if (!el || !el.closest) return '';
    var link = el.closest('a[href]');
    if (link) return link.href;
    if (el.closest('ytm-home-logo, .mobile-topbar-header-endpoint, .mobile-topbar-logo')) return location.origin + '/';
    var tab = el.closest('[class*="pivot-"]');
    if (tab) {
      for (var cls in PIVOT_URLS) {
        if (Object.prototype.hasOwnProperty.call(PIVOT_URLS, cls) && (tab.getAttribute('class') || '').indexOf(cls) >= 0) {
          return location.origin + PIVOT_URLS[cls];
        }
      }
    }
    return '';
  }

  window.addEventListener('click', function (e) {
    if (!miniEnabled || fillOn || pageKind() !== 'watch') return;
    var v = findVideo();
    if (!v || v.paused || v.ended) return;
    var href = targetUrlOf(e.target);
    if (!href) return;
    var url;
    try { url = new URL(href, location.href); } catch (err) { return; }
    if (!/(^|\.)youtube\.com$/.test(url.hostname) || isPlayerPath(url.pathname)) return;
    // A link out of YouTube: the app opens it in the browser, the video page stays.
    if (url.pathname === '/redirect') return;
    if (url.pathname === location.pathname && url.search === location.search) return;
    e.preventDefault();
    e.stopImmediatePropagation();
    log('leaving the video for ' + url.pathname + ': mini player');
    post({ type: 'navigate', url: url.href });
  }, true);

  // ---------------------------------------------------------------- API for the app

  var api = {
    command: command,
    resumeAnswer: resumeAnswer,
    setBackground: function (on) { spoof = !!on; log('background mode ' + spoof); },
    setMini: function (on) { miniEnabled = !!on; },
    setForeground: function (foreground) {
      inBackground = !foreground;
      lastTick = Date.now();   // timers stop while the app is hidden: not a stall
      log('app ' + (foreground ? 'on screen' : 'hidden'));
      if (foreground) settlePlayer('app on screen');
    },
    fill: function (on) {
      if (on) { clearLeaveTimers(); setFill(true); } else leaveFill();
    },
    refresh: function () { send(true); }
  };
  try {
    Object.defineProperty(window, '__ytobMedia', { value: api, configurable: false, enumerable: false });
  } catch (e) { /* already defined */ }

  document.addEventListener('DOMContentLoaded', function () { send(true); });
})();
