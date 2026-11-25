package com.ytob.app.adblock

import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import com.ytob.app.feature.WebFeature
import com.ytob.app.inject.ScriptInjector

/**
 * Connects the ad blocker to a WebView: page scripts at document start (data pruning,
 * fallback skipper, cosmetic CSS) and network filtering of ad and tracking requests.
 */
class AdBlockFeature(
    private val adBlocker: AdBlocker,
    private val injector: ScriptInjector,
) : WebFeature {

    override val id: String = "adblock"

    override fun onWebViewCreated(webView: WebView) {
        apply(webView)
    }

    /** Re-registers the scripts with the current rules and switch. Reload the page afterwards. */
    fun apply(webView: WebView) {
        val modules = if (adBlocker.enabled) MODULES else emptyList()
        injector.install(webView, modules, adBlocker.rules.json)
    }

    override fun onPageStarted(webView: WebView, url: String) {
        injector.onPageStarted(webView, url)
    }

    override fun interceptRequest(webView: WebView, request: WebResourceRequest): WebResourceResponse? =
        adBlocker.intercept(request)

    private companion object {
        /** Order matters: pruning must be in place before YouTube's own scripts run. */
        val MODULES = listOf("adblock.js", "skipper.js", "cosmetic.js")
    }
}
