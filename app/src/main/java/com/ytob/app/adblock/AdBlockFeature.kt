package com.ytob.app.adblock

import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import com.ytob.app.feature.WebFeature

/**
 * Connects the ad blocker to a WebView: page scripts at document start (data pruning,
 * fallback skipper, cosmetic CSS) and network filtering of ad and tracking requests.
 */
class AdBlockFeature(
    private val adBlocker: AdBlocker,
) : WebFeature {

    override val id: String = "adblock"

    override fun scriptModules(): List<String> = if (adBlocker.enabled) MODULES else emptyList()

    override fun scriptGlobals(): Map<String, String> = mapOf("RULES" to adBlocker.rules.json)

    override fun interceptRequest(webView: WebView, request: WebResourceRequest): WebResourceResponse? =
        adBlocker.intercept(request)

    private companion object {
        /** Order matters: pruning must be in place before YouTube's own scripts run. */
        val MODULES = listOf("adblock.js", "skipper.js", "cosmetic.js")
    }
}
