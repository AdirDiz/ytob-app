package com.ytob.app.style

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.WebView
import com.ytob.app.feature.WebFeature
import org.json.JSONObject
import java.util.concurrent.Executors

/**
 * Stage 5: the look of YouTube pages.
 *
 * Page side (assets/inject/): layout.js holds every selector and size, style.js applies the
 * compact bottom sheets, hides Shorts and clutter, and adds the user's user.css; comments.js makes
 * the icons under comments work and gifs.js shows GIFs in comments. The switches
 * reach open pages at once through window.__ytobStyle.setConfig (no reload).
 *
 * The user's user.js runs as its own document-start script ([separateScripts]), so a mistake in
 * it can never stop ad blocking or the other modules. It takes effect on the next page load.
 */
class StyleFeature(
    context: Context,
    val settings: StyleSettings,
    private val log: (String) -> Unit,
) : WebFeature {

    override val id: String = "style"

    private val files = UserFiles(context.applicationContext)
    private val executor = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    @Volatile
    var userCss: UserFiles.Loaded = files.load(UserFiles.Kind.CSS)
        private set

    @Volatile
    var userJs: UserFiles.Loaded = files.load(UserFiles.Kind.JS)
        private set

    override fun scriptModules(): List<String> = MODULES

    override fun scriptGlobals(): Map<String, String> = mapOf("STYLE_CONFIG" to configJson())

    override fun separateScripts(): List<String> {
        if (!settings.userFiles) return emptyList()
        val code = userJs.text
        if (!hasCode(code)) return emptyList()
        return listOf(USER_JS_HELPERS + "try {\n" + code + "\n} catch (e) { ytob.log('ошибка: ' + (e && e.message || e)); }")
    }

    /** True when user.js has more than comments and blank lines. */
    val userJsActive: Boolean
        get() = settings.userFiles && hasCode(userJs.text)

    /** A switch changed in the menu: tell the open pages at once. */
    fun applySettings(webViews: List<WebView>) {
        val config = configJson()
        webViews.forEach {
            it.evaluateJavascript("window.__ytobStyle&&window.__ytobStyle.setConfig($config)", null)
        }
    }

    /**
     * Downloads user.css and user.js next to the rules ([rulesSources]); [callback] runs on the
     * main thread.
     */
    fun update(rulesSources: List<String>, callback: (UserFiles.UpdateResult) -> Unit) {
        executor.execute {
            val result = try {
                files.download(rulesSources)
            } catch (e: Exception) {
                UserFiles.UpdateResult(emptySet(), emptySet(), e.message ?: e.javaClass.simpleName)
            }
            val css = files.load(UserFiles.Kind.CSS)
            val js = files.load(UserFiles.Kind.JS)
            main.post {
                userCss = css
                userJs = js
                if (result.error == null) settings.lastCheckAt = System.currentTimeMillis()
                log(
                    "style: user files checked, changed=" + result.changed.joinToString { it.fileName }.ifEmpty { "none" } +
                        (result.error?.let { ", error: $it" } ?: "")
                )
                callback(result)
            }
        }
    }

    /** Where user.css / user.js are downloaded from, for the help text in the menu. */
    fun fileUrl(rulesSource: String, kind: UserFiles.Kind): String? = files.siblingUrl(rulesSource, kind)

    private fun configJson(): String = JSONObject()
        .put("compact", settings.compact)
        .put("comments", settings.comments)
        .put("hideShorts", settings.hideShorts)
        .put("hideClutter", settings.hideClutter)
        .put("userCss", if (settings.userFiles) userCss.text else "")
        .toString()

    companion object {
        /** Order matters: layout.js (selectors) is used by the others. */
        private val MODULES = listOf("layout.js", "style.js", "comments.js", "gifs.js")

        /** Removes line and block comments roughly; enough to tell an empty template from code. */
        fun hasCode(code: String): Boolean {
            val noBlock = Regex("/\\*[\\s\\S]*?\\*/").replace(code, "")
            return noBlock.lines().any { line ->
                val t = line.trim()
                t.isNotEmpty() && !t.startsWith("//")
            }
        }

        /**
         * Helpers every user.js gets as `ytob`:
         *  ytob.ready(fn)    – fn runs once the page's HTML is there,
         *  ytob.onPage(fn)   – fn runs on every page, also on YouTube's in-page navigations,
         *  ytob.addStyle(css)– adds a <style>,
         *  ytob.log(text)    – a line in the app's playback log ("user.js: ...").
         * Runtime errors in the user's code are caught and written to the log.
         */
        private val USER_JS_HELPERS = """
var ytob = (function () {
  function log(msg) {
    try {
      if (typeof ytobExtras !== 'undefined' && ytobExtras && ytobExtras.postMessage) {
        ytobExtras.postMessage(JSON.stringify({ type: 'log', msg: 'user.js: ' + String(msg).slice(0, 300) }));
      }
    } catch (e) { /* no bridge */ }
  }
  function run(fn) {
    try { fn(); } catch (e) { log('ошибка: ' + (e && e.message || e)); }
  }
  function ready(fn) {
    if (document.readyState === 'loading') {
      document.addEventListener('DOMContentLoaded', function () { run(fn); }, { once: true });
    } else {
      run(fn);
    }
  }
  var pageFns = [];
  var last = '';
  var started = false;
  function fire() {
    if (!started || location.href === last) return;
    last = location.href;
    pageFns.forEach(run);
  }
  ['yt-navigate-finish', 'state-navigateend', 'popstate'].forEach(function (type) {
    window.addEventListener(type, function () { setTimeout(fire, 0); }, true);
  });
  setInterval(fire, 1000);
  ready(function () { started = true; fire(); });
  function onPage(fn) {
    pageFns.push(fn);
    if (started && last === location.href) run(fn);
  }
  function addStyle(css) {
    var s = document.createElement('style');
    s.setAttribute('data-ytob', 'user-js');
    s.textContent = String(css);
    function put() {
      var parent = document.head || document.documentElement;
      if (parent) parent.appendChild(s);
      else document.addEventListener('DOMContentLoaded', put, { once: true });
    }
    put();
    return s;
  }
  return { log: log, ready: ready, onPage: onPage, addStyle: addStyle };
})();
""".trimStart()
    }
}
