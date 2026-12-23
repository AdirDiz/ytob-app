package com.ytob.app.web

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import com.ytob.app.R
import com.ytob.app.feature.FeatureRegistry
import java.net.URISyntaxException

/**
 * Keeps YouTube and Google sign-in inside the WebView, hands every other link to the system,
 * and forwards page events to the registered features.
 */
class YtWebViewClient(
    private val context: Context,
    private val features: FeatureRegistry,
    private val onRenderProcessGone: (WebView, Boolean) -> Unit,
    private val onUrlChanged: (WebView, String) -> Unit,
    private val watch: PageWatch,
) : WebViewClient() {

    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
        val uri = request.url
        // Iframes (players, ads, Google helpers) navigate on their own; never pull them out of the page.
        if (!request.isForMainFrame && !uri.scheme.equals("intent", ignoreCase = true)) return false
        val scheme = uri.scheme?.lowercase()

        UrlPolicy.fromYouTubeScheme(uri)?.let {
            view.loadUrl(it)
            return true
        }

        // A link out of YouTube: straight to the browser, without YouTube's page in between.
        UrlPolicy.redirectTarget(uri)?.let { target ->
            if (UrlPolicy.isInApp(target)) view.loadUrl(target.toString()) else openExternally(target)
            return true
        }

        return when {
            UrlPolicy.isInApp(uri) -> false
            scheme == "intent" -> {
                handleIntentUrl(view, uri.toString())
                true
            }
            scheme == "about" || scheme == "javascript" || scheme == "blob" || scheme == "data" -> false
            else -> {
                openExternally(uri)
                true
            }
        }
    }

    override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
        super.onPageStarted(view, url, favicon)
        watch.onPageStarted(view, url)
        features.onPageStarted(view, url)
    }

    override fun onPageCommitVisible(view: WebView, url: String) {
        super.onPageCommitVisible(view, url)
        watch.onPageCommitted(view)
    }

    override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
        super.onReceivedError(view, request, error)
        if (request.isForMainFrame) {
            watch.onError(
                view, request.url.toString(), "${error.errorCode} ${error.description}",
                canRepeat = request.method.equals("GET", ignoreCase = true),
            )
        }
    }

    override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
        super.onReceivedHttpError(view, request, response)
        if (request.isForMainFrame) watch.onHttpError(view, response.statusCode)
    }

    override fun onPageFinished(view: WebView, url: String) {
        super.onPageFinished(view, url)
        CookieManager.getInstance().flush()
        features.onPageFinished(view, url)
    }

    /** Also called for YouTube's in-page navigations (history.pushState). */
    override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
        super.doUpdateVisitedHistory(view, url, isReload)
        watch.onUrlChanged(view, url)
        onUrlChanged(view, url)
        features.onUrlChanged(view, url)
    }

    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
        return features.interceptRequest(view, request) ?: super.shouldInterceptRequest(view, request)
    }

    override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
        // Returning true keeps the app alive; the activity rebuilds the WebView.
        onRenderProcessGone(view, detail.didCrash())
        return true
    }

    private fun handleIntentUrl(view: WebView, url: String) {
        val intent = try {
            Intent.parseUri(url, Intent.URI_INTENT_SCHEME)
        } catch (e: URISyntaxException) {
            return
        }
        val fallback = intent.getStringExtra("browser_fallback_url")
        if (fallback != null && UrlPolicy.isInApp(Uri.parse(fallback))) {
            view.loadUrl(fallback)
            return
        }
        intent.addCategory(Intent.CATEGORY_BROWSABLE)
        intent.component = null
        intent.selector = null
        try {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: ActivityNotFoundException) {
            if (fallback != null) openExternally(Uri.parse(fallback)) else showNoApp()
        }
    }

    private fun openExternally(uri: Uri) {
        val intent = Intent(Intent.ACTION_VIEW, uri)
            .addCategory(Intent.CATEGORY_BROWSABLE)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            showNoApp()
        }
    }

    private fun showNoApp() {
        Toast.makeText(context, R.string.no_app_for_link, Toast.LENGTH_SHORT).show()
    }
}
