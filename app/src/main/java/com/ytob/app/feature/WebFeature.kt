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

    /** Called once after the WebView is configured, before the first page loads. */
    fun onWebViewCreated(webView: WebView) {}

    fun onPageStarted(webView: WebView, url: String) {}

    fun onPageFinished(webView: WebView, url: String) {}

    /** Return a response to replace (or block) a request, or null to let it through. */
    fun interceptRequest(webView: WebView, request: WebResourceRequest): WebResourceResponse? = null
}
