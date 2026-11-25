package com.ytob.app.feature

import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import com.ytob.app.adblock.AdBlockFeature

/**
 * Holds the active [WebFeature]s. Each stage adds its features in [createDefault].
 */
class FeatureRegistry(val features: List<WebFeature>) {

    inline fun <reified T : WebFeature> find(): T? = features.filterIsInstance<T>().firstOrNull()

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
        fun createDefault(adBlock: AdBlockFeature): FeatureRegistry = FeatureRegistry(listOf(adBlock))
    }
}
