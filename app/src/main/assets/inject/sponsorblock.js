// Ytob extras, part 3: SponsorBlock.
// Segments of the open video (sponsor, self-promotion, ...) come from the app, which asks
// the SponsorBlock server (privately: by a 4-character prefix of the hashed video id).
// A segment of an enabled category is skipped as soon as playback enters it, a short note
// "Пропущено: …" with "Вернуть" appears, and the segments are marked on the seek bar.
// Works the same in the mini player, PiP and fullscreen (the note is not shown while only
// the video fills a small window).

(function () {
  var X = YTOB_EXTRAS;
  if (!X.isTop) return;

  var LABELS = {
    sponsor: 'спонсор',
    selfpromo: 'самореклама',
    interaction: 'просьба подписаться',
    intro: 'вступление',
    outro: 'концовка',
    music_offtopic: 'не по теме',
    filler: 'наполнитель'
  };
  // SponsorBlock's usual colours.
  var COLORS = {
    sponsor: '#00d400',
    selfpromo: '#ffff00',
    interaction: '#cc00ff',
    intro: '#00ffff',
    outro: '#0202ed',
    music_offtopic: '#ff9900',
    filler: '#7300ff'
  };
  var MARKS_CLASS = 'ytob-sb-marks';
  var TOAST_MS = 5000;

  var segments = [];          // [{ category, start, end, uuid }] of the open video
  var segmentsFor = '';       // video id the segments belong to
  var requestedFor = '';
  var returned = {};          // uuid -> true: the user went back, do not skip it again
  var lastSkipAt = 0;
  var ownSeekUntil = 0;       // seeks before this time are the app's own (skip or "Вернуть")
  var videoSince = 0;         // when the open video changed

  function cfg() { return X.config(); }

  function enabled(category) {
    var c = cfg();
    return !!c.sponsorBlock && (c.categories || []).indexOf(category) >= 0;
  }

  function request() {
    var id = X.videoId();
    if (!id || !cfg().sponsorBlock || requestedFor === id) return;
    requestedFor = id;
    X.post({ type: 'segments', id: id });
  }

  X.onVideo(function () {
    segments = [];
    segmentsFor = '';
    requestedFor = '';
    returned = {};
    barMisses = 0;
    tapLogged = '';
    videoSince = Date.now();
    hideToast();
    removeMarks();
    request();
  });

  X.onConfig(function () {
    request();
    renderMarks();
  });

  X.onMessage('segments', function (msg) {
    if (msg.id !== X.videoId()) return;
    if (msg.error) {
      requestedFor = '';    // ask again on the next video change or setting change
      return;
    }
    segments = (msg.segments || []).filter(function (s) {
      return typeof s.start === 'number' && typeof s.end === 'number' && s.end > s.start;
    });
    segmentsFor = msg.id;
    renderMarks();
    var v = X.findVideo();
    if (v) checkSkip(v);
  });

  // ---------------------------------------------------------------- Skipping

  // The player's own idea of the video: right after an in-page navigation the old video may
  // still be playing for a moment, and it must not be skipped with the new one's segments.
  function playerVideoId() {
    var p = document.getElementById('movie_player');
    if (!p || typeof p.getVideoData !== 'function') return '';
    try {
      var d = p.getVideoData();
      return (d && d.video_id) || '';
    } catch (e) { return ''; }
  }

  function checkSkip(video) {
    if (!segments.length || segmentsFor !== X.videoId() || !cfg().sponsorBlock) return;
    if (video !== X.findVideo() || X.isAdShowing()) return;
    if (video.paused && video.readyState < 2) return;
    var playerId = playerVideoId();
    if (playerId && playerId !== segmentsFor) return;
    if (Date.now() - lastSkipAt < 400) return;   // the previous seek has not landed yet

    var t = video.currentTime || 0;
    var first = null;
    for (var i = 0; i < segments.length; i++) {
      var s = segments[i];
      if (!enabled(s.category) || returned[s.uuid]) continue;
      if (t >= s.start && t < s.end - 0.25) { first = s; break; }
    }
    if (!first) return;

    // Segments that touch or overlap are skipped in one go.
    var target = first.end;
    var chain = [first];
    var grew = true;
    while (grew) {
      grew = false;
      for (var j = 0; j < segments.length; j++) {
        var n = segments[j];
        if (chain.indexOf(n) >= 0 || !enabled(n.category) || returned[n.uuid]) continue;
        if (n.start <= target + 0.5 && n.end > target) {
          target = n.end;
          chain.push(n);
          grew = true;
        }
      }
    }
    var duration = isFinite(video.duration) ? video.duration : 0;
    if (duration > 0 && target > duration) target = duration;

    lastSkipAt = Date.now();
    X.log('sponsorblock: at ' + t.toFixed(1) + ' s, skipping to ' + target.toFixed(1) + ' s');
    if (!seekVideo(video, target)) return;

    var categories = [];
    chain.forEach(function (s) {
      if (categories.indexOf(s.category) < 0) categories.push(s.category);
      X.post({ type: 'skipped', id: segmentsFor, category: s.category, start: s.start, end: s.end });
    });
    showToast(categories, chain, first.start);
  }

  // Through the player, so YouTube's own idea of the position follows; the element otherwise.
  function seekVideo(video, seconds) {
    ownSeekUntil = Date.now() + 1500;
    var p = document.getElementById('movie_player');
    if (p && typeof p.seekTo === 'function') {
      try { p.seekTo(seconds, true); return true; } catch (e) { /* fall back */ }
    }
    try { video.currentTime = seconds; return true; } catch (e) { return false; }
  }

  // The user moved into a segment on purpose (seek bar, double tap): leave it playing.
  // Seeks of the first seconds are YouTube restoring the last position, not the user.
  document.addEventListener('seeking', function (e) {
    var v = e.target;
    if (!(v instanceof HTMLVideoElement) || v !== X.findVideo()) return;
    if (Date.now() < ownSeekUntil || Date.now() - videoSince < 4000) return;
    if (!segments.length || segmentsFor !== X.videoId()) return;
    var t = v.currentTime || 0;
    segments.forEach(function (s) {
      if (enabled(s.category) && !returned[s.uuid] && t >= s.start && t < s.end) {
        returned[s.uuid] = true;
        X.log('sponsorblock: you moved into ' + s.category + ' at ' + t.toFixed(1) + ' s, not skipping it');
      }
    });
  }, true);

  ['timeupdate', 'seeked', 'playing'].forEach(function (type) {
    document.addEventListener(type, function (e) {
      if (e.target instanceof HTMLVideoElement) checkSkip(e.target);
    }, true);
  });
  document.addEventListener('durationchange', function (e) {
    if (e.target instanceof HTMLVideoElement) renderMarks();
  }, true);

  // ---------------------------------------------------------------- Note "Пропущено: …"

  var toast = null;
  var toastTimer = 0;

  function fillMode() {
    return document.documentElement.classList.contains('ytob-fill');
  }

  function hideToast() {
    if (toastTimer) { clearTimeout(toastTimer); toastTimer = 0; }
    if (toast && toast.parentNode) toast.parentNode.removeChild(toast);
    toast = null;
  }

  function showToast(categories, chain, backTo) {
    hideToast();
    if (fillMode()) return;   // PiP or mini player: nothing there can be tapped
    var parent = document.fullscreenElement || document.webkitFullscreenElement || document.body;
    if (!parent) return;

    var box = document.createElement('div');
    box.setAttribute('data-ytob', 'sponsorblock-toast');
    box.style.cssText = [
      'position:fixed', 'left:50%', 'transform:translateX(-50%)',
      'bottom:' + (document.fullscreenElement ? '72px' : '24px'),
      'z-index:2147483646', 'display:flex', 'align-items:center', 'gap:4px',
      'max-width:calc(100vw - 32px)', 'box-sizing:border-box',
      'padding:6px 6px 6px 16px', 'border-radius:20px',
      'background:rgba(28,28,28,0.94)', 'color:#fff',
      'font:500 14px/20px Roboto,Arial,sans-serif',
      'box-shadow:0 2px 10px rgba(0,0,0,0.35)', 'transition:opacity .25s', 'opacity:1'
    ].join(';');

    var text = document.createElement('span');
    text.style.cssText = 'white-space:nowrap;overflow:hidden;text-overflow:ellipsis';
    text.textContent = 'Пропущено: ' + categories.map(function (c) { return LABELS[c] || c; }).join(', ');
    box.appendChild(text);

    var undo = document.createElement('button');
    undo.type = 'button';
    undo.textContent = 'Вернуть';
    undo.style.cssText = [
      'flex:none', 'border:0', 'margin:0', 'padding:6px 12px', 'border-radius:16px',
      'background:transparent', 'color:#3ea6ff', 'font:500 14px/20px Roboto,Arial,sans-serif',
      'cursor:pointer'
    ].join(';');
    undo.addEventListener('click', function (e) {
      e.preventDefault();
      e.stopPropagation();
      chain.forEach(function (s) { returned[s.uuid] = true; });
      var v = X.findVideo();
      if (v) seekVideo(v, backTo);
      X.log('sponsorblock: returned to ' + backTo.toFixed(1) + ' s');
      hideToast();
    });
    box.appendChild(undo);

    // Taps on the note must not reach YouTube (they would toggle its controls).
    ['click', 'touchstart', 'touchend', 'pointerdown', 'pointerup', 'mousedown', 'mouseup'].forEach(function (type) {
      box.addEventListener(type, function (e) { e.stopPropagation(); });
    });

    parent.appendChild(box);
    toast = box;
    toastTimer = setTimeout(function () {
      toastTimer = 0;
      if (toast !== box) return;
      box.style.opacity = '0';
      setTimeout(function () { if (toast === box) hideToast(); }, 300);
    }, TOAST_MS);
  }

  document.addEventListener('fullscreenchange', hideToast, true);
  document.addEventListener('webkitfullscreenchange', hideToast, true);

  // ---------------------------------------------------------------- Seek bar marks

  var marks = null;
  var marksKey = '';
  var barLogged = '';         // video id whose marks result was already logged
  var barMisses = 0;

  function removeMarks() {
    if (marks && marks.parentNode) marks.parentNode.removeChild(marks);
    marks = null;
    marksKey = '';
  }

  var BAR_PATTERN = /progress|scrub|seek|timeline|slider/i;

  // Where the seek bar can be: across most of the video's width, at or near its bottom edge.
  function barArea() {
    var v = X.findVideo();
    var r = v && v.getBoundingClientRect();
    if (!r || r.width <= 0) return null;
    return { left: r.left, right: r.right, top: r.top + r.height * 0.5, bottom: r.bottom + 90, width: r.width };
  }

  function fitsArea(el, area) {
    var r = el.getBoundingClientRect();
    if (r.height <= 0 || r.height > 40 || r.width < area.width * 0.5) return false;
    if (r.right < area.left || r.left > area.right) return false;
    var mid = r.top + r.height / 2;
    return mid >= area.top && mid <= area.bottom;
  }

  function classOf(el) {
    return String(typeof el.className === 'string' ? el.className : el.getAttribute('class') || '');
  }

  // The listed selectors first (anywhere in the page: the controls of m.youtube.com are not
  // inside #movie_player); then a slider or an element whose class says progress/seek/scrub
  // lying along the bottom of the video. The widest thin match wins.
  function findBar() {
    var area = barArea();
    if (!area) return null;
    var list = YT_SELECTORS.seekbar.bar;
    for (var i = 0; i < list.length; i++) {
      var nodes = [];
      try { nodes = document.querySelectorAll(list[i]); } catch (e) { continue; }
      for (var j = 0; j < nodes.length; j++) {
        if (!nodes[j].closest('.' + MARKS_CLASS) && fitsArea(nodes[j], area)) return nodes[j];
      }
    }
    var best = null;
    var bestWidth = 0;
    var all = document.querySelectorAll('[role="slider"], [class*="rogress"], [class*="crub"], [class*="eek"], [class*="imeline"]');
    for (var k = 0; k < all.length; k++) {
      var el = all[k];
      if (el.closest('.' + MARKS_CLASS)) continue;
      if (el.getAttribute('role') !== 'slider' && !BAR_PATTERN.test(classOf(el))) continue;
      if (!fitsArea(el, area)) continue;
      var w = el.getBoundingClientRect().width;
      if (w > bestWidth + 1) { best = el; bestWidth = w; }
    }
    return best;
  }

  function describe(el) {
    var r = el.getBoundingClientRect();
    var cls = classOf(el).trim().split(/\s+/).filter(Boolean).slice(0, 2).join('.');
    var role = el.getAttribute('role');
    return el.tagName.toLowerCase() + (cls ? '.' + cls : '') + (role ? '[' + role + ']' : '') +
      ' ' + Math.round(r.width) + 'x' + Math.round(r.height) + '@' + Math.round(r.top);
  }

  // For the log, to fix selectors.js: seek-bar-like elements anywhere, and thin wide
  // elements along the bottom of the video whatever their names.
  function describeCandidates() {
    var named = [];
    var all = document.querySelectorAll('[role="slider"], [class*="rogress"], [class*="crub"], [class*="imeline"]');
    for (var i = 0; i < all.length && named.length < 6; i++) {
      if (all[i].closest('.' + MARKS_CLASS)) continue;
      named.push(describe(all[i]));
    }
    var near = [];
    var area = barArea();
    if (area) {
      var els = document.querySelectorAll('body *');
      for (var j = 0; j < els.length && near.length < 8; j++) {
        var el = els[j];
        if (el.tagName === 'VIDEO' || el.closest('.' + MARKS_CLASS)) continue;
        var r = el.getBoundingClientRect();
        if (r.height > 0 && r.height <= 12 && r.width >= area.width * 0.5 && fitsArea(el, area)) near.push(describe(el));
      }
    }
    var v = X.findVideo();
    var vr = v ? v.getBoundingClientRect() : null;
    return 'video ' + (vr ? Math.round(vr.width) + 'x' + Math.round(vr.height) + '@' + Math.round(vr.top) : 'none') +
      '; named: ' + (named.join(', ') || 'none') + '; thin near video: ' + (near.join(', ') || 'none');
  }

  // Controls show up after a tap; look again then and say what was there.
  var tapLogged = '';
  document.addEventListener('click', function () {
    if (!segmentsFor || tapLogged === segmentsFor || !cfg().marks || !cfg().sponsorBlock) return;
    setTimeout(function () {
      if (tapLogged === segmentsFor || !segments.length) return;
      renderMarks();
      if (marks && marks.isConnected) return;
      tapLogged = segmentsFor;
      X.log('sponsorblock: after a tap the seek bar is still not found. ' + describeCandidates());
    }, 800);
  }, true);

  function renderMarks() {
    var c = cfg();
    var v = X.findVideo();
    var duration = v && isFinite(v.duration) ? v.duration : 0;
    var shown = segments.filter(function (s) { return enabled(s.category); });
    if (!c.marks || !c.sponsorBlock || !shown.length || segmentsFor !== X.videoId() || duration <= 0) {
      removeMarks();
      return;
    }
    var bar = findBar();
    if (!bar) {
      removeMarks();
      // The controls may appear a little later than the segments; say so only if it lasts.
      if (barLogged !== segmentsFor && ++barMisses >= 10) {
        barLogged = segmentsFor;
        X.log('sponsorblock: seek bar not found yet (controls hidden?). ' + describeCandidates());
      }
      return;
    }
    var key = segmentsFor + '|' + Math.round(duration) + '|' + shown.map(function (s) { return s.uuid; }).join(',');
    if (marks && marks.parentNode === bar && key === marksKey) return;

    removeMarks();
    if (getComputedStyle(bar).position === 'static') bar.style.position = 'relative';
    var box = document.createElement('div');
    box.className = MARKS_CLASS;
    box.setAttribute('data-ytob', 'sponsorblock-marks');
    // A thin line in the middle of the bar, whatever height its touch area has.
    var h = Math.max(2, Math.min(bar.getBoundingClientRect().height, 4));
    box.style.cssText = 'position:absolute;left:0;top:50%;width:100%;height:' + h + 'px;' +
      'margin-top:' + (-h / 2) + 'px;pointer-events:none;z-index:30;overflow:hidden';
    shown.forEach(function (s) {
      var start = Math.max(0, Math.min(s.start, duration));
      var end = Math.max(start, Math.min(s.end, duration));
      var mark = document.createElement('div');
      mark.style.cssText = 'position:absolute;top:0;height:100%;opacity:0.85;' +
        'left:' + (start / duration * 100).toFixed(3) + '%;' +
        'width:' + Math.max((end - start) / duration * 100, 0.4).toFixed(3) + '%;' +
        'background:' + (COLORS[s.category] || '#fff');
      box.appendChild(mark);
    });
    bar.appendChild(box);
    marks = box;
    marksKey = key;
    if (barLogged !== segmentsFor) {
      barLogged = segmentsFor;
      barMisses = 0;
      X.log('sponsorblock: ' + shown.length + ' mark(s) on the seek bar ' + describe(bar));
    }
  }

  // YouTube rebuilds its controls now and then; put the marks back when they disappear.
  setInterval(function () {
    if (segments.length && X.videoId()) renderMarks();
  }, 1000);
})();
