package com.ytob.app

import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.ytob.app.adblock.AdBlockFeature
import com.ytob.app.adblock.AdBlocker
import com.ytob.app.feature.FeatureRegistry
import com.ytob.app.inject.ScriptInjector
import com.ytob.app.ui.AppMenu
import com.ytob.app.ui.MenuButton
import com.ytob.app.web.UrlPolicy
import com.ytob.app.web.WebViewSetup
import com.ytob.app.web.YtChromeClient
import com.ytob.app.web.YtWebViewClient

class MainActivity : AppCompatActivity(), YtChromeClient.Host {

    private lateinit var root: FrameLayout
    private lateinit var webView: WebView
    private lateinit var fullscreenContainer: FrameLayout
    private lateinit var menuButton: MenuButton
    private lateinit var adBlocker: AdBlocker
    private lateinit var injector: ScriptInjector
    private lateinit var adBlockFeature: AdBlockFeature
    private lateinit var features: FeatureRegistry
    private lateinit var appMenu: AppMenu

    /** Rules or the on/off switch changed: register the new scripts and reload the page. */
    private val onAdBlockChanged: () -> Unit = {
        adBlockFeature.apply(webView)
        webView.reload()
    }

    private var customView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null
    private var fileCallback: ValueCallback<Array<Uri>>? = null

    private val fileChooser = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        fileCallback?.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(result.resultCode, result.data))
        fileCallback = null
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        adBlocker = (application as YtobApp).adBlocker
        injector = ScriptInjector(this)
        adBlockFeature = AdBlockFeature(adBlocker, injector)
        features = FeatureRegistry.createDefault(adBlockFeature)
        appMenu = AppMenu(
            context = this,
            adBlocker = adBlocker,
            injectionFallback = !injector.isDocumentStartSupported,
            onReload = { webView.reload() },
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
        createWebView()
        menuButton = MenuButton(this) { appMenu.show() }
        root.addView(menuButton)
        root.addView(fullscreenContainer, matchParent())
        menuButton.followParent(root)

        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            if (customView == null) {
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

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    customView != null -> leaveFullscreen()
                    webView.canGoBack() -> webView.goBack()
                    else -> {
                        isEnabled = false
                        onBackPressedDispatcher.onBackPressed()
                        isEnabled = true
                    }
                }
            }
        })

        val restored = savedInstanceState?.let { webView.restoreState(it) } != null
        if (!restored) {
            webView.loadUrl(urlFromIntent(intent) ?: UrlPolicy.HOME_URL)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun createWebView() {
        webView = WebView(this).apply {
            setBackgroundColor(getColor(R.color.page_background))
        }
        WebViewSetup.configure(webView)
        webView.webViewClient = YtWebViewClient(this, features, onRenderProcessGone = ::rebuildWebView)
        webView.webChromeClient = YtChromeClient(this)
        features.onWebViewCreated(webView)
        root.addView(webView, 0, matchParent())
    }

    /** The WebView renderer crashed or was killed by the system: start over with a fresh one. */
    private fun rebuildWebView() {
        val lastUrl = webView.url
        if (customView != null) leaveFullscreen()
        root.removeView(webView)
        webView.destroy()
        createWebView()
        webView.loadUrl(lastUrl ?: UrlPolicy.HOME_URL)
        Toast.makeText(this, R.string.webview_crashed, Toast.LENGTH_SHORT).show()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        urlFromIntent(intent)?.let { webView.loadUrl(it) }
    }

    private fun urlFromIntent(intent: Intent?): String? {
        intent ?: return null
        return when (intent.action) {
            Intent.ACTION_VIEW -> intent.data?.let { uri ->
                UrlPolicy.fromYouTubeScheme(uri) ?: uri.takeIf { UrlPolicy.isYouTube(it) }?.toString()
            }
            Intent.ACTION_SEND -> UrlPolicy.extractYouTubeUrl(intent.getStringExtra(Intent.EXTRA_TEXT))
            else -> null
        }
    }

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

        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
        ViewCompat.requestApplyInsets(root)
    }

    override fun exitFullscreen() {
        val view = customView ?: return
        fullscreenContainer.removeView(view)
        fullscreenContainer.visibility = View.GONE
        webView.visibility = View.VISIBLE
        menuButton.visibility = View.VISIBLE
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
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        webView.saveState(outState)
    }

    override fun onResume() {
        super.onResume()
        webView.onResume()
    }

    override fun onPause() {
        webView.onPause()
        CookieManager.getInstance().flush()
        super.onPause()
    }

    override fun onDestroy() {
        adBlocker.removeListener(onAdBlockChanged)
        fileCallback?.onReceiveValue(null)
        fileCallback = null
        root.removeView(webView)
        webView.destroy()
        super.onDestroy()
    }

    private fun matchParent() = FrameLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.MATCH_PARENT,
    )
}
