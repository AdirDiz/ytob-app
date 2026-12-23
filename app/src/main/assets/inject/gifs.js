// Ytob comments, part 2: GIFs in comments.
// The mobile site does not show them: its data has only the picture's id and the sentence "GIFs
// are not supported on this device". The desktop site's data for the same comment has the
// address. So:
// 1. in YouTube's answers with comments, that sentence gets an invisible number, which leads
//    from the element on the page back to the comment;
// 2. when such a comment comes near the screen, the same comment is requested as the desktop
//    site does, and the picture is put in place of the sentence. Without an answer the sentence
//    stays.

(function () {
  if (window.top !== window || typeof window.fetch !== 'function') return;
  var L = YT_LAYOUT;
  var DONE = 'data-ytob-gif';
  var START = '\u2063';                        // invisible separators around the number
  var BITS = ['\u2061', '\u2062'];             // invisible 0 and 1
  var MARK = /\u2063([\u2061\u2062]+)\u2063/;

  var pending = [];       // number -> { commentId, imageId, videoId }
  var pictures = {};      // imageId -> { url, ratio }
  var asked = {};         // commentId -> promise
  var pageFetch = window.fetch;

  function on() {
    return !!(STYLE_CONFIG && STYLE_CONFIG.comments);
  }

  var logged = {};
  function logOnce(key, text) {
    if (logged[key]) return;
    logged[key] = true;
    try { YTOB_EXTRAS.log('gifs: ' + text); } catch (e) { /* no bridge */ }
  }

  function isObject(value) {
    return value !== null && typeof value === 'object';
  }

  function walk(node, visit, depth) {
    if (!isObject(node) || depth > 60) return;
    visit(node);
    for (var key in node) walk(node[key], visit, depth + 1);
  }

  function attachmentOf(node) {
    var holder = node.imageAttachmentViewModel;
    var model = holder && holder.commentImageAttachmentViewModel;
    return isObject(model) ? model : null;
  }

  // --- 1. Numbers in YouTube's data --------------------------------------------------------------

  function mark(number) {
    return START + number.toString(2).replace(/[01]/g, function (bit) { return BITS[bit]; }) + START;
  }

  function markMissing(data) {
    var count = 0;
    var videoId = YTOB_EXTRAS.videoId();
    walk(data, function (node) {
      if (typeof node.commentId !== 'string') return;
      var model = attachmentOf(node);
      if (!model || model.image || !model.externalImageId || !model.unsupportedText) return;
      var number = pending.push({ commentId: node.commentId, imageId: model.externalImageId, videoId: videoId }) - 1;
      var text = model.unsupportedText;
      if (typeof text === 'string') model.unsupportedText = text + mark(number);
      else if (typeof text.content === 'string') text.content += mark(number);
      else if (typeof text.simpleText === 'string') text.simpleText += mark(number);
      else if (Array.isArray(text.runs) && text.runs.length) text.runs[text.runs.length - 1].text += mark(number);
      else return;
      count++;
    }, 0);
    return count;
  }

  var wrappedFetch = function fetch(input) {
    var url = typeof input === 'string' ? input : (input && input.url) || String(input);
    var promise = pageFetch.apply(this, arguments);
    if (!on() || url.indexOf('/youtubei/v1/next') < 0) return promise;
    return promise.then(function (response) {
      if (!response || !response.ok) return response;
      return response.clone().text().then(function (text) {
        if (text.indexOf('commentImageAttachmentViewModel') < 0) return response;
        var data = JSON.parse(text);
        if (!markMissing(data)) return response;
        var rewritten = new Response(JSON.stringify(data), {
          status: response.status,
          statusText: response.statusText,
          headers: response.headers
        });
        try {
          Object.defineProperty(rewritten, 'url', { value: response.url });
          Object.defineProperty(rewritten, 'type', { value: response.type });
        } catch (e) { /* not important */ }
        return rewritten;
      }).catch(function () { return response; });
    });
  };
  STEALTH.disguise(wrappedFetch, pageFetch);
  window.fetch = wrappedFetch;

  // --- 2. The picture ----------------------------------------------------------------------------

  // One length-delimited protobuf field. All values here are shorter than 128 bytes.
  function field(tag, value) {
    return tag + String.fromCharCode(value.length) + value;
  }

  // The desktop site's request for the comments of a video with one comment first (a link with &lc=).
  function commentToken(videoId, commentId) {
    var options = field('\x22', videoId) + '\x30\x00' + '\x78\x02' + field('\x82\x01', commentId);
    var section = field('\x22', options) + field('\x42', 'comments-section');
    return btoa(field('\x12', field('\x12', videoId)) + '\x18\x06' + field('\x32', section))
      .replace(/\+/g, '-').replace(/\//g, '_');
  }

  function setting(name) {
    try { return window.ytcfg.get(name); } catch (e) { return undefined; }
  }

  function isPicture(url) {
    try {
      var u = new URL(url);
      return u.protocol === 'https:' && /(^|\.)(ytimg\.com|ggpht\.com|googleusercontent\.com)$/.test(u.hostname);
    } catch (e) {
      return false;
    }
  }

  function request(gif) {
    if (asked[gif.commentId]) return asked[gif.commentId];
    var controller = new AbortController();
    var timeout = setTimeout(function () { controller.abort(); }, 15000);
    var answer = pageFetch.call(window, '/youtubei/v1/next?prettyPrint=false', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      signal: controller.signal,
      body: JSON.stringify({
        context: {
          client: {
            clientName: 'WEB',
            clientVersion: setting('INNERTUBE_CLIENT_VERSION') || '2.20261201.00.00',
            hl: setting('HL') || document.documentElement.lang || 'ru'
          }
        },
        continuation: commentToken(gif.videoId, gif.commentId)
      })
    }).then(function (response) {
      if (!response.ok) throw new Error('HTTP ' + response.status);
      return response.json();
    }).then(function (data) {
      // The answer holds other comments of the page too: keep all their pictures.
      walk(data, function (node) {
        var model = attachmentOf(node);
        var source = model && model.image && model.image.sources && model.image.sources[0];
        if (!source || !model.externalImageId || !isPicture(source.url)) return;
        var ratio = model.aspectRatio || (model.width && model.height ? model.width / model.height : 0);
        pictures[model.externalImageId] = { url: source.url, ratio: ratio };
      }, 0);
    });
    asked[gif.commentId] = answer;
    answer.catch(function () { delete asked[gif.commentId]; })
      .then(function () { clearTimeout(timeout); });
    return answer;
  }

  function show(el, picture) {
    var img = document.createElement('img');
    img.alt = 'GIF';
    img.decoding = 'async';
    img.referrerPolicy = 'no-referrer';
    img.style.cssText = 'display:block;max-width:min(240px,100%);max-height:200px;width:auto;height:auto;' +
      'margin:6px 0;border-radius:8px;object-fit:contain';
    img.addEventListener('load', function () {
      if (!el.isConnected || el.getAttribute(DONE) !== 'wait') return;
      el.textContent = '';
      el.appendChild(img);
      el.setAttribute(DONE, 'shown');
      logOnce('shown', 'shown');
    });
    img.addEventListener('error', function () {
      el.setAttribute(DONE, 'failed');
      logOnce('image', 'the picture did not load');
    });
    img.src = picture.url;
  }

  function load(el, gif) {
    el.setAttribute(DONE, 'wait');
    if (pictures[gif.imageId]) {
      show(el, pictures[gif.imageId]);
      return;
    }
    request(gif).then(function () {
      if (pictures[gif.imageId]) {
        show(el, pictures[gif.imageId]);
      } else {
        el.setAttribute(DONE, 'failed');
        logOnce('missing', 'the desktop answer has no picture for a comment');
      }
    }, function (e) {
      el.setAttribute(DONE, 'failed');
      logOnce('request', 'request failed: ' + (e && e.message));
    });
  }

  var UNSUPPORTED = L.commentUnsupported.join(',');
  var watched = new WeakMap();
  var near = new IntersectionObserver(function (entries) {
    entries.forEach(function (entry) {
      if (!entry.isIntersecting) return;
      near.unobserve(entry.target);
      var gif = watched.get(entry.target);
      if (gif) load(entry.target, gif);
    });
  }, { rootMargin: '300px' });

  var timer = 0;
  function scan() {
    timer = 0;
    if (!on()) return;
    var nodes = document.querySelectorAll(UNSUPPORTED);
    for (var i = 0; i < nodes.length; i++) {
      var el = nodes[i];
      var m = MARK.exec(el.textContent || '');
      if (!m) {
        if (!el.hasAttribute(DONE)) logOnce('unmarked', 'a GIF comment without a number');
        continue;
      }
      var gif = pending[parseInt(m[1].replace(/./g, function (c) { return BITS.indexOf(c); }), 2)];
      if (!gif || !gif.videoId || watched.get(el) === gif) continue;
      watched.set(el, gif);
      el.removeAttribute(DONE);
      near.observe(el);
    }
  }
  function schedule() {
    if (!timer) timer = setTimeout(scan, 150);
  }

  function start() {
    new MutationObserver(schedule).observe(document.documentElement, { childList: true, subtree: true });
    schedule();
  }
  if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', start, { once: true });
  else start();
  L.onConfig.push(schedule);
})();
