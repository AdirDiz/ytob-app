package com.ytob.app.inject

import android.content.Context
import android.util.Log
import android.webkit.WebView
import androidx.webkit.ScriptHandler
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import java.util.WeakHashMap

/**
 * Injects JavaScript modules from assets/inject/ into YouTube pages before any page script
 * runs (androidx.webkit addDocumentStartJavaScript). Modules are plain script bodies; they
 * share one closure with:
 *  - globals given by the features (RULES: the rules.json object, MEDIA_CONFIG...),
 *  - STEALTH: helpers from prelude.js.
 * Each module runs in its own try/catch, so one broken module never stops the others.
 *
 * Features list their module file names in [com.ytob.app.feature.WebFeature.scriptModules].
 */
class ScriptInjector(private val context: Context) {

    private val handlers = WeakHashMap<WebView, List<ScriptHandler>>()
    private val assetCache = HashMap<String, String>()

    /** Scripts used by the fallback path when document-start injection is not supported. */
    private val fallbackScripts = WeakHashMap<WebView, List<String>>()

    val isDocumentStartSupported: Boolean
        get() = WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)

    /**
     * Replaces whatever this injector registered on [webView] with [modules]. [globals] maps
     * variable names to JSON values visible to every module. An empty module list removes the
     * injection. Takes effect on the next page load.
     *
     * [separate] are complete scripts that are not ours to check (the user's own user.js).
     * Each one is registered as its own document-start script after the modules, so a syntax
     * error in it cannot stop ad blocking or anything else.
     */
    fun install(
        webView: WebView,
        modules: List<String>,
        globals: Map<String, String>,
        separate: List<String> = emptyList(),
    ) {
        handlers.remove(webView)?.forEach { it.remove() }
        fallbackScripts.remove(webView)
        val scripts = mutableListOf<String>()
        if (modules.isNotEmpty()) scripts += buildScript(modules, globals)
        separate.filter { it.isNotBlank() }.forEach { scripts += wrapSeparate(it) }
        if (scripts.isEmpty()) return
        if (isDocumentStartSupported) {
            val registered = mutableListOf<ScriptHandler>()
            try {
                scripts.forEach { registered += WebViewCompat.addDocumentStartJavaScript(webView, it, ORIGINS) }
                handlers[webView] = registered
                return
            } catch (e: Exception) {
                registered.forEach { it.remove() }
                Log.w(TAG, "document-start injection failed, using fallback", e)
            }
        }
        fallbackScripts[webView] = scripts
    }

    /** Fallback for old WebViews: inject as early as the WebView allows (page start). */
    fun onPageStarted(webView: WebView, url: String) {
        val scripts = fallbackScripts[webView] ?: return
        if (!isYouTube(url)) return
        scripts.forEach { webView.evaluateJavascript(it, null) }
    }

    /** A user script in its own scope, once per page, top frame of YouTube pages only. */
    private fun wrapSeparate(code: String): String {
        val sb = StringBuilder()
        sb.append("(function(){\n")
        sb.append("if (!/(^|\\.)youtube\\.com$/.test(location.hostname)) return;\n")
        sb.append("if (window.top !== window) return;\n")
        sb.append("var key = '__ytobUser' + ").append(code.hashCode()).append(";\n")
        sb.append("if (window[key]) return;\n")
        sb.append("try { Object.defineProperty(window, key, { value: true }); } catch (e) { return; }\n")
        sb.append(code).append("\n")
        sb.append("})();")
        return sb.toString()
    }

    private fun buildScript(modules: List<String>, globals: Map<String, String>): String {
        val sb = StringBuilder()
        sb.append("(function(){\n")
        sb.append("if (!/(^|\\.)youtube\\.com$/.test(location.hostname)) return;\n")
        sb.append("if (window.__ytobInjected) return;\n")
        sb.append("try { Object.defineProperty(window, '__ytobInjected', { value: true }); } catch (e) { return; }\n")
        // Valid JSON is also a valid JavaScript literal.
        for ((name, json) in globals) {
            sb.append("var ").append(name).append(" = ").append(json).append(";\n")
        }
        sb.append(asset(PRELUDE)).append("\n")
        for (module in modules) {
            sb.append("try {\n")
            sb.append(asset(module)).append("\n")
            sb.append("} catch (e) { console.warn('[ytob] module ").append(module).append(" failed', e); }\n")
        }
        sb.append("})();")
        return sb.toString()
    }

    private fun asset(name: String): String = assetCache.getOrPut(name) {
        context.assets.open("inject/$name").bufferedReader().use { it.readText() }
    }

    private fun isYouTube(url: String): Boolean {
        val host = android.net.Uri.parse(url).host?.lowercase() ?: return false
        return host == "youtube.com" || host.endsWith(".youtube.com")
    }

    companion object {
        private const val TAG = "ScriptInjector"
        private const val PRELUDE = "prelude.js"

        /** Pages that get the scripts and the media bridge. */
        val ORIGINS = setOf("https://*.youtube.com", "https://youtube.com")
    }
}
