package com.ytob.app.web

import android.net.Uri
import android.view.View
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebView

/**
 * Handles HTML5 fullscreen video and file pickers. The activity owns the actual UI changes
 * (landscape, hidden system bars), this class only forwards the events.
 */
class YtChromeClient(
    private val host: Host,
) : WebChromeClient() {

    interface Host {
        fun enterFullscreen(view: View, callback: CustomViewCallback)
        fun exitFullscreen()
        fun openFileChooser(callback: ValueCallback<Array<Uri>>, params: FileChooserParams): Boolean
    }

    override fun onShowCustomView(view: View, callback: CustomViewCallback) {
        host.enterFullscreen(view, callback)
    }

    override fun onHideCustomView() {
        host.exitFullscreen()
    }

    override fun onShowFileChooser(
        webView: WebView,
        filePathCallback: ValueCallback<Array<Uri>>,
        fileChooserParams: FileChooserParams,
    ): Boolean = host.openFileChooser(filePathCallback, fileChooserParams)
}
