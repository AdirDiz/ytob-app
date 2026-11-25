package com.ytob.app.feature

import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import com.ytob.app.inject.ScriptInjector

/**
 * Holds the active [WebFeature]s and installs their page scripts through one
 * [ScriptInjector], so every feature's modules share a single document-start script.
 */
class FeatureRegistry(
    val features: List<WebFeature>,
    private val injector: ScriptInjector,
) {

    inline fun <reified T : WebFeature> find(): T? = features.filterIsInstance<T>().firstOrNull()

    fun onWebViewCreated(webView: WebView) {
        features.forEach { it.onWebViewCreated(webView) }
        installScripts(webView)
    }

    /** Registers the current scripts of all features. Takes effect on the next page load. */
    fun installScripts(webView: WebView) {
        val modules = features.flatMap { it.scriptModules() }
        val globals = LinkedHashMap<String, String>()
        features.forEach { globals.putAll(it.scriptGlobals()) }
        injector.install(webView, modules, globals, features.flatMap { it.separateScripts() })
    }

    fun onPageStarted(webView: WebView, url: String) {
        injector.onPageStarted(webView, url)
        features.forEach { it.onPageStarted(webView, url) }
    }

    fun onPageFinished(webView: WebView, url: String) = features.forEach { it.onPageFinished(webView, url) }

    fun onUrlChanged(webView: WebView, url: String) = features.forEach { it.onUrlChanged(webView, url) }

    fun interceptRequest(webView: WebView, request: WebResourceRequest): WebResourceResponse? {
        for (feature in features) {
            feature.interceptRequest(webView, request)?.let { return it }
        }
        return null
    }
}
