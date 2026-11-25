package com.ytob.app.web

import android.annotation.SuppressLint
import android.content.Context
import android.view.View
import android.webkit.WebView

/**
 * WebView that can keep telling its page "you are on screen" after the app goes to the
 * background, the screen locks, or the window turns into PiP.
 *
 * When its window is hidden, WebView marks the page hidden inside Chromium itself. Then
 * YouTube pauses the video within a second, and a JavaScript spoof of document.hidden is
 * not enough: the real state also reaches the page through other paths (fresh iframes,
 * the player's own checks). While [keepVisible] says so, a hidden window is reported to
 * Chromium as visible, so the page never learns that it went to the background.
 */
@SuppressLint("ViewConstructor")
class YtWebView(
    context: Context,
    private val keepVisible: (YtWebView) -> Boolean,
) : WebView(context) {

    /** The window's real visibility, so it can be re-applied once [keepVisible] changes. */
    private var windowVisibility = View.VISIBLE

    override fun onWindowVisibilityChanged(visibility: Int) {
        windowVisibility = visibility
        super.onWindowVisibilityChanged(effective(visibility))
    }

    /** Call when the answer of [keepVisible] may have changed (setting or video state). */
    fun refreshVisibility() {
        super.onWindowVisibilityChanged(effective(windowVisibility))
    }

    private fun effective(visibility: Int): Int =
        if (visibility != View.VISIBLE && keepVisible(this)) View.VISIBLE else visibility
}
