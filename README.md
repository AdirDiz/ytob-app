# Ytob

Personal Android app: m.youtube.com in a fullscreen WebView, Android 11+.

## Download

Every push to `main` builds a signed APK in GitHub Actions and publishes it as a release.
Latest build: https://github.com/AdirDiz/ytob-app/releases/latest/download/ytob.apk
(you must be signed in to GitHub, the repository is private).

All builds are signed with the same key (`keystore/ytob-release.jks`), so a new APK installs over the old one and keeps the login.

## Structure

- `MainActivity` hosts the WebView, fullscreen video and back button.
- `web/` holds WebView settings, the User-Agent fix for Google sign-in, URL routing and the WebView clients.
- `feature/` is the extension point for later stages: each feature implements `WebFeature` and is added in `FeatureRegistry.createDefault()`.

## Page that does not load

`web/PageWatch` watches the main WebView from `loadUrl` until the page shows text or a picture; `ui/LoadPanel` is the
card with "Повторить" and "Перезапустить" (new WebView). Nothing after 6 s: the card shows, the load goes on. No page
after 15 s: asked for again, then once more in a new WebView. A failed load is retried after 3, 10 and 30 s and when
the network returns. Every step is a `load:` line in the log (address without its query, network, error, WebView
process hang or end), and the log starts with the WebView version.

## Ad blocking (Stage 2)

- `inject/ScriptInjector` adds the scripts from `assets/inject/` to every YouTube page at document start
  (before YouTube's own scripts) with `addDocumentStartJavaScript`. Modules: `adblock.js` (removes
  `adPlacements`, `playerAds`, `adSlots` and ad cards from `ytInitialPlayerResponse`, `ytInitialData`,
  `JSON.parse`, `fetch` and `XMLHttpRequest` responses), `skipper.js` (fallback: an ad that still starts is
  muted, jumped to its end and skipped), `cosmetic.js` (CSS that hides ad cards and banners).
- `adblock/AdBlocker` blocks ad and tracking requests in `shouldInterceptRequest`, for pages and for
  YouTube's service worker.
- All rules live in `app/src/main/assets/rules.json`. The app menu (round shield button, can be dragged)
  shows the rules version, switches blocking on and off, and has "Обновить фильтры", which downloads
  `rules.json` from the first source that answers:
  1. `https://raw.githubusercontent.com/AdirDiz/ytob-rules/main/rules.json` (separate public repository),
  2. `https://raw.githubusercontent.com/AdirDiz/ytob-app/main/app/src/main/assets/rules.json` (works only if this repository is public),
  3. or any address set in the menu under "Источник фильтров".
- Once a day, when the app comes on screen, the rules are also checked without the button. New ones work from
  the next page load; the open page is not reloaded. The same check reads `app.json` in `ytob-rules` and offers a
  newer app build in the menu. The release workflow writes that file if this repository has the secret
  `RULES_TOKEN` (a fine-grained token with "Contents: read and write" on `ytob-rules` only).
- To publish new rules, edit `rules.json` and **increase `version`**: the app only takes a file with a
  higher version than the one it has.

## Background playback, PiP and mini player (Stage 3)

- `assets/inject/media.js` (document start, every YouTube page): while "Фон" is on, `document.hidden` /
  `visibilityState` always report a visible page and `visibilitychange` never reaches YouTube, so it does
  not pause the video. It also reports the current video (state, position, title, artwork) to the app and
  takes commands back (`window.__ytobMedia.command`), and has a "fill" mode that shows only the video.
- `media/MediaFeature` connects the page to the app with a WebMessageListener limited to YouTube origins.
- `media/MediaHub` (app-wide) owns the `MediaSession` (lock screen, headset buttons), pauses when headphones
  are unplugged, and starts `media/PlaybackService`: a `mediaPlayback` foreground service with the media
  notification (rewind 10 s, play/pause, forward 10 s, next when YouTube offers it, close).
- `MainActivity` does not call `WebView.onPause()` while a video should keep playing (it stops media).
- PiP: "Home" while a video plays opens a small window (`setAutoEnterEnabled` on Android 12+,
  `onUserLeaveHint` on Android 11); the page switches to fill mode; PiP buttons: rewind, play/pause, forward.
  Closing the PiP window pauses the video.
- Blocked pauses: while the user cannot reach YouTube's controls (background, PiP, mini player), a `pause()`
  the app did not ask for is ignored, but only on a video that really plays. YouTube repeats such a pause (on a
  video opened from liked videos in PiP, about four times a second for minutes); the log gets one line with a
  deeper stack and YouTube's player state per burst, then a count. Back on screen (PiP closed, app shown),
  if YouTube's player still says "paused" while the video plays, it is told the video plays
  (`syncAfterBlockedPauses`), so its buttons and the next page do not act on the wrong state.
- Controls after a return (`settlePlayer`): the window often gets its focus up to a second after PiP ends, so the
  page waits for it (the sync above used to be skipped then, and YouTube's controls stayed on screen, dead). If the
  player still says "paused" or "buffering" over a moving video, a very short real pause and play brings it back in
  step; controls that stay on screen 4.5 s without a touch are closed. Watch pages only, playing video only.
- Stall watch: while the app is on screen, a 1 s page timer that comes more than 2 s late logs
  `page was stuck for N s`, so a hang shows in the log with what happened before it.
- A pause nobody asked for by `pause()` may be Android giving the sound to a call or another app. In the background
  the page then asks the app (`resumeCheck`, `media/OtherAudio`) and stays paused while a call, a recording or
  another playback is active.
- Sleep: with the app hidden and the video paused for a minute, the pages count as hidden (`sleepPages`); "play" in
  the notification or opening the app wakes them.
- Log: `media/LogFile` keeps it on disk across restarts, 200 KB at most (the older half is dropped). The menu shows the
  last 1000 lines. A crash and the reason the previous run ended are logged too.
- Fullscreen follows the video: portrait for a vertical one, landscape otherwise.
- Mini player: m.youtube.com has no mini player of its own (leaving the watch page ends the video), so
  "Back" from a playing video shrinks its WebView to a corner (fill mode) and opens the previous page in a
  second WebView. Tap the mini player to return to the video, ✕ to close it; opening another video closes it.
- Back order: fullscreen → mini player (playing video) → page history → close mini player → leave the app.
- Menu switches: "Фон", "PiP", "Мини-плеер" (`media/PlaybackSettings`).

## SponsorBlock and dislikes (Stage 4)

- `extras/ExtrasFeature` adds four page modules and a second page bridge (`ytobExtras`, a WebMessageListener
  for YouTube origins). All network requests are made by the app (`extras/ExtrasNetwork`), never by the page,
  so YouTube's CSP and Trusted Types cannot block them. Answers are cached (segments 30 min, votes 10 min).
- `assets/inject/extras.js` follows the open video, also on YouTube's in-page navigations: YouTube's
  navigation events, `popstate`, a slow poll, and the app's `doUpdateVisitedHistory`, which also starts the
  downloads before the page asks.
- A failed request is repeated after 5, 15, 30, 60 s and so on up to 5 min while the video is open, and when the
  network returns (`retryLater` in `extras.js`).
- `assets/inject/sponsorblock.js`: segments come from `sponsor.ajay.app` by the private hash-prefix lookup
  (only the first 4 hex characters of SHA-256 of the video id are sent). A segment of an enabled category is
  skipped when playback enters it; the note "Пропущено: …" has "Вернуть", which goes back and does not skip
  that segment again. Segments are marked in colour on the seek bar. Works in the mini player, PiP and
  fullscreen (no note while only the video is shown). Categories (menu → "Что проматывать…"): sponsor,
  self-promotion and "subscribe" reminders by default; intro, outro, non-music part of music videos and
  filler can be added.
- `assets/inject/dislikes.js`: counts from `returnyoutubedislikeapi.com` go into YouTube's own buttons in a
  compact 12px style: dislikes always, likes when YouTube shows no like count itself. They follow the user's own
  taps. Watch pages only.
- A segment the user moves into on purpose (seek bar, double tap) is left playing; only playback running into
  it is skipped. Skips go through the player's own `seekTo`.
- Seek bar marks: the bar is searched in the whole page (m.youtube.com keeps its controls outside
  `#movie_player`) along the bottom of the video: the `seekbar.bar` selectors first, then the widest slider or
  element with progress/seek/scrub in its class. If none is found, also after a tap that shows the controls,
  the log describes the candidates.
- `assets/inject/selectors.js` holds every YouTube selector these features use. If YouTube changes its layout,
  fix the lists there, or override them without an app update with a `"selectors"` object in `rules.json`
  (same shape, e.g. `{"selectors": {"dislike": {"button": ["…"]}}}`) and a higher `version`.
- Menu section "SponsorBlock и дизлайки": SponsorBlock on/off, categories, seek bar marks, dislikes on/off.
  Changes apply to the open page at once. The playback log shows what was found and skipped
  (`sponsorblock:` and `dislikes:` lines).

## Look of the pages and user.css / user.js (Stage 5)

- `style/StyleFeature` adds two page modules. `assets/inject/layout.js` holds every selector and size of
  the styling; `assets/inject/style.js` applies it. Menu section "Вид" (`style/StyleSettings`):
  - "Компактные шторки, меню и комментарии" (on by default): a bottom sheet (any element from
    `sheetCandidates` that is fixed or absolute, full width and attached to the bottom of the screen) is
    marked `data-ytob-sheet` and becomes a floating card with 8px margins, 16px corners and at most 560px
    wide; its rows are 44px with 14px text. Comments, the description and the panel title get smaller text,
    avatars and spacing. The comments/description panels are only made compact, not floating.
  - "Удобные комментарии: иконки и гифки" (on by default), two more modules:
    - `assets/inject/comments.js`: on m.youtube.com a tap anywhere on a comment, icons included, opens one
      menu. Here the comment icon opens and closes the replies (YouTube's "N replies" / "hide replies" buttons
      are hidden, "more replies" of a long branch stays; without replies it starts a reply), like and dislike
      work from their icons, and the menu is behind the three dots. A like presses the item of the comment's own
      menu, opened unseen; if the item is not found by its label (`commentLikeWords`, `commentDislikeWords` in
      `layout.js`), the menu becomes visible. A comment whose parts are not found keeps YouTube's behaviour.
      The icons are 24px in 36px pills in a 48px row, the comment icon with a label ("Ответы 12", "Ответить").
      YouTube's menu has its own history entry (`#bottom-sheet`) and closes with `history.back()`: the menu gets
      350 ms to settle before its item is pressed, and an extra "back" while it is used unseen is stopped, because
      it would leave the video. A long comment opens with "read more" or a tap on its text; if YouTube does not
      open it, its text is unfolded here. Log lines: `comments:`.
    - `assets/inject/gifs.js`: the mobile site gets no address for GIFs in comments, only a "not supported"
      sentence. When such a comment comes near the screen, the same comment is requested from YouTube as the
      desktop site does and the picture replaces the sentence. Log lines: `gifs:`.
  - "Скрыть Shorts" (off by default): Shorts shelves, single Shorts in lists, the bottom-bar button and the
    channel tab.
  - "Скрыть промо и лишние блоки" (on by default): Premium offers, surveys, info panels, merch, tickets…
  - "Свой CSS и JS": the user's own `user.css` and `user.js`.
  Switches apply to the open page at once (`window.__ytobStyle.setConfig`).
- Every list of `layout.js` can be replaced or extended without an app update with a `"layout"` object in
  `rules.json` (`{"layout": {"shortsExtra": ["…"], "compactExtra": ["css rule"]}}`) and a higher `version`.
  The bottom navigation bar (Главная, Shorts, Подписки…) is made 48px high with 10px labels and 22px icons.
  Sizes are CSS variables (`--ytob-item-font`, `--ytob-sheet-max-width`, `--ytob-nav-height`, …) that `user.css` can override.
- Besides the class names, a sheet is also found by position: after a tap, the element at the bottom
  centre of the screen and its parents are checked (fixed/absolute, full width, at the bottom). All text in a
  marked sheet gets the menu size, and its innermost buttons/links the row height.
- The log has a `layout:` line for every bottom sheet and panel found (element, size, row height, font),
  so selectors can be fixed from a phone log.
- `user.css` and `user.js` are downloaded by "Обновить фильтры" from the folder of the rules file
  (by default `https://raw.githubusercontent.com/AdirDiz/ytob-rules/main/user.css` and `user.js`), kept in
  the app's storage (`style/UserFiles`), and fall back to `assets/user/` until the first download or when
  the repository has no such file (404). They have no version number: whatever the repository has wins.
  - `user.css` is added last, applied at once.
  - `user.js` runs as its own document-start script (`WebFeature.separateScripts`), top frame only, so a
    syntax error in it cannot stop ad blocking or the other modules. It gets helpers `ytob.ready`,
    `ytob.onPage`, `ytob.addStyle`, `ytob.log` (lines `user.js:` in the log); runtime errors are logged. A
    file with only comments is not injected. A changed `user.js` reloads the page.
  - Menu → "Как поправить свой CSS и JS…" explains it and opens the files' GitHub editor.

## Shorts in PiP and in the background

- On a Shorts page the app's rewind / forward / previous / next buttons (PiP, notification, lock screen,
  headset) switch to the previous / next Short (`shortsStep` in `media.js`). Ways are tried in order until the
  Short id in the address changes: scroll the carousel to the next item (its real height, not the screen's),
  YouTube's own next/previous button, a whole-screen scroll, ArrowUp/ArrowDown. The log says which worked. PiP and the notification show previous / next
  icons for Shorts.
  In PiP the fill mode is switched off while the list moves (a pinned player keeps YouTube from starting the
  next Short), the list jumps a whole screen at once, then only the Short in the middle of the screen plays
  (the others are paused), and fill mode comes back on that Short. Each Short may have its own `<video>`:
  the one that last started playing is the current one for the app (state, PiP aspect ratio).
  After a switch the app waits (up to ~3.5 s) for the `<video>` that really plays the new Short (playing,
  with a picture, time moving), not just the one in the middle of the screen, and the PiP window (fill mode)
  follows whichever `<video>` plays; otherwise PiP showed a still first frame while the sound came from
  another element.
- Back from PiP to the full window (`leaveFill` in `media.js`): the fill mode gives back only the inline styles
  YouTube did not change meanwhile (the Shorts list moves its items itself). 0.5 s and 1.6 s later the playing
  `<video>` is checked and one `back from PiP (n): …` log line says where it is, how much of the window it covers,
  what covers it, which list item is on screen and which holds the video, and whether new frames come.
  A playing Short that is not on screen: the page is asked to place its player again (1 px scroll, resize
  event), then the list goes to the item with the video. A video on screen without new frames is redrawn
  (new layer, then a seek in place).
  The log line also gives the list and item heights and how far the list rests from an item. If the list rests
  between two items, an item is not as high as the list, or a vertical Short's player does not reach the top and
  bottom of the window (all left at the PiP window's size), a black strip shows: the page gets a resize event and
  the list is put back on the item. A 3:4 or wider Short keeps its black bars, as in YouTube.
- Pauses after a Shorts switch: the app stops the previous Short directly on its element, so YouTube's own
  `pause()` calls are not let through meanwhile (the new Short used to stand still in PiP until PLAY). In fill
  mode a pause that got through anyway is resumed, like in the background.
- While a Short plays minimized (PiP or app in the background), it does not loop: `loop` is switched off and
  the next Short starts when it ends (a jump from the end back to the start also counts). Back on screen,
  looping is restored. Log lines start with `shorts:`.
