package com.ytob.app.media

import android.webkit.WebView

/** Calls into the page API of assets/inject/media.js (window.__ytobMedia). */
object MediaJs {

    fun command(webView: WebView, name: String, arg: Long = 0) =
        call(webView, "command('$name',$arg)")

    /** [busy] is one of the constants of [OtherAudio], empty when nobody else uses the sound. */
    fun resumeAnswer(webView: WebView, busy: String) = call(webView, "resumeAnswer('$busy')")

    fun setBackground(webView: WebView, on: Boolean) = call(webView, "setBackground($on)")

    fun setForeground(webView: WebView, foreground: Boolean) = call(webView, "setForeground($foreground)")

    fun setMini(webView: WebView, on: Boolean) = call(webView, "setMini($on)")

    fun fill(webView: WebView, on: Boolean) = call(webView, "fill($on)")

    fun refresh(webView: WebView) = call(webView, "refresh()")

    /** [expression] is always built from constants and numbers above, never from page data. */
    private fun call(webView: WebView, expression: String) {
        webView.evaluateJavascript("window.__ytobMedia&&window.__ytobMedia.$expression", null)
    }
}
