// Ytob ad blocking, part 1: data pruning.
// Runs at document start in the page's own JavaScript world, before any YouTube script.
// YouTube decides which ads to play from fields in the player and page data
// (adPlacements, playerAds, adSlots...). This module removes them everywhere that data
// enters the page: inline globals, JSON.parse, fetch() and XMLHttpRequest.
// The injector provides RULES (rules.json) and STEALTH (helpers from the prelude).

var P = RULES.prune || {};
var pruneKeys = P.keys || [];
var nestedKeys = P.nestedObjects || [];
var apiPaths = P.apiPaths || [];
var renderers = {};
(P.renderers || []).forEach(function (name) { renderers[name] = true; });

var MAX_DEPTH = 80;

function isObject(value) {
  return value !== null && typeof value === 'object';
}

function hasOwn(obj, key) {
  return Object.prototype.hasOwnProperty.call(obj, key);
}

/** Removes the ad fields from a player response or from an object that wraps one. */
function pruneAdFields(obj, depth) {
  if (!isObject(obj) || depth > 4) return;
  if (Array.isArray(obj)) {
    for (var a = 0; a < obj.length; a++) pruneAdFields(obj[a], depth + 1);
    return;
  }
  for (var i = 0; i < pruneKeys.length; i++) {
    if (hasOwn(obj, pruneKeys[i])) {
      try { delete obj[pruneKeys[i]]; } catch (e) { obj[pruneKeys[i]] = undefined; }
    }
  }
  for (var j = 0; j < nestedKeys.length; j++) {
    if (isObject(obj[nestedKeys[j]])) pruneAdFields(obj[nestedKeys[j]], depth + 1);
  }
}

/** True if this list item is an ad: an ad renderer itself, or a feed cell wrapping one. */
function isAdItem(item) {
  if (!isObject(item) || Array.isArray(item)) return false;
  for (var key in item) {
    if (renderers[key]) return true;
  }
  var wrappers = ['richItemRenderer', 'richSectionRenderer'];
  for (var w = 0; w < wrappers.length; w++) {
    var inner = item[wrappers[w]];
    if (isObject(inner) && isObject(inner.content)) {
      for (var k in inner.content) {
        if (renderers[k]) return true;
      }
    }
  }
  return false;
}

/** Walks page data and drops ad cards from every list (home feed, search, related videos). */
function stripAdRenderers(node, depth) {
  if (!isObject(node) || depth > MAX_DEPTH) return;
  if (Array.isArray(node)) {
    for (var i = node.length - 1; i >= 0; i--) {
      if (isAdItem(node[i])) node.splice(i, 1);
      else stripAdRenderers(node[i], depth + 1);
    }
    return;
  }
  for (var key in node) {
    if (!hasOwn(node, key)) continue;
    if (renderers[key]) {
      try { delete node[key]; } catch (e) { /* frozen object */ }
      continue;
    }
    var value = node[key];
    if (isObject(value)) stripAdRenderers(value, depth + 1);
  }
}

function looksLikeYouTubeData(obj) {
  if (!isObject(obj)) return false;
  if (Array.isArray(obj)) return obj.length > 0 && looksLikeYouTubeData(obj[0]);
  if (hasOwn(obj, 'responseContext') || hasOwn(obj, 'playerResponse')) return true;
  for (var i = 0; i < pruneKeys.length; i++) {
    if (hasOwn(obj, pruneKeys[i])) return true;
  }
  return false;
}

function pruneData(obj) {
  if (!looksLikeYouTubeData(obj)) return obj;
  try {
    pruneAdFields(obj, 0);
    stripAdRenderers(obj, 0);
  } catch (e) {
    // Never let a pruning error break YouTube itself.
  }
  return obj;
}

function isApiUrl(url) {
  if (!url) return false;
  var s = String(url);
  for (var i = 0; i < apiPaths.length; i++) {
    if (s.indexOf(apiPaths[i]) !== -1) return true;
  }
  return false;
}

// 1. Inline globals: "var ytInitialPlayerResponse = {...}" assigns through our setter.
(P.globals || []).forEach(function (name) {
  var stored;
  var existing = Object.getOwnPropertyDescriptor(window, name);
  if (existing && !existing.configurable) return;
  if (existing && hasOwn(existing, 'value')) stored = pruneData(existing.value);
  try {
    Object.defineProperty(window, name, {
      configurable: true,
      enumerable: true,
      get: function () { return stored; },
      set: function (value) { stored = pruneData(value); }
    });
  } catch (e) { /* already locked by the page */ }
});

// 2. JSON.parse: mobile YouTube keeps ytInitialData as a string and parses it later.
var nativeParse = JSON.parse;
var wrappedParse = function parse(text, reviver) {
  var result = nativeParse.apply(this, arguments);
  return pruneData(result);
};
STEALTH.disguise(wrappedParse, nativeParse);
JSON.parse = wrappedParse;

// 3. fetch(): /youtubei/v1/player, /next, /browse... responses are rewritten.
if (typeof window.fetch === 'function') {
  var nativeFetch = window.fetch;
  var wrappedFetch = function fetch(input, init) {
    var url = typeof input === 'string' ? input : (input && input.url) || String(input);
    var promise = nativeFetch.apply(this, arguments);
    if (!isApiUrl(url)) return promise;
    return promise.then(function (response) {
      if (!response || !response.ok) return response;
      var type = response.headers.get('content-type') || '';
      if (type.indexOf('json') === -1) return response;
      return response.clone().text().then(function (text) {
        var data;
        try { data = nativeParse(text); } catch (e) { return response; }
        if (!looksLikeYouTubeData(data)) return response;
        pruneData(data);
        var rewritten = new Response(JSON.stringify(data), {
          status: response.status,
          statusText: response.statusText,
          headers: response.headers
        });
        try {
          Object.defineProperty(rewritten, 'url', { value: response.url });
          Object.defineProperty(rewritten, 'redirected', { value: response.redirected });
          Object.defineProperty(rewritten, 'type', { value: response.type });
        } catch (e) { /* not important */ }
        return rewritten;
      }, function () { return response; });
    });
  };
  STEALTH.disguise(wrappedFetch, nativeFetch);
  window.fetch = wrappedFetch;
}

// 4. XMLHttpRequest: same rewrite for the older request path.
(function () {
  var proto = XMLHttpRequest.prototype;
  var urls = new WeakMap();
  var cache = new WeakMap();
  var nativeOpen = proto.open;
  var wrappedOpen = function open(method, url) {
    urls.set(this, String(url));
    cache.delete(this);
    return nativeOpen.apply(this, arguments);
  };
  STEALTH.disguise(wrappedOpen, nativeOpen);
  proto.open = wrappedOpen;

  function prunedText(xhr, rawText) {
    if (cache.has(xhr)) return cache.get(xhr);
    var out = rawText;
    try {
      var data = nativeParse(rawText);
      if (looksLikeYouTubeData(data)) out = JSON.stringify(pruneData(data));
    } catch (e) { /* not JSON */ }
    cache.set(xhr, out);
    return out;
  }

  ['responseText', 'response'].forEach(function (prop) {
    var desc = Object.getOwnPropertyDescriptor(proto, prop);
    if (!desc || !desc.get || !desc.configurable) return;
    var nativeGet = desc.get;
    var getter = function () {
      var value = nativeGet.call(this);
      if (this.readyState !== 4 || !isApiUrl(urls.get(this))) return value;
      if (prop === 'response' && this.responseType === 'json' && isObject(value)) {
        return pruneData(value);
      }
      if (typeof value !== 'string' || (prop === 'response' && this.responseType && this.responseType !== 'text')) {
        return value;
      }
      return prunedText(this, value);
    };
    STEALTH.disguise(getter, nativeGet);
    Object.defineProperty(proto, prop, {
      configurable: true,
      enumerable: desc.enumerable,
      get: getter
    });
  });
})();
