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

    /** False while the WebView constructor runs (before [keepVisible] is set). */
    private var ready = false

    init {
        ready = true
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        windowVisibility = visibility
        super.onWindowVisibilityChanged(effective(visibility))
    }

    /**
     * When the activity stops, Android also hides its whole view tree; WebView reacts to that
     * too, so a hidden ancestor is reported as visible in the same cases.
     */
    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        val reported = if (changedView !== this) effective(visibility) else visibility
        super.onVisibilityChanged(changedView, reported)
    }

    /** Call when the answer of [keepVisible] may have changed (setting or video state). */
    fun refreshVisibility() {
        super.onWindowVisibilityChanged(effective(windowVisibility))
    }

    private fun effective(visibility: Int): Int =
        if (ready && visibility != View.VISIBLE && keepVisible(this)) View.VISIBLE else visibility
}
