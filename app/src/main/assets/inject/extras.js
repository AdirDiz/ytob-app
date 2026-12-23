// Ytob extras, part 1: the open video and the bridge to the app.
// Shared by sponsorblock.js and dislikes.js through YTOB_EXTRAS.
//
// - Follows which video is open, also when YouTube changes the page without reloading it
//   (history.pushState). Signals: YouTube's own navigation events, popstate, a call from the
//   app on every native navigation (urlChanged), and a slow poll as the last resort.
// - Sends requests to the app (window.ytobExtras, a WebMessageListener for YouTube origins)
//   and receives the answers through window.__ytobExtras.receive(...). The network requests
//   themselves are made by the app, never by the page.
//
// The injector provides EXTRAS_CONFIG ({ sponsorBlock, marks, dislikes, categories }).

var YTOB_EXTRAS = (function () {
  var isTop = window.top === window;
  var config = (typeof EXTRAS_CONFIG === 'object' && EXTRAS_CONFIG) || {};
  var currentId = '';
  var videoListeners = [];
  var messageListeners = {};
  var configListeners = [];

  function post(obj) {
    var text = JSON.stringify(obj);
    try {
      if (typeof ytobExtras !== 'undefined' && ytobExtras && typeof ytobExtras.postMessage === 'function') {
        ytobExtras.postMessage(text);
        return;
      }
    } catch (e) { /* fall through */ }
    try {
      if (window.YtobExtrasJs && typeof window.YtobExtrasJs.post === 'function') window.YtobExtrasJs.post(text);
    } catch (e) { /* no bridge */ }
  }

  function log(text) {
    post({ type: 'log', msg: String(text).slice(0, 400) });
  }

  // A request failed (no network, server error): the module asks again a little later, and at
  // once when the network is back. Forgotten when another video opens.
  var RETRY_MS = [5000, 15000, 30000, 60000, 120000, 300000];
  var retries = {};   // type -> { n, timer, fn }

  function runRetry(type) {
    var r = retries[type];
    if (!r || !r.fn) return;
    var fn = r.fn;
    clearTimeout(r.timer);
    r.fn = null;
    fn();
  }

  function retryLater(type, fn) {
    var r = retries[type] || (retries[type] = { n: 0, timer: 0, fn: null });
    clearTimeout(r.timer);
    r.fn = fn;
    r.timer = setTimeout(function () { runRetry(type); }, RETRY_MS[Math.min(r.n++, RETRY_MS.length - 1)]);
  }

  function clearRetries() {
    for (var type in retries) clearTimeout(retries[type].timer);
    retries = {};
  }

  window.addEventListener('online', function () {
    setTimeout(function () { Object.keys(retries).forEach(runRetry); }, 1000);
  });

  function videoIdFromLocation() {
    var path = location.pathname;
    var m;
    if (/^\/watch/.test(path)) {
      m = /[?&]v=([A-Za-z0-9_-]{11})(?:&|$)/.exec(location.search);
      return m ? m[1] : '';
    }
    m = /^\/(?:shorts|live)\/([A-Za-z0-9_-]{11})(?:[/?#]|$)/.exec(path);
    return m ? m[1] : '';
  }

  function check() {
    var id = videoIdFromLocation();
    if (id === currentId) return;
    var previous = currentId;
    currentId = id;
    clearRetries();
    if (id) log('video ' + id + (previous ? ' (was ' + previous + ')' : ''));
    for (var i = 0; i < videoListeners.length; i++) {
      try { videoListeners[i](id, previous); } catch (e) { console.warn('[ytob] extras listener failed', e); }
    }
  }

  // The player of the main video, not the inline previews of the feed.
  function findVideo() {
    return document.querySelector('#movie_player video') ||
      document.querySelector('.html5-video-player video') ||
      document.querySelector('video');
  }

  function isAdShowing() {
    var p = document.querySelector('.html5-video-player');
    return !!(p && p.classList.contains('ad-showing'));
  }

  function query(selectors, root) {
    root = root || document;
    for (var i = 0; i < selectors.length; i++) {
      var el = null;
      try { el = root.querySelector(selectors[i]); } catch (e) { /* bad selector */ }
      if (el) return el;
    }
    return null;
  }

  var api = {
    isTop: isTop,
    post: post,
    log: log,
    query: query,
    retryLater: retryLater,
    findVideo: findVideo,
    isAdShowing: isAdShowing,
    videoId: function () { return currentId; },
    config: function () { return config; },
    onVideo: function (fn) { videoListeners.push(fn); },
    onConfig: function (fn) { configListeners.push(fn); },
    onMessage: function (type, fn) { messageListeners[type] = fn; }
  };

  if (!isTop) return api;

  var bridge = {
    receive: function (msg) {
      if (!msg || typeof msg.type !== 'string') return;
      var fn = messageListeners[msg.type];
      if (fn) {
        try { fn(msg); } catch (e) { console.warn('[ytob] extras message failed', e); }
      }
    },
    setConfig: function (next) {
      if (!next || typeof next !== 'object') return;
      config = next;
      for (var i = 0; i < configListeners.length; i++) {
        try { configListeners[i](config); } catch (e) { console.warn('[ytob] extras config failed', e); }
      }
    },
    urlChanged: function () { check(); }
  };
  try {
    Object.defineProperty(window, '__ytobExtras', { value: bridge, configurable: false, enumerable: false });
  } catch (e) { /* already defined */ }

  ['yt-navigate-finish', 'state-navigateend', 'yt-page-data-updated'].forEach(function (type) {
    document.addEventListener(type, check, true);
    window.addEventListener(type, check, true);
  });
  window.addEventListener('popstate', check, true);
  document.addEventListener('DOMContentLoaded', check);
  setInterval(check, 1000);
  // After the whole injected script ran, so sponsorblock.js and dislikes.js hear the first video.
  setTimeout(check, 0);

  return api;
})();
