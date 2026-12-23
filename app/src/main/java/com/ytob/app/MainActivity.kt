package com.ytob.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Rational
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewRenderProcess
import android.webkit.WebViewRenderProcessClient
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import com.ytob.app.adblock.AdBlockFeature
import com.ytob.app.adblock.AdBlocker
import com.ytob.app.extras.ExtrasFeature
import com.ytob.app.feature.FeatureRegistry
import com.ytob.app.inject.ScriptInjector
import com.ytob.app.media.MediaActions
import com.ytob.app.media.MediaFeature
import com.ytob.app.media.MediaHub
import com.ytob.app.media.MediaJs
import com.ytob.app.style.StyleFeature
import com.ytob.app.ui.AppMenu
import com.ytob.app.ui.LoadPanel
import com.ytob.app.ui.MenuButton
import com.ytob.app.ui.MiniPlayerOverlay
import com.ytob.app.web.PageWatch
import com.ytob.app.web.UrlPolicy
import com.ytob.app.web.WebViewSetup
import com.ytob.app.web.YtChromeClient
import com.ytob.app.web.YtWebView
import com.ytob.app.web.YtWebViewClient
import kotlin.math.roundToInt

class MainActivity : AppCompatActivity(), YtChromeClient.Host, PageWatch.Host {

    private lateinit var root: FrameLayout

    /** The WebView the user sees and browses in. */
    private lateinit var webView: WebView

    /**
     * Mini player mode: the WebView of the video that keeps playing, shrunk to a corner over
     * [webView] (which then shows the feed). Null when there is no mini player.
     */
    private var miniWebView: WebView? = null
    private var miniOverlay: MiniPlayerOverlay? = null

    private lateinit var fullscreenContainer: FrameLayout
    private lateinit var menuButton: MenuButton

    /** Notices a page that does not load, and [loadPanel] offers a way out of the empty screen. */
    private lateinit var pageWatch: PageWatch
    private lateinit var loadPanel: LoadPanel
    private lateinit var adBlocker: AdBlocker
    private lateinit var hub: MediaHub
    private lateinit var extras: ExtrasFeature
    private lateinit var style: StyleFeature
    private lateinit var injector: ScriptInjector
    private lateinit var features: FeatureRegistry
    private lateinit var appMenu: AppMenu

    /** Rules or the on/off switch changed: register the new scripts and reload the page. */
    private val onAdBlockChanged: () -> Unit = {
        allWebViews().forEach { features.installScripts(it) }
        reloadPage()
    }

    private val onMediaChanged: () -> Unit = { onMediaStateChanged() }

    private var customView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null
    private var fileCallback: ValueCallback<Array<Uri>>? = null

    /** enterPictureInPictureMode was called and the window has not switched yet. */
    private var pipEntering = false
    private var lastPipKey = ""

    /** The app is hidden with a paused video, and its pages were put to sleep. */
    private var asleep = false
    private val sleepHandler = Handler(Looper.getMainLooper())
    private val sleepTask = Runnable { sleepPages() }

    /** Page width outside PiP; in PiP the video page keeps this width and is scaled down. */
    private var normalPageWidth = 0

    private val fileChooser = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        fileCallback?.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(result.resultCode, result.data))
        fileCallback = null
    }

    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as YtobApp
        adBlocker = app.adBlocker
        hub = app.mediaHub
        extras = app.extras
        style = app.style
        injector = ScriptInjector(this)
        features = FeatureRegistry(listOf(MediaFeature(hub), AdBlockFeature(adBlocker), extras, style), injector)
        appMenu = AppMenu(
            context = this,
            adBlocker = adBlocker,
            playback = hub.settings,
            pipSupported = pipSupported(),
            injectionFallback = !injector.isDocumentStartSupported,
            onReload = ::reloadPage,
            onPlaybackChanged = ::onPlaybackSettingsChanged,
            extras = extras.settings,
            onExtrasChanged = ::onExtrasSettingsChanged,
            skippedSegments = { extras.skippedCount.get() },
            playbackLog = { hub.logText() },
            clearPlaybackLog = { hub.clearLog() },
            style = style,
            onStyleChanged = ::onStyleSettingsChanged,
        )
        adBlocker.addListener(onAdBlockChanged)

        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT

        root = FrameLayout(this)
        fullscreenContainer = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            visibility = View.GONE
        }
        setContentView(root)
        pageWatch = PageWatch(this, hub::log, this)
        loadPanel = LoadPanel(
            this,
            onRetry = { pageWatch.pendingUrl?.let { openPage(it) } ?: webView.reload() },
            onRestart = { restartWebView(pageWatch.pendingUrl ?: webView.url ?: UrlPolicy.HOME_URL) },
        )
        hub.log(
            "app: created, WebView ${WebView.getCurrentWebViewPackage()?.versionName ?: "?"}, " +
                "network ${pageWatch.networkText()}"
        )
        webView = createWebView()
        root.addView(webView, 0, matchParent())
        menuButton = MenuButton(this) { appMenu.show() }
        root.addView(loadPanel, matchParent())
        root.addView(menuButton)
        root.addView(fullscreenContainer, matchParent())
        menuButton.followParent(root)
        root.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            if (isInPictureInPictureMode) {
                layoutForPip()
            } else {
                val contentWidth = root.width - root.paddingLeft - root.paddingRight
                if (contentWidth > 0) normalPageWidth = contentWidth
            }
        }

        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            if (customView == null && !isInPictureInPictureMode) {
                val bars = insets.getInsets(
                    WindowInsetsCompat.Type.systemBars() or
                        WindowInsetsCompat.Type.displayCutout() or
                        WindowInsetsCompat.Type.ime()
                )
                view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            } else {
                view.setPadding(0, 0, 0, 0)
            }
            WindowInsetsCompat.CONSUMED
        }
        applySystemBarAppearance()

        // Order: fullscreen → mini player for a playing video → page history → close the
        // mini player → leave the app.
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    customView != null -> leaveFullscreen()
                    canEnterMiniPlayer() -> enterMiniPlayer()
                    webView.canGoBack() -> webView.goBack()
                    miniWebView != null -> closeMiniPlayer()
                    else -> {
                        isEnabled = false
                        onBackPressedDispatcher.onBackPressed()
                        isEnabled = true
                    }
                }
            }
        })

        hub.addListener(onMediaChanged)
        hub.onLeaveVideo = ::onLeaveVideo
        hub.onWakePage = ::wakePages
        hub.attach(webView)

        val restored = savedInstanceState?.let { webView.restoreState(it) } != null
        if (restored) {
            pageWatch.begin(webView, webView.url ?: UrlPolicy.HOME_URL)
        } else {
            openPage(urlFromIntent(intent) ?: UrlPolicy.HOME_URL)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun createWebView(): WebView {
        val view = YtWebView(this, keepVisible = ::keepPageVisible).apply {
            setBackgroundColor(getColor(R.color.page_background))
        }
        WebViewSetup.configure(view)
        view.webViewClient = YtWebViewClient(
            this, features,
            onRenderProcessGone = ::onRendererGone,
            onUrlChanged = ::onUrlChanged,
            watch = pageWatch,
        )
        view.setWebViewRenderProcessClient(object : WebViewRenderProcessClient() {
            override fun onRenderProcessUnresponsive(view: WebView, renderer: WebViewRenderProcess?) =
                pageWatch.onUnresponsive(view)

            override fun onRenderProcessResponsive(view: WebView, renderer: WebViewRenderProcess?) =
                pageWatch.onResponsive(view)
        })
        view.webChromeClient = YtChromeClient(this)
        features.onWebViewCreated(view)
        return view
    }

    /**
     * The page of [view] is kept "on screen" for Chromium while its video should go on:
     * in PiP, or with background playback on for the WebView that plays the video.
     */
    private fun keepPageVisible(view: WebView): Boolean {
        if (isInPictureInPictureMode || pipEntering) return true
        if (asleep) return false
        return hub.settings.background && hub.isSource(view) && hub.state.hasMedia
    }

    private fun refreshPageVisibility() {
        allWebViews().forEach { (it as? YtWebView)?.refreshVisibility() }
    }

    // region Sleep: app hidden, video paused

    /**
     * A paused video needs no running page. After [SLEEP_AFTER_MS] (long enough for YouTube to
     * start the next video) the pages count as hidden; "play" in the notification wakes them.
     */
    private fun updateSleep() {
        sleepHandler.removeCallbacks(sleepTask)
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) || hub.state.playing) {
            wakePages()
        } else if (!asleep) {
            sleepHandler.postDelayed(sleepTask, SLEEP_AFTER_MS)
        }
    }

    private fun sleepPages() {
        if (asleep || isInPictureInPictureMode || hub.state.playing) return
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return
        asleep = true
        hub.log("app: paused video, page put to sleep")
        refreshPageVisibility()
        allWebViews().forEach { it.onPause() }
    }

    private fun wakePages() {
        if (!asleep) return
        asleep = false
        hub.log("app: page woken up")
        allWebViews().forEach { it.onResume() }
        refreshPageVisibility()
        // "Play" may not come through: sleep again then.
        sleepHandler.removeCallbacks(sleepTask)
        if (!lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) sleepHandler.postDelayed(sleepTask, SLEEP_AFTER_MS)
    }

    // endregion

    private fun destroyWebView(view: WebView) {
        if (hub.isSource(view)) hub.attach(null)
        root.removeView(view)
        view.destroy()
    }

    private fun allWebViews(): List<WebView> = listOfNotNull(webView, miniWebView)

    // region Loading, restart

    /** Opens [url] in the main WebView; [pageWatch] checks that something really appears. */
    private fun openPage(url: String) {
        pageWatch.begin(webView, url)
        webView.loadUrl(url)
    }

    /** WebView.reload() does nothing useful while no page has loaded yet: open its address again. */
    private fun reloadPage() {
        val pending = pageWatch.pendingUrl
        if (pending != null) openPage(pending) else webView.reload()
    }

    override fun showLoadProblem(problem: PageWatch.Problem) {
        if (isInPictureInPictureMode || customView != null) return
        loadPanel.show(problem)
    }

    override fun hideLoadProblem() = loadPanel.hide()

    override fun loadAgain(url: String) {
        webView.stopLoading()
        webView.loadUrl(url)
    }

    override fun restartWebView(url: String) {
        // The renderer process is shared, so ending it also ends a mini player: only when
        // there is none, or when the renderer hangs anyway. Its end comes to onRendererGone.
        if (miniWebView == null || pageWatch.unresponsive) {
            pageWatch.begin(webView, url, automatic = true)
            if (webView.webViewRenderProcess?.terminate() == true) return
        }
        replaceMainWebView(url)
    }

    private fun replaceMainWebView(url: String) {
        val wasSource = hub.isSource(webView)
        destroyWebView(webView)
        webView = createWebView()
        // Feed under a mini player: its videos must not start by themselves.
        webView.settings.mediaPlaybackRequiresUserGesture = miniWebView != null
        root.addView(webView, 0, matchParent())
        if (wasSource || miniWebView == null) hub.attach(webView)
        pageWatch.begin(webView, url, automatic = true)
        webView.loadUrl(url)
    }

    /** The WebView renderer crashed or was killed by the system: start over with a fresh one. */
    private fun onRendererGone(view: WebView, crashed: Boolean) {
        // All WebViews share one renderer, so this comes once per WebView; handle it once.
        if (view !== webView && view !== miniWebView) return
        hub.log("app: WebView process " + if (crashed) "crashed" else "ended (by the system or a restart)")
        val lastUrl = miniWebView?.url ?: pageWatch.pendingUrl ?: webView.url
        if (customView != null) leaveFullscreen()
        miniWebView?.let {
            removeMiniOverlay()
            miniWebView = null
            destroyWebView(it)
        }
        replaceMainWebView(lastUrl ?: UrlPolicy.HOME_URL)
        Toast.makeText(this, R.string.webview_crashed, Toast.LENGTH_SHORT).show()
    }

    // endregion

    /** Any navigation, including YouTube's in-page ones. */
    private fun onUrlChanged(view: WebView, url: String) {
        // A new video opened from the feed while the mini player plays: the new one wins.
        if (view === webView && miniWebView != null && UrlPolicy.isPlayerPage(url)) {
            closeMiniPlayer()
        }
    }

    /** A YouTube link from another app (Telegram, a browser, "Share") while the app is open. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val url = urlFromIntent(intent) ?: return
        if (customView != null) leaveFullscreen()
        // A video link replaces the mini player's video (see onUrlChanged); any other page
        // opens behind it, like a tap in the feed.
        openPage(url)
    }

    private fun urlFromIntent(intent: Intent?): String? {
        intent ?: return null
        val url = when (intent.action) {
            Intent.ACTION_VIEW -> intent.data?.let { UrlPolicy.normalizeIncoming(it) }
            Intent.ACTION_SEND -> UrlPolicy.extractYouTubeUrl(intent.getStringExtra(Intent.EXTRA_TEXT))
                ?.let { UrlPolicy.normalizeIncoming(Uri.parse(it)) }
            else -> null
        }
        if (url != null) hub.log("app: link from another app: $url")
        return url
    }

    // region Playback state, settings

    private fun onMediaStateChanged() {
        val s = hub.state
        miniOverlay?.setPlaying(s.playing)
        updatePipParams()
        if (customView != null) requestedOrientation = fullscreenOrientation()
        if (!lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) updateSleep()
        // A video that is played from the notification while the app is hidden needs the
        // page to count as visible again.
        if (!lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) refreshPageVisibility()
        if (s.playing && hub.settings.background) askNotificationPermissionOnce()
    }

    private fun onPlaybackSettingsChanged() {
        val background = hub.settings.background
        allWebViews().forEach {
            features.installScripts(it)
            MediaJs.setBackground(it, background)
            MediaJs.setMini(it, hub.settings.miniPlayer)
        }
        hub.onSettingsChanged()
        refreshPageVisibility()
        lastPipKey = ""
        updatePipParams()
    }

    /** SponsorBlock or dislike settings changed: the open pages switch at once, no reload. */
    private fun onExtrasSettingsChanged() {
        allWebViews().forEach { features.installScripts(it) }
        extras.applySettings(allWebViews())
    }

    /**
     * Look switches or user.css / user.js changed: styles switch at once on the open pages;
     * a changed user.js needs a reload of the page the user browses (not of a mini player).
     */
    private fun onStyleSettingsChanged(reload: Boolean) {
        allWebViews().forEach { features.installScripts(it) }
        style.applySettings(allWebViews())
        if (reload) reloadPage()
    }

    /** Media notifications work without it, but some phones hide them until it is granted. */
    private fun askNotificationPermissionOnce() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        if (hub.settings.notificationPermissionAsked) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        ) return
        if (!lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return
        hub.settings.notificationPermissionAsked = true
        notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    // endregion

    // region Mini player ("Back" from a playing video)

    private fun canEnterMiniPlayer(): Boolean {
        if (miniWebView != null || !hub.settings.miniPlayer) return false
        if (!hub.isSource(webView)) return false
        val s = hub.state
        return s.hasMedia && s.playing && s.isWatchPage && UrlPolicy.isPlayerPage(webView.url)
    }

    /**
     * m.youtube.com has no mini player of its own: leaving the watch page ends the video.
     * So the WebView with the video stays alive, shrinks to a corner and shows only the video,
     * and a second WebView opens the page the user came from.
     */
    private fun enterMiniPlayer(targetUrl: String? = null) {
        val playing = webView
        val browseUrl = targetUrl ?: previousNonPlayerUrl(playing)
        miniWebView = playing
        webView = createWebView()
        // Videos in the feed must not start by themselves and take the sound from the mini player.
        webView.settings.mediaPlaybackRequiresUserGesture = true
        root.addView(webView, 0, matchParent())
        hub.log("app: mini player on")
        openPage(browseUrl)
        MediaJs.fill(playing, true)
        layoutMiniPlayer()
    }

    /** The YouTube logo or another page link was tapped on a playing video (see media.js). */
    private fun onLeaveVideo(view: WebView, url: String) {
        if (view !== webView) return
        val uri = Uri.parse(url)
        if (!UrlPolicy.isYouTube(uri) || UrlPolicy.isPlayerPage(url)) return
        if (canEnterMiniPlayer()) {
            enterMiniPlayer(url)
        } else {
            webView.loadUrl(url)
        }
    }

    private fun previousNonPlayerUrl(view: WebView): String {
        val history = view.copyBackForwardList()
        for (i in history.currentIndex - 1 downTo 0) {
            val url = history.getItemAtIndex(i)?.url ?: continue
            if (UrlPolicy.isYouTube(Uri.parse(url)) && !UrlPolicy.isPlayerPage(url)) return url
        }
        return UrlPolicy.HOME_URL
    }

    private fun layoutMiniPlayer() {
        val mini = miniWebView ?: return
        val width = root.width - root.paddingLeft - root.paddingRight
        val height = root.height - root.paddingTop - root.paddingBottom
        if (width <= 0 || height <= 0) {
            root.post { layoutMiniPlayer() }
            return
        }
        val landscape = width > height
        val miniWidth = (width * if (landscape) 0.34f else 0.55f).roundToInt()
        val miniHeight = miniWidth * 9 / 16
        val marginEnd = dp(12)
        val marginBottom = dp(if (landscape) 12 else 64)
        val params = FrameLayout.LayoutParams(miniWidth, miniHeight, Gravity.BOTTOM or Gravity.END).apply {
            setMargins(0, 0, marginEnd, marginBottom)
        }

        // The page keeps a normal phone-width viewport (full width, 16:9 high) and the view is
        // scaled down. A tiny viewport made YouTube lay its player out wrongly (a dark block
        // over half of the video).
        val pageHeight = width * 9 / 16
        val scale = miniWidth.toFloat() / width
        mini.layoutParams = FrameLayout.LayoutParams(width, pageHeight, Gravity.TOP or Gravity.START)
        mini.pivotX = 0f
        mini.pivotY = 0f
        mini.scaleX = scale
        mini.scaleY = scale
        mini.translationX = (width - miniWidth - marginEnd).toFloat()
        mini.translationY = (height - miniHeight - marginBottom).toFloat()
        mini.outlineProvider = MiniPlayerOverlay.roundedOutline(dp(10) / scale)
        mini.clipToOutline = true
        mini.elevation = dp(8).toFloat()

        val overlay = miniOverlay ?: MiniPlayerOverlay(
            this,
            onExpand = ::expandMiniPlayer,
            onPlayPause = { hub.command("toggle") },
            onClose = ::closeMiniPlayer,
        ).also {
            miniOverlay = it
            it.elevation = dp(9).toFloat()
            it.setPlaying(hub.state.playing)
            root.addView(it, root.indexOfChild(mini) + 1)
        }
        overlay.layoutParams = FrameLayout.LayoutParams(params)
        overlay.visibility = View.VISIBLE
        webView.visibility = View.VISIBLE
    }

    /** Mini player fills the whole window (PiP), keeping its WebView attached. */
    private fun showMiniFull() {
        val mini = miniWebView ?: return
        mini.clipToOutline = false
        miniOverlay?.visibility = View.GONE
        webView.visibility = View.INVISIBLE
        layoutForPip()
    }

    /**
     * In PiP the window is a few centimetres wide. Laid out at that size, YouTube's page breaks
     * its player (half of the video black), so the video page keeps its normal width, gets the
     * PiP window's proportions, and is scaled down to fit the window.
     */
    private fun layoutForPip() {
        if (customView != null) return
        val view = miniWebView ?: webView
        val width = root.width
        val height = root.height
        if (width <= 0 || height <= 0) return
        val pageWidth = maxOf(normalPageWidth, width)
        val pageHeight = (pageWidth.toLong() * height / width).toInt()
        val params = view.layoutParams as? FrameLayout.LayoutParams
        if (params == null || params.width != pageWidth || params.height != pageHeight ||
            params.gravity != (Gravity.TOP or Gravity.START)
        ) {
            view.layoutParams = FrameLayout.LayoutParams(pageWidth, pageHeight, Gravity.TOP or Gravity.START)
        }
        val scale = width.toFloat() / pageWidth
        view.pivotX = 0f
        view.pivotY = 0f
        view.scaleX = scale
        view.scaleY = scale
        view.translationX = 0f
        view.translationY = 0f
    }

    private fun resetMiniTransform(view: View) {
        view.scaleX = 1f
        view.scaleY = 1f
        view.translationX = 0f
        view.translationY = 0f
    }

    private fun removeMiniOverlay() {
        miniOverlay?.let { root.removeView(it) }
        miniOverlay = null
    }

    /** Tap on the mini player: back to the full video, the browsing WebView goes away. */
    private fun expandMiniPlayer() {
        val mini = miniWebView ?: return
        val browse = webView
        miniWebView = null
        removeMiniOverlay()
        resetMiniTransform(mini)
        mini.layoutParams = matchParent()
        mini.clipToOutline = false
        mini.elevation = 0f
        webView = mini
        pageWatch.stop(mini)   // it watched the page under the mini player
        destroyWebView(browse)
        MediaJs.fill(mini, false)
    }

    /** "✕" on the mini player: the video ends, the feed stays. */
    private fun closeMiniPlayer() {
        val mini = miniWebView ?: return
        miniWebView = null
        removeMiniOverlay()
        destroyWebView(mini)
        webView.settings.mediaPlaybackRequiresUserGesture = false
        hub.attach(webView)
        hub.log("app: mini player closed")
    }

    // endregion

    // region Picture-in-picture

    private fun pipSupported(): Boolean =
        packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)

    private fun wantsAutoPip(): Boolean {
        val s = hub.state
        return hub.settings.pip && pipSupported() && s.hasMedia && s.playing
    }

    private fun pipParams(): PictureInPictureParams {
        val s = hub.state
        val builder = PictureInPictureParams.Builder()
            .setAspectRatio(pipAspect(s.width, s.height))
            .setActions(pipActions(s.playing, s.isShorts))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setAutoEnterEnabled(wantsAutoPip())
            builder.setSeamlessResizeEnabled(false)
        }
        return builder.build()
    }

    private fun pipAspect(width: Int, height: Int): Rational {
        if (width <= 0 || height <= 0) return Rational(16, 9)
        val ratio = width.toDouble() / height
        return when {
            ratio > MAX_PIP_RATIO -> Rational(239, 100)
            ratio < 1 / MAX_PIP_RATIO -> Rational(100, 239)
            else -> Rational(width, height)
        }
    }

    /** Shorts get previous / next instead of rewind / forward. */
    private fun pipActions(playing: Boolean, shorts: Boolean): List<RemoteAction> = listOf(
        if (shorts) {
            remoteAction(R.drawable.ic_media_previous, R.string.media_previous, MediaActions.PREVIOUS)
        } else {
            remoteAction(R.drawable.ic_media_rewind, R.string.media_rewind, MediaActions.REWIND)
        },
        if (playing) {
            remoteAction(R.drawable.ic_media_pause, R.string.media_pause, MediaActions.PAUSE)
        } else {
            remoteAction(R.drawable.ic_media_play, R.string.media_play, MediaActions.PLAY)
        },
        if (shorts) {
            remoteAction(R.drawable.ic_media_next, R.string.media_next, MediaActions.NEXT)
        } else {
            remoteAction(R.drawable.ic_media_forward, R.string.media_forward, MediaActions.FORWARD)
        },
    )

    private fun remoteAction(icon: Int, title: Int, action: String): RemoteAction {
        val text = getString(title)
        return RemoteAction(Icon.createWithResource(this, icon), text, text, MediaActions.pendingIntent(this, action))
    }

    /** Keeps the system's PiP settings (auto-enter, aspect ratio, buttons) in step with the video. */
    private fun updatePipParams() {
        if (!pipSupported()) return
        val s = hub.state
        val key = "${wantsAutoPip()}|${s.playing}|${s.isShorts}|${s.width}x${s.height}"
        if (key == lastPipKey) return
        lastPipKey = key
        try {
            setPictureInPictureParams(pipParams())
        } catch (e: Exception) {
            // PiP not allowed for the app (switched off in system settings)
        }
    }

    /** Android 11 has no auto-enter: "Home" calls this, and PiP starts by hand. */
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) return
        if (!wantsAutoPip() || isInPictureInPictureMode) return
        pipEntering = try {
            enterPictureInPictureMode(pipParams())
        } catch (e: Exception) {
            false
        }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        pipEntering = false
        pageWatch.setForeground(!isInPictureInPictureMode && lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
        hub.log("app: PiP " + if (isInPictureInPictureMode) "on" else "off")
        refreshPageVisibility()
        if (isInPictureInPictureMode) {
            menuButton.visibility = View.GONE
            if (miniWebView != null) {
                showMiniFull()
            } else if (customView == null) {
                MediaJs.fill(webView, true)
                layoutForPip()
            }
        } else {
            if (customView == null) menuButton.visibility = View.VISIBLE
            if (miniWebView != null) {
                layoutMiniPlayer()
            } else {
                resetMiniTransform(webView)
                webView.layoutParams = matchParent()
                MediaJs.fill(webView, false)
            }
            // The PiP window was closed (not expanded back): stop the video like YouTube does.
            if (lifecycle.currentState == Lifecycle.State.CREATED) {
                hub.command("pause")
                allWebViews().forEach { MediaJs.setForeground(it, false) }
            }
        }
        ViewCompat.requestApplyInsets(root)
    }

    // endregion

    // region Fullscreen video

    override fun enterFullscreen(view: View, callback: WebChromeClient.CustomViewCallback) {
        if (customView != null) {
            callback.onCustomViewHidden()
            return
        }
        customView = view
        customViewCallback = callback
        fullscreenContainer.addView(view, matchParent())
        fullscreenContainer.visibility = View.VISIBLE
        webView.visibility = View.INVISIBLE
        menuButton.visibility = View.GONE

        requestedOrientation = fullscreenOrientation()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
        ViewCompat.requestApplyInsets(root)
    }

    /** Vertical videos stay upright; a video of unknown size keeps what is set, landscape at first. */
    private fun fullscreenOrientation(): Int {
        val s = hub.state
        return when {
            s.width > 0 && s.height > s.width -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            s.width <= 0 && requestedOrientation == ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT -> requestedOrientation
            else -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
    }

    override fun exitFullscreen() {
        val view = customView ?: return
        fullscreenContainer.removeView(view)
        fullscreenContainer.visibility = View.GONE
        webView.visibility = View.VISIBLE
        if (!isInPictureInPictureMode) menuButton.visibility = View.VISIBLE
        customView = null
        customViewCallback = null

        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.getInsetsController(window, window.decorView)
            .show(WindowInsetsCompat.Type.systemBars())
        ViewCompat.requestApplyInsets(root)
    }

    /** Back button in fullscreen: tell the page to leave fullscreen, then restore the UI. */
    private fun leaveFullscreen() {
        val callback = customViewCallback
        exitFullscreen()
        callback?.onCustomViewHidden()
    }

    // endregion

    override fun openFileChooser(
        callback: ValueCallback<Array<Uri>>,
        params: WebChromeClient.FileChooserParams,
    ): Boolean {
        fileCallback?.onReceiveValue(null)
        fileCallback = callback
        return try {
            fileChooser.launch(params.createIntent())
            true
        } catch (e: Exception) {
            fileCallback = null
            false
        }
    }

    private fun applySystemBarAppearance() {
        val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = !night
            isAppearanceLightNavigationBars = !night
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        applySystemBarAppearance()
        if (miniWebView != null && !isInPictureInPictureMode) root.post { layoutMiniPlayer() }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        (miniWebView ?: webView).saveState(outState)
    }

    override fun onStart() {
        super.onStart()
        hub.log("app: on screen")
        pageWatch.setForeground(!isInPictureInPictureMode)
        allWebViews().forEach { MediaJs.setForeground(it, true) }
        wakePages()
        sleepHandler.removeCallbacks(sleepTask)
        adBlocker.checkDaily(
            onRules = { allWebViews().forEach { features.installScripts(it) } },
            onNewApp = { Toast.makeText(this, getString(R.string.new_app, it.version), Toast.LENGTH_LONG).show() },
        )
    }

    override fun onResume() {
        super.onResume()
        hub.log("app: resumed")
        pipEntering = false
        allWebViews().forEach { it.onResume() }
        appMenu.refreshLinks()
    }

    override fun onPause() {
        CookieManager.getInstance().flush()
        // WebView.onPause() stops the video, so it is skipped while the video should go on:
        // in PiP, or with background playback on and a video loaded.
        val keepPlaying = isInPictureInPictureMode || pipEntering ||
            (hub.settings.background && hub.state.hasMedia)
        hub.log("app: paused, keep playing=$keepPlaying (pip=$isInPictureInPictureMode, video=${hub.state.hasMedia})")
        if (!keepPlaying) {
            hub.command("pause")
            allWebViews().forEach { it.onPause() }
        }
        super.onPause()
    }

    override fun onStop() {
        super.onStop()
        pageWatch.setForeground(false)
        hub.log("app: hidden, page kept visible=${keepPageVisible(miniWebView ?: webView)}")
        if (!isInPictureInPictureMode) {
            allWebViews().forEach { MediaJs.setForeground(it, false) }
        }
        updateSleep()
    }

    override fun onDestroy() {
        hub.removeListener(onMediaChanged)
        hub.onLeaveVideo = null
        hub.onWakePage = null
        sleepHandler.removeCallbacks(sleepTask)
        adBlocker.removeListener(onAdBlockChanged)
        fileCallback?.onReceiveValue(null)
        fileCallback = null
        pageWatch.destroy()
        removeMiniOverlay()
        miniWebView?.let { destroyWebView(it) }
        miniWebView = null
        destroyWebView(webView)
        super.onDestroy()
    }

    private fun matchParent() = FrameLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.MATCH_PARENT,
    )

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()

    private companion object {
        const val MAX_PIP_RATIO = 2.39
        const val SLEEP_AFTER_MS = 60_000L
    }
}
