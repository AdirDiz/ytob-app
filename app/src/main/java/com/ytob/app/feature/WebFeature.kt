package com.ytob.app.feature

import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView

/**
 * Extension point for later stages (CSS/JS injection, SponsorBlock, Return YouTube Dislike,
 * request filtering, PiP helpers). Each feature is a self-contained class registered in
 * [FeatureRegistry]; the WebView clients call these hooks for every registered feature.
 * All hooks have no-op defaults, so a feature only overrides what it needs.
 */
interface WebFeature {
    /** Stable id, used later for on/off toggles in settings. */
    val id: String

    /** Script files from assets/inject/ this feature adds to every YouTube page, in order. */
    fun scriptModules(): List<String> = emptyList()

    /** Global variables (name to JSON value) the feature's scripts read. */
    fun scriptGlobals(): Map<String, String> = emptyMap()

    /**
     * Complete scripts added to YouTube pages separately from the modules, each in its own
     * script, so an error in one does not stop the others (the user's own user.js).
     */
    fun separateScripts(): List<String> = emptyList()

    /** Called once after the WebView is configured, before the first page loads. */
    fun onWebViewCreated(webView: WebView) {}

    fun onPageStarted(webView: WebView, url: String) {}

    fun onPageFinished(webView: WebView, url: String) {}

    /** Every navigation of the top page, including YouTube's in-page ones (history.pushState). */
    fun onUrlChanged(webView: WebView, url: String) {}

    /** Return a response to replace (or block) a request, or null to let it through. */
    fun interceptRequest(webView: WebView, request: WebResourceRequest): WebResourceResponse? = null
}
