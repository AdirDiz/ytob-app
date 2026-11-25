package com.ytob.app.media

import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.WebView
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.ytob.app.feature.WebFeature
import com.ytob.app.inject.ScriptInjector
import org.json.JSONObject
import java.lang.ref.WeakReference

/**
 * Page side of playback: adds media.js to YouTube pages and receives its reports.
 * The bridge is a WebMessageListener limited to YouTube origins; very old WebViews without
 * it get a JavascriptInterface instead.
 */
class MediaFeature(private val hub: MediaHub) : WebFeature {

    override val id: String = "media"

    override fun scriptModules(): List<String> = listOf("media.js")

    override fun scriptGlobals(): Map<String, String> =
        mapOf(
            "MEDIA_CONFIG" to JSONObject()
                .put("background", hub.settings.background)
                .put("mini", hub.settings.miniPlayer)
                .toString()
        )

    override fun onWebViewCreated(webView: WebView) {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            WebViewCompat.addWebMessageListener(webView, "ytobMedia", ScriptInjector.ORIGINS) { view, message, _, isMainFrame, _ ->
                val data = message.data
                if (isMainFrame && data != null) hub.onPageMessage(view, data)
            }
        } else {
            webView.addJavascriptInterface(JsBridge(webView, hub), "YtobMediaJs")
        }
        // Keep the page's renderer at high priority while the app is in the background, so the
        // system does not kill it in the middle of a video.
        webView.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false)
    }

    private class JsBridge(webView: WebView, private val hub: MediaHub) {
        private val view = WeakReference(webView)
        private val main = Handler(Looper.getMainLooper())

        @JavascriptInterface
        fun post(json: String) {
            main.post { view.get()?.let { hub.onPageMessage(it, json) } }
        }
    }
}
