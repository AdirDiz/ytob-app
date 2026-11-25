package com.ytob.app.feature

import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView

/**
 * Holds the active [WebFeature]s. Stage 1 ships plain YouTube, so the list starts empty;
 * later stages add their features in [createDefault].
 */
class FeatureRegistry(private val features: List<WebFeature>) {

    fun onWebViewCreated(webView: WebView) = features.forEach { it.onWebViewCreated(webView) }

    fun onPageStarted(webView: WebView, url: String) = features.forEach { it.onPageStarted(webView, url) }

    fun onPageFinished(webView: WebView, url: String) = features.forEach { it.onPageFinished(webView, url) }

    fun interceptRequest(webView: WebView, request: WebResourceRequest): WebResourceResponse? {
        for (feature in features) {
            feature.interceptRequest(webView, request)?.let { return it }
        }
        return null
    }

    companion object {
        fun createDefault(): FeatureRegistry = FeatureRegistry(emptyList())
    }
}
