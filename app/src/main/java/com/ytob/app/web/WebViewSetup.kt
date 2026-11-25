package com.ytob.app.web

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.webkit.UserAgentMetadata
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature

/** All WebView settings in one place, so YouTube behaves like it does in mobile Chrome. */
object WebViewSetup {

    @SuppressLint("SetJavaScriptEnabled")
    fun configure(webView: WebView) {
        val settings = webView.settings
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.cacheMode = WebSettings.LOAD_DEFAULT
        settings.mediaPlaybackRequiresUserGesture = false
        settings.loadWithOverviewMode = true
        settings.useWideViewPort = true
        settings.builtInZoomControls = false
        settings.displayZoomControls = false
        settings.setSupportZoom(false)
        settings.setSupportMultipleWindows(false)
        settings.javaScriptCanOpenWindowsAutomatically = false
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        settings.userAgentString = UserAgents.chromeLike(WebSettings.getDefaultUserAgent(webView.context))

        hideWebViewFromGoogle(settings)

        webView.setLayerType(WebView.LAYER_TYPE_HARDWARE, null)
        webView.isVerticalScrollBarEnabled = false
        webView.isHorizontalScrollBarEnabled = false

        val cookies = CookieManager.getInstance()
        cookies.setAcceptCookie(true)
        cookies.setAcceptThirdPartyCookies(webView, true)
    }

    /**
     * Besides the User-Agent, WebView announces itself through the X-Requested-With header
     * (it carries the app's package name) and the "Android WebView" brand in the Sec-CH-UA
     * client hints. Both are switched off where the installed WebView supports it.
     */
    private fun hideWebViewFromGoogle(settings: WebSettings) {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.REQUESTED_WITH_HEADER_ALLOW_LIST)) {
            WebSettingsCompat.setRequestedWithHeaderOriginAllowList(settings, emptySet())
        }
        if (WebViewFeature.isFeatureSupported(WebViewFeature.USER_AGENT_METADATA)) {
            val current = WebSettingsCompat.getUserAgentMetadata(settings)
            val brands = current.brandVersionList.map { brand ->
                if (brand.brand.contains("WebView", ignoreCase = true)) {
                    UserAgentMetadata.BrandVersion.Builder()
                        .setBrand("Google Chrome")
                        .setMajorVersion(brand.majorVersion)
                        .setFullVersion(brand.fullVersion)
                        .build()
                } else {
                    brand
                }
            }
            val updated = UserAgentMetadata.Builder(current)
                .setBrandVersionList(brands)
                .build()
            WebSettingsCompat.setUserAgentMetadata(settings, updated)
        }
    }
}
