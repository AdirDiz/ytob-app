// Ytob look, part 1: every YouTube selector and size of the page styling, in one place.
// When YouTube changes its layout, fix the lists here, or override them without an app update
// with a "layout" object in rules.json (and a higher "version"):
//   { "layout": { "shorts": [...], "clutterExtra": [...], "compactExtra": ["css rule", ...] } }
// A list given under its own name replaces the list below; one given as <name>Extra is added
// to it. Sizes can also be changed in user.css through the --ytob-* variables (see COMPACT).

var YT_LAYOUT = (function () {
  var defaults = {
    // Where bottom sheets and dialogs are looked for. style.js marks the one that is really
    // a bottom sheet (fixed to the bottom, full width) with data-ytob-sheet.
    sheetCandidates: [
      'ytm-bottom-sheet-renderer',
      'bottom-sheet-container',
      '.bottom-sheet-container',
      '[class*="bottom-sheet" i]',
      '[class*="BottomSheet"]',
      '[class*="sheet-view-model" i]',
      '[class*="SheetViewModel"]',
      'tp-yt-paper-dialog',
      '[role="dialog"]'
    ],
    // Inside these the sheet is not made floating (comments and description panels), only compact.
    panels: [
      'ytm-engagement-panel',
      'ytm-engagement-panel-section-list-renderer',
      '[class*="engagement-panel" i]'
    ],
    // Menu rows inside a bottom sheet.
    sheetItems: [
      'ytm-menu-item',
      'ytm-menu-service-item-renderer',
      'ytm-menu-navigation-item-renderer',
      'ytm-menu-service-item-download-renderer',
      '.menu-item-button',
      'yt-list-item-view-model',
      '[role="menuitem"]',
      '[role="option"]'
    ],
    // Comment text, author line and avatar.
    commentText: [
      '.YtmCommentRendererText',
      'ytm-comment-renderer .comment-text',
      'ytm-comment-renderer .user-text',
      'ytm-comment-view-model .user-text',
      'ytm-comment-view-model .comment-text',
      '.comment-content .yt-core-attributed-string',
      '[class*="CommentText"]'
    ],
    commentHeader: [
      '.YtmCommentRendererHeader',
      '.YtmCommentRendererTitle',
      'ytm-comment-renderer .comment-header',
      'ytm-comment-renderer .comment-title',
      'ytm-comment-view-model .comment-header',
      '[class*="CommentHeader"]'
    ],
    commentAvatar: [
      '.YtmCommentRendererIconContainer',
      'ytm-comment-renderer .comment-icon',
      'ytm-comment-renderer ytm-profile-icon',
      'ytm-comment-view-model ytm-profile-icon',
      'ytm-comment-thread-renderer ytm-profile-icon'
    ],
    commentBlock: [
      'ytm-comment-renderer',
      'ytm-comment-view-model',
      'ytm-comment-thread-renderer'
    ],
    // Parts of a comment used by comments.js and gifs.js: the comment, its thread, its branch of
    // replies, the row of icons, the icons, YouTube's own three dots, and the element whose tap
    // opens the comment's menu.
    comment: [
      'ytm-comment-renderer',
      'ytm-comment-view-model'
    ],
    commentThread: [
      'ytm-comment-thread-renderer'
    ],
    commentReplies: [
      'ytm-comment-replies-renderer'
    ],
    commentMoreReplies: [
      'ytm-continuation-item-renderer'
    ],
    commentActions: [
      '.YtmCommentRendererDetails',
      'ytm-comment-actions'
    ],
    commentActionIcon: [
      '.YtmCommentRendererActionIcon'
    ],
    commentMenu: [
      '.YtmCommentRendererMenu'
    ],
    commentOpener: [
      '.YtmCommentRendererButton',
      '.YtmCommentRendererContent'
    ],
    // The sentence the mobile site shows instead of a GIF.
    commentUnsupported: [
      '.YtmCommentRendererUnsupportedText'
    ],
    // Labels of the comment menu's items (parts of regular expressions, any case).
    commentLikeWords: ['нравится', 'подобається', '\\blike\\b', '\\bunlike\\b'],
    commentDislikeWords: ['не нравится', 'не подобається', 'dislike'],
    commentReplyWords: ['^ответить', '^відповісти', '^reply'],
    commentReadMoreWords: ['^[.…\\s]*(ещё|еще|більше)$', '^[.…\\s]*(читать|читати|показать|показати|развернуть|розгорнути)',
      '^(свернуть|згорнути)', '^докладніше', '^[.…\\s]*(read |show |see )?(more|less)$'],
    // Title bar of the comments / description panel.
    panelTitle: [
      'ytm-engagement-panel-title-header-renderer .engagement-panel-section-list-header-title',
      'ytm-engagement-panel-title-header-renderer h2',
      'ytm-engagement-panel-title-header-renderer .title',
      '.engagement-panel-section-list-header-title'
    ],
    panelHeader: [
      'ytm-engagement-panel-title-header-renderer',
      '.engagement-panel-section-list-header'
    ],
    // Description text.
    descriptionText: [
      'ytm-expandable-video-description-body-renderer .collapsed-string-container',
      'ytm-expandable-video-description-body-renderer .yt-core-attributed-string',
      'ytm-structured-description-content-renderer .yt-core-attributed-string--white-space-pre-wrap'
    ],

    // Bottom navigation bar (Главная, Shorts, +, Подписки, Вы): the bar, its buttons, their
    // labels and icons.
    navBar: [
      'ytm-pivot-bar-renderer'
    ],
    navItem: [
      'ytm-pivot-bar-item-renderer',
      'ytm-pivot-bar-create-item-renderer',
      'ytm-pivot-bar-renderer .pivot-bar-item-tab'
    ],
    navLabel: [
      'ytm-pivot-bar-renderer .pivot-bar-item-title',
      'ytm-pivot-bar-renderer .yt-core-attributed-string',
      'ytm-pivot-bar-item-renderer span'
    ],
    navIcon: [
      'ytm-pivot-bar-renderer c3-icon',
      'ytm-pivot-bar-renderer yt-icon',
      'ytm-pivot-bar-renderer .yt-icon-shape',
      'ytm-pivot-bar-renderer .pivot-bar-item-icon'
    ],

    // Shorts: shelves in the feed, search and watch page, single Shorts in lists, the bottom
    // bar button and the channel tab.
    shorts: [
      'ytm-reel-shelf-renderer',
      'ytm-shorts-lockup-view-model',
      'ytm-shorts-lockup-view-model-v2',
      'ytm-rich-section-renderer:has(ytm-reel-shelf-renderer)',
      'ytm-rich-section-renderer:has(ytm-shorts-lockup-view-model)',
      'ytm-rich-section-renderer:has(ytm-shorts-lockup-view-model-v2)',
      'ytm-rich-item-renderer:has(ytm-shorts-lockup-view-model)',
      'ytm-rich-item-renderer:has(ytm-shorts-lockup-view-model-v2)',
      'ytm-rich-item-renderer:has(a[href*="/shorts/"])',
      'grid-shelf-view-model:has(ytm-shorts-lockup-view-model)',
      'grid-shelf-view-model:has(ytm-shorts-lockup-view-model-v2)',
      'ytm-video-with-context-renderer:has(a[href*="/shorts/"])',
      'ytm-compact-video-renderer:has(a[href*="/shorts/"])',
      'ytm-pivot-bar-item-renderer:has(.pivot-shorts)',
      'ytm-pivot-bar-item-renderer:has(a[href="/shorts"])',
      'ytm-pivot-bar-item-renderer:has(a[href*="/shorts/"])',
      'ytm-single-column-browse-results-renderer a.scbrr-tab[href$="/shorts"]',
      'yt-tab-shape[tab-title="Shorts"]',
      'ytm-chip-cloud-chip-renderer:has(a[href*="/shorts"])'
    ],

    // Promo and clutter that is not an ad: Premium offers, surveys, info panels, merch,
    // tickets, movie offers, "try searching" nudges.
    clutter: [
      'ytm-mealbar-promo-renderer',
      'ytm-statement-banner-renderer',
      'ytm-rich-section-renderer:has(ytm-statement-banner-renderer)',
      'ytm-feed-nudge-renderer',
      'ytm-rich-section-renderer:has(ytm-feed-nudge-renderer)',
      'ytm-inline-survey-renderer',
      'ytm-rich-section-renderer:has(ytm-inline-survey-renderer)',
      'ytm-emergency-onebox-renderer',
      'ytm-clarification-renderer',
      'ytm-info-panel-container-renderer',
      'ytm-merch-shelf-renderer',
      'ytm-ticket-shelf-renderer',
      'ytm-movie-offer-module-renderer',
      'ytm-offer-module-renderer',
      'ytm-background-promo-renderer',
      'ytm-upsell-dialog-renderer',
      'ytm-primetime-promo-renderer',
      'ytm-rich-section-renderer:has(ytm-primetime-promo-renderer)',
      'ytm-brand-video-singleton-renderer',
      'ytm-rich-section-renderer:has(ytm-brand-video-singleton-renderer)',
      'ytm-donation-shelf-renderer',
      'ytm-engagement-panel-section-list-renderer[target-id*="shopping" i]',
      'ytm-product-list-item-renderer',
      'tp-yt-paper-dialog:has(ytm-mealbar-promo-renderer)',
      'tp-yt-paper-dialog:has(ytm-upsell-dialog-renderer)'
    ],
    compactExtra: []
  };

  var override = (typeof RULES === 'object' && RULES && RULES.layout) || {};
  var out = {};
  Object.keys(defaults).forEach(function (key) {
    var list = Array.isArray(override[key]) ? override[key] : defaults[key];
    var extra = Array.isArray(override[key + 'Extra']) ? override[key + 'Extra'] : [];
    out[key] = list.concat(extra).filter(function (s) { return typeof s === 'string' && s; });
  });
  // Not a list: modules that want to know when a switch in the app menu changed.
  out.onConfig = [];
  return out;
})();
