package com.ytob.app.adblock

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import androidx.webkit.ServiceWorkerClientCompat
import androidx.webkit.ServiceWorkerControllerCompat
import androidx.webkit.WebViewFeature
import com.ytob.app.BuildConfig
import java.io.ByteArrayInputStream
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * App-wide state of the ad blocker: current rules, on/off switch, counter of blocked
 * requests, and the network filter shared by pages and YouTube's service worker.
 */
class AdBlocker(context: Context) {

    private val appContext = context.applicationContext
    val settings = AdBlockSettings(appContext)
    private val repository = RulesRepository(appContext, settings)
    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val listeners = mutableListOf<() -> Unit>()

    @Volatile
    var rules: AdRules
        private set

    @Volatile
    var rulesOrigin: RulesRepository.Origin
        private set

    /** Requests blocked since the app started. */
    val blockedCount = AtomicInteger(0)

    @Volatile
    var enabled: Boolean = settings.enabled
        private set

    init {
        val (loaded, origin) = try {
            repository.loadBest()
        } catch (e: Exception) {
            Log.e(TAG, "cannot read rules, using bundled", e)
            repository.loadBundled() to RulesRepository.Origin.BUNDLED
        }
        rules = loaded
        rulesOrigin = origin
    }

    fun setEnabled(value: Boolean) {
        enabled = value
        settings.enabled = value
        notifyChanged()
    }

    /** Called on the main thread whenever rules or the switch change (pages must reload). */
    fun addListener(listener: () -> Unit) {
        listeners += listener
    }

    fun removeListener(listener: () -> Unit) {
        listeners -= listener
    }

    /** Downloads fresh rules in the background; [callback] runs on the main thread. */
    fun updateRules(callback: (RulesRepository.UpdateResult) -> Unit) {
        executor.execute {
            val result = try {
                repository.download(rules)
            } catch (e: Exception) {
                RulesRepository.UpdateResult.Failed(e.message ?: e.javaClass.simpleName)
            }
            mainHandler.post {
                if (result is RulesRepository.UpdateResult.Updated) {
                    rules = result.rules
                    rulesOrigin = RulesRepository.Origin.DOWNLOADED
                    notifyChanged()
                }
                callback(result)
            }
        }
    }

    /** A newer version of the app than this one, once [checkDaily] found it. */
    var newApp: AppUpdate? = null
        private set

    private var lastAutoCheck = 0L

    /**
     * Once a day, without a word: new rules and a newer app. The open page is left alone (a
     * reload would stop the video); [onRules] registers the new rules for the next page load.
     * [onNewApp] comes once per app version. Both on the main thread.
     */
    fun checkDaily(onRules: () -> Unit, onNewApp: (AppUpdate) -> Unit) {
        val elapsed = SystemClock.elapsedRealtime()
        if (lastAutoCheck != 0L && elapsed - lastAutoCheck < RETRY_CHECK_MS) return
        val sinceDownload = System.currentTimeMillis() - settings.lastDownloadAt
        // In a new process the app version is looked up again, so the menu can offer it.
        if (lastAutoCheck != 0L && sinceDownload in 0 until DAY_MS) return
        lastAutoCheck = elapsed
        val rulesDue = sinceDownload !in 0 until DAY_MS
        executor.execute {
            val result = if (rulesDue) runCatching { repository.download(rules) }.getOrNull() else null
            val app = runCatching { AppUpdate.fetch() }.getOrNull()
            mainHandler.post {
                if (result is RulesRepository.UpdateResult.Updated && result.rules.version > rules.version) {
                    rules = result.rules
                    rulesOrigin = RulesRepository.Origin.DOWNLOADED
                    onRules()
                }
                if (app != null && app.build > BuildConfig.VERSION_CODE) {
                    newApp = app
                    if (settings.announcedBuild < app.build) {
                        settings.announcedBuild = app.build
                        onNewApp(app)
                    }
                }
            }
        }
    }

    fun sources(): List<String> = repository.sources()

    /** Returns an empty response for ad requests, or null to let the request through. */
    fun intercept(request: WebResourceRequest): WebResourceResponse? {
        if (!enabled) return null
        val uri = request.url ?: return null
        val scheme = uri.scheme?.lowercase()
        if (scheme != "https" && scheme != "http") return null
        if (!rules.shouldBlock(uri)) return null
        blockedCount.incrementAndGet()
        return emptyResponse(request)
    }

    /** YouTube's service worker makes requests the page client never sees; filter those too. */
    fun installServiceWorkerFilter() {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.SERVICE_WORKER_BASIC_USAGE) ||
            !WebViewFeature.isFeatureSupported(WebViewFeature.SERVICE_WORKER_SHOULD_INTERCEPT_REQUEST)
        ) return
        try {
            ServiceWorkerControllerCompat.getInstance().setServiceWorkerClient(
                object : ServiceWorkerClientCompat() {
                    override fun shouldInterceptRequest(request: WebResourceRequest): WebResourceResponse? =
                        intercept(request)
                }
            )
        } catch (e: Exception) {
            Log.w(TAG, "service worker filter not available", e)
        }
    }

    private fun emptyResponse(request: WebResourceRequest): WebResourceResponse {
        val origin = request.requestHeaders?.entries
            ?.firstOrNull { it.key.equals("Origin", ignoreCase = true) }?.value
            ?: "https://m.youtube.com"
        val headers = mapOf(
            "Access-Control-Allow-Origin" to origin,
            "Access-Control-Allow-Credentials" to "true",
            "Cache-Control" to "no-store",
        )
        return WebResourceResponse(
            "text/plain",
            "utf-8",
            204,
            "No Content",
            headers,
            ByteArrayInputStream(ByteArray(0)),
        )
    }

    private fun notifyChanged() {
        listeners.toList().forEach { it() }
    }

    private companion object {
        const val TAG = "AdBlocker"
        const val DAY_MS = 24 * 60 * 60_000L
        const val RETRY_CHECK_MS = 60 * 60_000L
    }
}
