package com.ytob.app.adblock

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import androidx.webkit.ServiceWorkerClientCompat
import androidx.webkit.ServiceWorkerControllerCompat
import androidx.webkit.WebViewFeature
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
    }
}
