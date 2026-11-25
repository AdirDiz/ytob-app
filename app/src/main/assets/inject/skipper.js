// Ytob ad blocking, part 2: fallback for ads that still start.
// If the player ever switches to ad mode (class "ad-showing"), the ad is muted, sped up
// and jumped to its end, the "Skip" button is pressed, and overlay ads are closed.
// Sound and speed are restored as soon as the real video is back.

(function () {
  var S = RULES.skip || {};
  var playerSelector = S.player || '.html5-video-player';
  var adClasses = S.adShowingClasses || ['ad-showing'];
  var skipSelector = (S.skipButtons || []).join(',');
  var closeSelector = (S.closeButtons || []).join(',');
  var adRate = S.playbackRate || 16;

  var inAd = false;
  var savedMuted = false;
  var savedRate = 1;
  var observedPlayer = null;
  var classObserver = new MutationObserver(check);

  function isAdShowing(player) {
    for (var i = 0; i < adClasses.length; i++) {
      if (player.classList.contains(adClasses[i])) return true;
    }
    return false;
  }

  function clickAll(selector, root) {
    if (!selector) return;
    var nodes;
    try { nodes = root.querySelectorAll(selector); } catch (e) { return; }
    for (var i = 0; i < nodes.length; i++) {
      try { nodes[i].click(); } catch (e) { /* ignore */ }
    }
  }

  function check() {
    var player = document.querySelector(playerSelector);
    if (!player) return;
    if (player !== observedPlayer) {
      classObserver.disconnect();
      classObserver.observe(player, { attributes: true, attributeFilter: ['class'] });
      observedPlayer = player;
    }
    var video = player.querySelector('video') || document.querySelector('video');
    clickAll(closeSelector, document);

    if (isAdShowing(player)) {
      if (!video) return;
      if (!inAd) {
        inAd = true;
        savedMuted = video.muted;
        savedRate = video.playbackRate || 1;
      }
      video.muted = true;
      try { video.playbackRate = adRate; } catch (e) { /* rate not allowed */ }
      var d = video.duration;
      if (isFinite(d) && d > 0 && video.currentTime < d - 0.3) {
        try { video.currentTime = d - 0.1; } catch (e) { /* not seekable yet */ }
      }
      clickAll(skipSelector, player);
      clickAll(skipSelector, document);
    } else if (inAd) {
      inAd = false;
      if (video) {
        video.muted = savedMuted;
        try { video.playbackRate = savedRate; } catch (e) { /* ignore */ }
      }
    }
  }

  setInterval(check, 300);
  document.addEventListener('DOMContentLoaded', check);
})();
