// Ytob comments, part 1: the icons under a comment do what they show.
// On m.youtube.com a tap anywhere on a comment opens one menu (reply, like, dislike, report),
// also a tap on the icons. With this module:
// - the comment icon opens and closes the replies, so YouTube's "N replies" button is hidden;
//   without replies it starts a reply;
// - like and dislike work from their icons. The page has no other control for them, so the
//   comment's own menu is opened unseen and its item is pressed. If the item is not found, the
//   menu simply becomes visible;
// - everything else is behind the three dots on the right; a tap on the text does nothing.
// A comment whose parts are not recognised is left exactly as YouTube made it.
// All selectors and menu labels are in layout.js.

(function () {
  if (window.top !== window) return;
  var L = YT_LAYOUT;
  var ROW = 'data-ytob-comment';           // on the row of icons of a comment we handle
  var CONTROL = 'data-ytob-control';       // our own elements: "menu", "replies", "count"
  var TOGGLE = 'data-ytob-replies-toggle'; // YouTube's show / hide replies buttons
  var CLOSED = 'data-ytob-replies-closed'; // a branch closed with the comment icon
  var SILENT = 'data-ytob-silent-menu';    // on <html> while a menu is used unseen
  var EXPANDED = 'data-ytob-text-open';
  var MENU_WAIT_MS = 2000;

  function join(selectors) {
    return selectors.filter(function (sel) {
      try { document.createDocumentFragment().querySelector(sel); return true; } catch (e) { return false; }
    }).join(',') || 'ytob-none';
  }

  var COMMENT = join(L.comment);
  var ACTIONS = join(L.commentActions);
  var ICON = join(L.commentActionIcon);
  var MENU = join(L.commentMenu);
  var OPENER = join(L.commentOpener);
  var TEXT = join(L.commentText);
  var REPLIES = join(L.commentReplies);
  var THREAD = join(L.commentThread);
  var MORE = join(L.commentMoreReplies);
  var SHEETS = join(L.sheetCandidates.concat('[data-ytob-sheet]'));
  var SHEET_ITEMS = join(L.sheetItems.concat('button', '[role="button"]'));

  function words(list) {
    try { return new RegExp(list.join('|'), 'i'); } catch (e) { return /$^/; }
  }
  var LIKE = words(L.commentLikeWords);
  var DISLIKE = words(L.commentDislikeWords);
  var REPLY = words(L.commentReplyWords);
  var READ_MORE = words(L.commentReadMoreWords);

  function on() {
    return !!(STYLE_CONFIG && STYLE_CONFIG.comments);
  }

  var logged = {};
  function logOnce(key, text) {
    if (logged[key]) return;
    logged[key] = true;
    log(text);
  }
  function log(text) {
    try { YTOB_EXTRAS.log('comments: ' + text); } catch (e) { /* no bridge */ }
  }

  function visible(el) {
    return !!el && el.getClientRects().length > 0;
  }

  function all(root, sel) {
    return Array.prototype.slice.call(root.querySelectorAll(sel));
  }

  // --- Style -----------------------------------------------------------------------------------

  var CSS = [
    '[' + ROW + ']{display:flex!important;align-items:center!important;min-height:32px!important}',
    '[' + ROW + '] [' + CONTROL + '="menu"],[' + ROW + '] [data-ytob-native-menu]{margin-left:auto!important}',
    'button[' + CONTROL + ']{display:inline-flex;align-items:center;justify-content:center;gap:4px;' +
      'min-width:40px;height:32px;padding:0 8px;margin:0;border:0;background:none;color:inherit;' +
      'font:inherit;font-size:12px;opacity:.75;flex:none}',
    'button[' + CONTROL + '] svg{width:18px;height:18px;fill:currentColor;pointer-events:none}',
    '[' + CONTROL + '="count"]{font-size:12px;margin-left:4px;opacity:.75}',
    '[' + TOGGLE + '],[' + CLOSED + ']{display:none!important}',
    // A branch: indented, with a line on the left that ties the replies to their comment.
    REPLIES.split(',').map(function (sel) { return sel + ':has(' + COMMENT + ')'; }).join(',') +
      '{margin-left:26px!important;padding:0 0 0 10px!important;' +
      'border-left:2px solid rgba(128,128,128,.35)!important}',
    REPLIES.split(',').map(function (sel) {
      return sel + ':has([' + TOGGLE + ']):not(:has(' + COMMENT + '))';
    }).join(',') + '{margin:0!important;padding:0!important;min-height:0!important}',
    '[' + EXPANDED + ']{display:block!important;-webkit-line-clamp:none!important;max-height:none!important}',
    // The menu used for a like or dislike. A panel that holds the comments is never hidden.
    SHEETS.split(',').map(function (sel) {
      return 'html[' + SILENT + '] ' + sel + ':not(:has(' + COMMENT + '))';
    }).join(',') + '{opacity:0!important}'
  ].join('\n');
  var style = document.createElement('style');
  style.setAttribute('data-ytob', 'comments');
  style.textContent = CSS;

  // --- The row of icons ------------------------------------------------------------------------

  var ICON_REPLIES = 'M4 4h16v12H8.2L4 20V4zm1.5 1.5v10.9l2.1-1.9h10.9v-9z';
  var ICON_MENU = 'M12 8a1.6 1.6 0 1 0 0-3.2A1.6 1.6 0 0 0 12 8zm0 5.6a1.6 1.6 0 1 0 0-3.2 1.6 1.6 0 0 0 0 3.2z' +
    'm0 5.6a1.6 1.6 0 1 0 0-3.2 1.6 1.6 0 0 0 0 3.2z';

  function makeButton(kind, label, path) {
    var ns = 'http://www.w3.org/2000/svg';
    var button = document.createElement('button');
    button.type = 'button';
    button.setAttribute(CONTROL, kind);
    button.setAttribute('aria-label', label);
    var svg = document.createElementNS(ns, 'svg');
    svg.setAttribute('viewBox', '0 0 24 24');
    var shape = document.createElementNS(ns, 'path');
    shape.setAttribute('d', path);
    svg.appendChild(shape);
    button.appendChild(svg);
    return button;
  }

  // Which icon is which: like and dislike carry data-selected; the one without it is the
  // comment icon. Without that attribute the order counts: like, dislike, comment.
  function controlsOf(row) {
    var icons = all(row, ICON).filter(function (el) {
      return !el.closest('[' + CONTROL + ']') && !el.closest(MENU);
    });
    var votes = icons.filter(function (el) { return el.hasAttribute('data-selected'); });
    if (votes.length < 2) votes = icons.slice(0, 2);
    var rest = icons.filter(function (el) { return votes.indexOf(el) < 0; });
    return { like: votes[0] || null, dislike: votes[1] || null, replies: rest[0] || null };
  }

  function threadOf(comment) {
    var own = comment.closest(THREAD);
    if (!own) return null;
    var replies = own.querySelector(REPLIES);
    // A reply has no branch of its own (unless YouTube nests a whole thread for it).
    return replies && !replies.contains(comment) ? replies : null;
  }

  function outside(replies, sel) {
    return all(replies, sel).filter(function (el) { return !el.closest(COMMENT); });
  }

  function hasReplies(replies) {
    return !!replies.querySelector(COMMENT);
  }

  // YouTube's buttons that show or hide the branch. "More replies" inside an open branch stays.
  function togglesOf(replies) {
    var buttons = outside(replies, 'button,[role="button"]').filter(function (el) {
      var parent = el.parentElement && el.parentElement.closest('button,[role="button"]');
      return !parent || !replies.contains(parent);
    });
    if (!hasReplies(replies)) return buttons;
    return buttons.filter(function (el) { return !el.closest(MORE); });
  }

  function replyCount(replies) {
    var button = togglesOf(replies)[0];
    // "12 ответов", "1,2 тыс. ответов", "View 3 replies"
    var m = button && /\d[\d\s.,]*(?:\s?(?:тыс|млн|тис|[KMk])\.?)?/.exec(button.textContent || '');
    return m ? m[0].trim() : '';
  }

  // The branch a "closed" mark was made for: YouTube re-uses elements for other comments.
  function signature(comment) {
    var text = comment.querySelector(TEXT);
    return ((text || comment).textContent || '').trim().slice(0, 60) || '-';
  }

  function prepare(comment) {
    var row = comment.querySelector(ACTIONS);
    if (!row) return;
    var found = controlsOf(row);
    if (!found.like) {
      if (row.hasAttribute(ROW)) row.removeAttribute(ROW);
      return;
    }
    if (!row.hasAttribute(ROW)) row.setAttribute(ROW, '');

    var menu = all(comment, MENU).filter(function (el) { return !el.closest('[' + CONTROL + ']'); })[0];
    var ownMenu = row.querySelector('[' + CONTROL + '="menu"]');
    if (menu && visible(menu)) {
      if (ownMenu) ownMenu.remove();
      if (!menu.hasAttribute('data-ytob-native-menu')) menu.setAttribute('data-ytob-native-menu', '');
    } else if (!ownMenu) {
      row.appendChild(makeButton('menu', 'Другие действия', ICON_MENU));
    }

    var ownReplies = row.querySelector('[' + CONTROL + '="replies"]');
    if (found.replies) {
      if (ownReplies) ownReplies.remove();
      ownReplies = null;
    } else if (!ownReplies) {
      ownReplies = makeButton('replies', 'Ответы', ICON_REPLIES);
      row.insertBefore(ownReplies, row.querySelector('[' + CONTROL + '="menu"]') ||
        (menu && menu.parentNode === row ? menu : null));
    }

    var replies = threadOf(comment);
    var count = '';
    if (replies) {
      var closed = replies.getAttribute(CLOSED);
      if (closed && closed !== signature(comment)) replies.removeAttribute(CLOSED);
      count = replyCount(replies) || (replies.__ytobCountFor === signature(comment) ? replies.__ytobCount : '');
      if (count) {
        replies.__ytobCount = count;
        replies.__ytobCountFor = signature(comment);
      }
      var toggles = togglesOf(replies);
      all(replies, '[' + TOGGLE + ']').forEach(function (el) {
        if (toggles.indexOf(el) < 0) el.removeAttribute(TOGGLE);
      });
      toggles.forEach(function (el) {
        if (!el.hasAttribute(TOGGLE)) el.setAttribute(TOGGLE, '');
      });
    }
    showCount(row, found.replies, ownReplies, count);
  }

  function showCount(row, icon, ownButton, count) {
    var el = row.querySelector('[' + CONTROL + '="count"]');
    var holder = ownButton || (icon && icon.parentNode);
    var own = !ownButton && icon && icon.parentNode !== row && all(icon.parentNode, '*').some(function (n) {
      return !n.hasAttribute(CONTROL) && !n.children.length && /\d/.test(n.textContent || '');
    });
    if (!count || own || !holder) {
      if (el) el.remove();
      return;
    }
    if (!el) {
      el = document.createElement('span');
      el.setAttribute(CONTROL, 'count');
    }
    if (el.textContent !== count) el.textContent = count;
    if (ownButton) {
      if (el.parentNode !== ownButton) ownButton.appendChild(el);
    } else if (icon.nextSibling !== el) {
      holder.insertBefore(el, icon.nextSibling);
    }
  }

  function undo() {
    all(document, '[' + CONTROL + ']').forEach(function (el) { el.remove(); });
    [ROW, TOGGLE, CLOSED, EXPANDED, 'data-ytob-native-menu'].forEach(function (name) {
      all(document, '[' + name + ']').forEach(function (el) { el.removeAttribute(name); });
    });
    document.documentElement.removeAttribute(SILENT);
    style.remove();
  }

  var active = false;
  function scan() {
    timer = 0;
    if (!on()) {
      if (active) undo();
      active = false;
      return;
    }
    active = true;
    if (!style.isConnected) (document.head || document.documentElement).appendChild(style);
    var comments = all(document, COMMENT);
    comments.forEach(function (comment) {
      try { prepare(comment); } catch (e) { logOnce('prepare', 'failed: ' + (e && e.message)); }
    });
    report(comments);
  }

  // One line with the element names (no text) of the first comment, to fix selectors from a log.
  function report(comments) {
    var shown = comments.filter(visible)[0];
    if (!shown || logged.layout) return;
    var row = shown.querySelector(ACTIONS);
    if (!row) {
      logOnce('layout', 'no icon row; ' + outline(shown, 0));
      return;
    }
    var c = controlsOf(row);
    logOnce('layout', 'like ' + !!c.like + ', dislike ' + !!c.dislike + ', replies icon ' + !!c.replies +
      ', menu ' + !!shown.querySelector('[data-ytob-native-menu]') + '; row ' + outline(row, 0));
  }

  function outline(el, depth) {
    var cls = (el.getAttribute('class') || '').trim().split(/\s+/)[0];
    var text = el.tagName.toLowerCase() + (cls ? '.' + cls : '');
    if (depth > 3 || !el.children.length) return text;
    return text + '(' + Array.prototype.slice.call(el.children, 0, 6).map(function (child) {
      return outline(child, depth + 1);
    }).join(' ') + ')';
  }

  var timer = 0;
  function schedule() {
    if (!timer) timer = setTimeout(scan, 120);
  }

  // --- Taps ------------------------------------------------------------------------------------

  var passing = false;     // our own click on YouTube's elements: let it through
  var silent = null;       // the menu action in progress

  function press(el) {
    passing = true;
    try { el.click(); } finally { passing = false; }
  }

  function openMenu(comment) {
    var native = comment.querySelector('[data-ytob-native-menu]');
    press(native || comment.querySelector(OPENER) || comment.querySelector(TEXT) || comment);
  }

  function menuItems() {
    var found = [];
    all(document, SHEETS).forEach(function (sheet) {
      if (sheet.querySelector(COMMENT) || sheet.closest(COMMENT) || !visible(sheet)) return;
      all(sheet, SHEET_ITEMS).forEach(function (item) {
        var label = (item.textContent || '').trim() || item.getAttribute('aria-label') || '';
        if (label && label.length < 80 && visible(item) && found.every(function (f) { return f.el !== item; })) {
          found.push({ el: item, label: label });
        }
      });
    });
    // Rows only, not a wrapper around several of them.
    return found.filter(function (f) {
      return !found.some(function (g) { return g !== f && f.el.contains(g.el) && g.label !== f.label; });
    });
  }

  function pick(kind, items) {
    return items.filter(function (item) {
      if (kind === 'reply') return REPLY.test(item.label);
      var dislike = DISLIKE.test(item.label);
      return kind === 'dislike' ? dislike : !dislike && LIKE.test(item.label);
    }).pop();
  }

  function useMenu(comment, kind) {
    if (silent) return;
    // A menu still closing belongs to the previous tap: its items must not be pressed.
    var old = menuItems().map(function (item) { return item.el; });
    silent = kind;
    var root = document.documentElement;
    root.setAttribute(SILENT, '');
    var started = Date.now();
    var seen = [];
    function end(delay) {
      setTimeout(function () { root.removeAttribute(SILENT); silent = null; }, delay);
    }
    openMenu(comment);
    (function look() {
      var items = menuItems().filter(function (item) { return old.indexOf(item.el) < 0; });
      var item = pick(kind, items);
      if (item) {
        press(item.el);
        end(400);        // until the menu has slid away
        return;
      }
      if (items.length) seen = items.map(function (i) { return i.label.slice(0, 30); });
      if (Date.now() - started < (seen.length ? 700 : MENU_WAIT_MS)) {
        setTimeout(look, 50);
        return;
      }
      logOnce('menu-' + kind, 'no "' + kind + '" in the menu: ' + (seen.join(' | ') || 'no menu opened'));
      end(0);            // the menu shows, the user can choose there
    })();
  }

  function toggleReplies(comment) {
    var replies = threadOf(comment);
    if (!replies) {
      useMenu(comment, 'reply');
      return;
    }
    if (replies.hasAttribute(CLOSED)) {
      replies.removeAttribute(CLOSED);
      return;
    }
    if (hasReplies(replies) && all(replies, COMMENT).some(visible)) {
      replies.setAttribute(CLOSED, signature(comment));
      return;
    }
    var toggle = togglesOf(replies)[0];
    if (toggle) press(toggle);
    else useMenu(comment, 'reply');
  }

  // The icons are small: the one nearest to the finger counts, with the number beside it.
  function nearest(row, x) {
    var c = controlsOf(row);
    var own = row.querySelector('[' + CONTROL + '="replies"]');
    var best = null;
    [['like', c.like], ['dislike', c.dislike], ['replies', c.replies || own]].forEach(function (pair) {
      if (!pair[1]) return;
      var box = pair[1].getBoundingClientRect();
      var parent = pair[1].parentNode;
      // An icon alone in its box: the whole box (icon and number) belongs to it.
      if (parent !== row && parent.querySelectorAll(ICON).length === 1) box = parent.getBoundingClientRect();
      var distance = x < box.left ? box.left - x : x > box.right ? x - box.right : 0;
      if (distance <= 24 && (!best || distance < best.distance)) best = { kind: pair[0], distance: distance };
    });
    return best && best.kind;
  }

  function isTruncated(el) {
    return !!el && el.scrollHeight > el.clientHeight + 4 && getComputedStyle(el).display !== 'inline';
  }

  function onClick(event) {
    if (passing || !on()) return;
    var target = event.target && event.target.nodeType === 1 ? event.target : event.target && event.target.parentElement;
    var comment = target && target.closest(COMMENT);
    if (!comment) return;
    var row = comment.querySelector('[' + ROW + ']');
    if (!row) return;                                   // not recognised: YouTube's own behaviour

    var control = target.closest('[' + CONTROL + ']');
    var kind = control && control.getAttribute(CONTROL);
    if (kind !== 'menu') {
      if (target.closest(MENU)) return;
      // Links, times and channel names keep working.
      var link = target.closest('a,[role="link"],[class*="Link"]');
      if (link && comment.contains(link) && !link.contains(row)) return;
      // "Read more" of a long comment.
      if (!row.contains(target) && !target.children.length && (target.textContent || '').length < 40 &&
          !(target.matches(TEXT)) && READ_MORE.test((target.textContent || '').trim())) return;
    }

    event.preventDefault();
    event.stopImmediatePropagation();
    if (kind === 'menu') {
      openMenu(comment);
      return;
    }
    if (row.contains(target)) {
      var action = kind ? 'replies' : nearest(row, event.clientX);
      if (action === 'replies') toggleReplies(comment);
      else if (action) useMenu(comment, action);
      return;
    }
    var text = target.closest(TEXT);
    if (text && comment.contains(text) && isTruncated(text)) text.setAttribute(EXPANDED, '');
  }

  // --- Start -----------------------------------------------------------------------------------

  document.addEventListener('click', onClick, true);

  function start() {
    new MutationObserver(schedule).observe(document.documentElement, { childList: true, subtree: true });
    schedule();
  }
  if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', start, { once: true });
  else start();
  YT_LAYOUT.onConfig.push(schedule);
})();
