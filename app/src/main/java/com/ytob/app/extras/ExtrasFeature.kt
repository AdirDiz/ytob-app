package com.ytob.app.extras

import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.webkit.JavascriptInterface
import android.webkit.WebView
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.ytob.app.feature.WebFeature
import com.ytob.app.inject.ScriptInjector
import org.json.JSONArray
import org.json.JSONObject
import java.lang.ref.WeakReference
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * SponsorBlock and Return YouTube Dislike.
 *
 * Page side (assets/inject/): extras.js follows the open video (also on YouTube's in-page
 * navigations) and talks to the app, selectors.js holds the YouTube selectors,
 * sponsorblock.js skips segments and marks them on the seek bar, dislikes.js shows the count.
 *
 * The page asks for data through a WebMessageListener limited to YouTube origins; the app
 * downloads it ([ExtrasNetwork]) and hands it back with evaluateJavascript. Requests never
 * come from the page itself, so YouTube's CSP and Trusted Types cannot stop them.
 */
class ExtrasFeature(
    val settings: ExtrasSettings,
    private val log: (String) -> Unit,
) : WebFeature {

    override val id: String = "extras"

    private val main = Handler(Looper.getMainLooper())
    private val executor = Executors.newFixedThreadPool(2)

    private class Cached<T>(val value: T, val at: Long)

    // Touched on the main thread only.
    private val segmentCache = LinkedHashMap<String, Cached<List<Segment>>>()
    private val voteCache = LinkedHashMap<String, Cached<Votes>>()
    private val pendingSegments = HashMap<String, MutableList<WeakReference<WebView>>>()
    private val pendingVotes = HashMap<String, MutableList<WeakReference<WebView>>>()

    /** Segments skipped since the app started, shown in the menu. */
    val skippedCount = AtomicInteger(0)

    override fun scriptModules(): List<String> = MODULES

    override fun scriptGlobals(): Map<String, String> = mapOf("EXTRAS_CONFIG" to configJson())

    override fun onWebViewCreated(webView: WebView) {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            WebViewCompat.addWebMessageListener(webView, "ytobExtras", ScriptInjector.ORIGINS) { view, message, _, isMainFrame, _ ->
                val data = message.data
                if (isMainFrame && data != null) onPageMessage(view, data)
            }
        } else {
            webView.addJavascriptInterface(JsBridge(webView, this), "YtobExtrasJs")
        }
    }

    /** Native signal of every navigation, including YouTube's history.pushState ones. */
    override fun onUrlChanged(webView: WebView, url: String) {
        val videoId = videoIdOf(url)
        if (videoId != null) {
            // Start the downloads now; when the page asks a moment later, they are ready.
            if (settings.sponsorBlock) loadSegments(videoId, null)
            if (settings.dislikes) loadVotes(videoId, null)
        }
        call(webView, "urlChanged()")
    }

    /** A switch or the category list changed in the menu: tell the open pages at once. */
    fun applySettings(webViews: List<WebView>) {
        val config = configJson()
        webViews.forEach { call(it, "setConfig($config)") }
    }

    private fun configJson(): String = JSONObject()
        .put("sponsorBlock", settings.sponsorBlock)
        .put("marks", settings.seekBarMarks)
        .put("dislikes", settings.dislikes)
        .put("categories", JSONArray(settings.categories.map { it.apiName }))
        .toString()

    private fun onPageMessage(view: WebView, json: String) {
        val msg = try {
            JSONObject(json)
        } catch (e: Exception) {
            return
        }
        val videoId = msg.optString("id")
        when (msg.optString("type")) {
            "log" -> log("extras: " + msg.optString("msg").take(400))
            "segments" -> if (ExtrasNetwork.isVideoId(videoId)) loadSegments(videoId, view)
            "votes" -> if (ExtrasNetwork.isVideoId(videoId)) loadVotes(videoId, view)
            "skipped" -> {
                skippedCount.incrementAndGet()
                log(
                    "sponsorblock: skipped ${msg.optString("category").take(20)} " +
                        "%.1f–%.1f s".format(msg.optDouble("start", 0.0), msg.optDouble("end", 0.0))
                )
            }
        }
    }

    private fun loadSegments(videoId: String, view: WebView?) {
        val cached = segmentCache[videoId]
        if (cached != null && fresh(cached.at, SEGMENT_TTL_MS)) {
            view?.let { sendSegments(it, videoId, cached.value, null) }
            return
        }
        val waiting = pendingSegments[videoId]
        if (waiting != null) {
            view?.let { waiting += WeakReference(it) }
            return
        }
        pendingSegments[videoId] = mutableListOf<WeakReference<WebView>>().also { list ->
            view?.let { list += WeakReference(it) }
        }
        executor.execute {
            val result = runCatching { ExtrasNetwork.segments(videoId) }
            main.post {
                val views = pendingSegments.remove(videoId).orEmpty().mapNotNull { it.get() }
                result.onSuccess { segments ->
                    put(segmentCache, videoId, segments)
                    log("sponsorblock: $videoId has ${segments.size} segment(s)" +
                        if (segments.isEmpty()) "" else ": " + segments.joinToString { it.category })
                    views.forEach { sendSegments(it, videoId, segments, null) }
                }.onFailure { e ->
                    val reason = e.message ?: e.javaClass.simpleName
                    log("sponsorblock: request for $videoId failed: $reason")
                    views.forEach { sendSegments(it, videoId, emptyList(), reason) }
                }
            }
        }
    }

    private fun loadVotes(videoId: String, view: WebView?) {
        val cached = voteCache[videoId]
        if (cached != null && fresh(cached.at, VOTES_TTL_MS)) {
            view?.let { sendVotes(it, videoId, cached.value, null) }
            return
        }
        val waiting = pendingVotes[videoId]
        if (waiting != null) {
            view?.let { waiting += WeakReference(it) }
            return
        }
        pendingVotes[videoId] = mutableListOf<WeakReference<WebView>>().also { list ->
            view?.let { list += WeakReference(it) }
        }
        executor.execute {
            val result = runCatching { ExtrasNetwork.votes(videoId) }
            main.post {
                val views = pendingVotes.remove(videoId).orEmpty().mapNotNull { it.get() }
                result.onSuccess { votes ->
                    put(voteCache, videoId, votes)
                    log("dislikes: $videoId has ${votes.dislikes} dislike(s)")
                    views.forEach { sendVotes(it, videoId, votes, null) }
                }.onFailure { e ->
                    val reason = e.message ?: e.javaClass.simpleName
                    log("dislikes: request for $videoId failed: $reason")
                    views.forEach { sendVotes(it, videoId, null, reason) }
                }
            }
        }
    }

    private fun sendSegments(view: WebView, videoId: String, segments: List<Segment>, error: String?) {
        val list = JSONArray()
        segments.forEach {
            list.put(
                JSONObject()
                    .put("category", it.category)
                    .put("start", it.start)
                    .put("end", it.end)
                    .put("uuid", it.uuid)
            )
        }
        val msg = JSONObject().put("type", "segments").put("id", videoId).put("segments", list)
        if (error != null) msg.put("error", error.take(120))
        call(view, "receive($msg)")
    }

    private fun sendVotes(view: WebView, videoId: String, votes: Votes?, error: String?) {
        val msg = JSONObject().put("type", "votes").put("id", videoId)
        if (votes != null) {
            msg.put("likes", votes.likes).put("dislikes", votes.dislikes)
        } else {
            msg.put("error", (error ?: "error").take(120))
        }
        call(view, "receive($msg)")
    }

    /**
     * [expression] is a constant method call, or one whose argument is JSON built here from
     * checked values (video ids match [ExtrasNetwork.isVideoId], numbers, known categories).
     */
    private fun call(view: WebView, expression: String) {
        view.evaluateJavascript("window.__ytobExtras&&window.__ytobExtras.$expression", null)
    }

    private fun fresh(at: Long, ttl: Long) = SystemClock.elapsedRealtime() - at < ttl

    private fun <T> put(cache: LinkedHashMap<String, Cached<T>>, key: String, value: T) {
        cache.remove(key)
        cache[key] = Cached(value, SystemClock.elapsedRealtime())
        while (cache.size > MAX_CACHE) cache.remove(cache.keys.first())
    }

    private class JsBridge(webView: WebView, private val feature: ExtrasFeature) {
        private val view = WeakReference(webView)
        private val main = Handler(Looper.getMainLooper())

        @JavascriptInterface
        fun post(json: String) {
            main.post { view.get()?.let { feature.onPageMessage(it, json) } }
        }
    }

    companion object {
        /** Order matters: extras.js and selectors.js are used by the two others. */
        private val MODULES = listOf("extras.js", "selectors.js", "sponsorblock.js", "dislikes.js")
        private const val SEGMENT_TTL_MS = 30 * 60_000L
        private const val VOTES_TTL_MS = 10 * 60_000L
        private const val MAX_CACHE = 64

        /** Video id of a watch, shorts or live URL, or null. */
        fun videoIdOf(url: String): String? {
            val uri = try {
                Uri.parse(url)
            } catch (e: Exception) {
                return null
            }
            val host = uri.host?.lowercase() ?: return null
            if (host != "youtube.com" && !host.endsWith(".youtube.com")) return null
            val path = uri.path.orEmpty()
            val id = when {
                path.startsWith("/watch") -> uri.getQueryParameter("v")
                path.startsWith("/shorts/") || path.startsWith("/live/") -> path.split('/').getOrNull(2)
                else -> null
            }
            return id?.takeIf { ExtrasNetwork.isVideoId(it) }
        }
    }
}
