// Ytob extras, part 2: YouTube page selectors, in one place.
// When YouTube changes its layout and the dislike count or the seek bar marks stop showing,
// only this file needs fixing. A "selectors" object in rules.json (same shape as below)
// overrides these lists without an app update: { "selectors": { "dislike": { "buttons": [...] } } }
//
// Each list is tried in order; the first selector that finds an element wins.

var YT_SELECTORS = (function () {
  var defaults = {
    dislike: {
      // The like/dislike pair under the video on m.youtube.com.
      group: [
        'ytm-slim-video-action-bar-renderer segmented-like-dislike-button-view-model',
        'ytm-slim-video-action-bar-renderer ytm-segmented-like-dislike-button-renderer',
        'segmented-like-dislike-button-view-model',
        'ytm-segmented-like-dislike-button-renderer',
        '.slim-video-action-bar-actions .segmented-buttons'
      ],
      // The dislike button inside the group (or anywhere, if no group was found).
      button: [
        'dislike-button-view-model button',
        '.segmented-end button',
        '#segmented-dislike-button button',
        'button[aria-label*="islike" i]',
        'button[aria-label*="не нравится" i]'
      ],
      // The like button, whose count text is copied for the dislike count's style.
      likeButton: [
        'like-button-view-model button',
        '.segmented-start button',
        '#segmented-like-button button'
      ],
      // Text element of a button with a label.
      text: [
        '.yt-spec-button-shape-next__button-text-content',
        '.button-renderer-text',
        '.yt-core-attributed-string'
      ],
      // Button classes: icon only, and icon with text.
      iconOnlyClass: 'yt-spec-button-shape-next--icon-button',
      iconLeadingClass: 'yt-spec-button-shape-next--icon-leading',
      textClass: 'yt-spec-button-shape-next__button-text-content'
    },
    seekbar: {
      // The full-length bar of the player's progress line (the marks are laid over it).
      bar: [
        '.YtPlayerProgressBarProgressBarLine',
        '.YtProgressBarLineProgressBarLine',
        '.YtProgressBarProgressBarLine',
        '.ytProgressBarLineProgressBarLine',
        '.ytm-progress-bar',
        '.progress-bar-background',
        '.ytp-progress-bar'
      ]
    }
  };

  var override = (typeof RULES === 'object' && RULES && RULES.selectors) || {};

  function merge(base, extra) {
    var out = {};
    for (var key in base) {
      if (!Object.prototype.hasOwnProperty.call(base, key)) continue;
      var value = extra && Object.prototype.hasOwnProperty.call(extra, key) ? extra[key] : undefined;
      if (Array.isArray(base[key])) out[key] = Array.isArray(value) && value.length ? value : base[key];
      else out[key] = typeof value === typeof base[key] ? value : base[key];
    }
    return out;
  }

  return {
    dislike: merge(defaults.dislike, override.dislike),
    seekbar: merge(defaults.seekbar, override.seekbar)
  };
})();
