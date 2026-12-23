package com.ytob.app.web

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.webkit.WebView

/**
 * Watches the page of the main WebView from the moment it is asked for until something shows.
 * Without it a load that hangs or fails leaves an empty (black) screen, with nothing in the
 * log and no way out but closing the app.
 *
 * - No page after [SLOW_MS]: the panel with "retry" and "restart" shows, the load goes on.
 * - No answer at all after [STUCK_MS]: the page is asked for again, the second time in a
 *   fresh WebView. After that only the user restarts it.
 * - The load failed: retried after a few seconds and when the network comes back.
 *
 * Every step is a "load:" line in the log. Main thread only.
 */
class PageWatch(
    context: Context,
    private val log: (String) -> Unit,
    private val host: Host,
) {

    enum class Problem { SLOW, OFFLINE, FAILED, FROZEN }

    interface Host {
        fun showLoadProblem(problem: Problem)
        fun hideLoadProblem()
        fun loadAgain(url: String)
        fun restartWebView(url: String)
    }

    private enum class Phase { IDLE, WAITING, COMMITTED, FAILED }

    private val main = Handler(Looper.getMainLooper())
    private val connectivity = context.applicationContext.getSystemService(ConnectivityManager::class.java)

    private var view: WebView? = null
    private var url = ""
    private var phase = Phase.IDLE
    private var startedAt = 0L
    private var foreground = false
    private var hiddenAt = 0L

    /** Automatic restarts of a load that hangs, and automatic retries of a load that failed. */
    private var restarts = 0
    private var retries = 0
    private var canRepeat = true

    /** Grows with every load, so a late answer about an older one is ignored. */
    private var generation = 0
    private var lastReport = ""
    private var unresponsiveCount = 0

    /** The renderer process does not react to touches (WebView's own report). */
    val unresponsive: Boolean get() = unresponsiveCount > 0

    /** The page that is still loading or failed; null once a page shows. */
    val pendingUrl: String? get() = url.takeIf { phase != Phase.IDLE && it.isNotEmpty() }

    private val tick = Runnable { check() }
    private val retry = Runnable {
        if (phase == Phase.FAILED && foreground) {
            val target = url
            log("load: trying again")
            view?.let { begin(it, target, automatic = true) }
            host.loadAgain(target)
        }
    }

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            main.post {
                if (phase != Phase.FAILED || !canRepeat) return@post
                log("load: network is back")
                main.removeCallbacks(retry)
                main.postDelayed(retry, NETWORK_BACK_MS)
            }
        }
    }

    init {
        try {
            connectivity?.registerDefaultNetworkCallback(networkCallback)
        } catch (e: Exception) {
            // Without it a failed page is still retried by time and by the button.
        }
    }

    /** [target] is about to load in [webView]. [automatic]: not asked for by the user. */
    fun begin(webView: WebView, target: String, automatic: Boolean = false) {
        if (!automatic) {
            restarts = 0
            retries = 0
        }
        view = webView
        url = target
        phase = Phase.WAITING
        startedAt = SystemClock.elapsedRealtime()
        hiddenAt = startedAt
        canRepeat = true
        generation++
        lastReport = ""
        unresponsiveCount = 0
        main.removeCallbacks(retry)
        host.hideLoadProblem()
        log("load: ${shortUrl(target)}, network ${networkText()}")
        schedule(SLOW_MS)
    }

    /** The page shows. [next] is another WebView that takes the screen (the mini player opened). */
    fun stop(next: WebView? = null) {
        if (next != null) view = next
        phase = Phase.IDLE
        generation++
        restarts = 0
        retries = 0
        unresponsiveCount = 0
        main.removeCallbacks(tick)
        main.removeCallbacks(retry)
        host.hideLoadProblem()
    }

    fun destroy() {
        stop()
        view = null
        try {
            connectivity?.unregisterNetworkCallback(networkCallback)
        } catch (e: Exception) {
            // was not registered
        }
    }

    /** Timers stand still while nobody looks at the page (app hidden, PiP). */
    fun setForeground(value: Boolean) {
        if (foreground == value) return
        foreground = value
        val now = SystemClock.elapsedRealtime()
        if (!value) {
            hiddenAt = now
            main.removeCallbacks(tick)
            main.removeCallbacks(retry)
            host.hideLoadProblem()
            return
        }
        when (phase) {
            Phase.IDLE -> Unit
            Phase.FAILED -> {
                host.showLoadProblem(problemNow())
                if (canRepeat) main.postDelayed(retry, NETWORK_BACK_MS)
            }
            else -> {
                startedAt += now - hiddenAt
                schedule((SLOW_MS - (now - startedAt)).coerceAtLeast(MIN_CHECK_MS))
            }
        }
    }

    // region Events of the WebView

    fun onPageStarted(webView: WebView, startedUrl: String) {
        if (webView !== view) return
        when (phase) {
            // Chromium's own error page starts under the address that failed.
            Phase.FAILED -> if (startedUrl != url) begin(webView, startedUrl)
            Phase.WAITING, Phase.COMMITTED -> url = startedUrl
            Phase.IDLE -> begin(webView, startedUrl)
        }
    }

    /** The first content of the page is ready to be drawn. */
    fun onPageCommitted(webView: WebView) {
        if (webView !== view || phase != Phase.WAITING) return
        phase = Phase.COMMITTED
        log("load: page came after ${elapsed()} ms")
    }

    fun onUrlChanged(webView: WebView, newUrl: String) {
        if (webView !== view) return
        // "Back" from a page that failed.
        if (phase == Phase.FAILED && newUrl != url) begin(webView, newUrl)
        if (phase == Phase.COMMITTED) url = newUrl
    }

    fun onError(webView: WebView, failedUrl: String, error: String, canRepeat: Boolean) {
        if (webView !== view) return
        log("load: failed after ${elapsed()} ms: $error, ${shortUrl(failedUrl)}, network ${networkText()}")
        phase = Phase.FAILED
        url = failedUrl
        this.canRepeat = canRepeat
        generation++
        main.removeCallbacks(tick)
        main.removeCallbacks(retry)
        if (!foreground) return
        host.showLoadProblem(problemNow())
        if (canRepeat && retries < RETRY_DELAYS_MS.size) main.postDelayed(retry, RETRY_DELAYS_MS[retries++])
    }

    fun onHttpError(webView: WebView, status: Int) {
        if (webView === view) log("load: server answered $status")
    }

    /** WebView repeats this every few seconds while its process hangs. */
    fun onUnresponsive(webView: WebView) {
        unresponsiveCount++
        if (unresponsiveCount == 1) log("load: WebView process does not respond")
        if (unresponsiveCount == 2 && foreground) host.showLoadProblem(Problem.FROZEN)
    }

    fun onResponsive(webView: WebView) {
        if (unresponsiveCount == 0) return
        val shown = unresponsiveCount >= 2
        unresponsiveCount = 0
        log("load: WebView process responds again")
        if (shown && phase == Phase.IDLE) host.hideLoadProblem()
    }

    // endregion

    private fun schedule(delay: Long) {
        main.removeCallbacks(tick)
        if (foreground) main.postDelayed(tick, delay)
    }

    /** Asks the page itself what it shows: events alone do not tell an empty page from a drawn one. */
    private fun check() {
        val webView = view ?: return
        if (!foreground || (phase != Phase.WAITING && phase != Phase.COMMITTED)) return
        val asked = generation
        var answered = false
        webView.evaluateJavascript(PROBE) { result ->
            if (asked != generation || answered) return@evaluateJavascript
            answered = true
            onAnswer(result.orEmpty().trim('"'))
        }
        main.postDelayed({
            if (asked == generation && !answered && foreground) {
                answered = true
                onAnswer("")
            }
        }, ANSWER_MS)
    }

    private fun onAnswer(answer: String) {
        if (phase != Phase.WAITING && phase != Phase.COMMITTED) return
        val parts = answer.split('|')
        val text = parts.getOrNull(2)?.toIntOrNull() ?: 0
        val media = parts.getOrNull(3)?.toIntOrNull() ?: 0
        if (parts[0].isNotEmpty() && (text >= MIN_TEXT || media > 0)) {
            if (lastReport.isNotEmpty()) log("load: page shows after ${elapsed()} ms")
            stop()
            return
        }
        if (!foreground) return
        val report = when {
            phase == Phase.WAITING -> "no page yet"
            answer.isEmpty() -> "page came but does not answer"
            else -> "page is empty (${parts.getOrNull(1)}, text $text)"
        }
        if (report != lastReport) {
            lastReport = report
            log("load: $report after ${elapsed()} ms, network ${networkText()}")
        }
        if (phase == Phase.WAITING && elapsed() >= STUCK_MS && restarts < MAX_RESTARTS && hasNetwork()) {
            restarts++
            val target = url
            if (restarts == 1) {
                log("load: stuck, asking for the page again")
                view?.let { begin(it, target, automatic = true) }
                host.loadAgain(target)
            } else {
                log("load: stuck again, new WebView")
                host.restartWebView(target)
            }
            return
        }
        host.showLoadProblem(if (hasNetwork()) Problem.SLOW else Problem.OFFLINE)
        schedule(REPEAT_MS)
    }

    private fun problemNow() = if (hasNetwork()) Problem.FAILED else Problem.OFFLINE

    private fun elapsed() = SystemClock.elapsedRealtime() - startedAt

    private fun capabilities(): NetworkCapabilities? = try {
        connectivity?.let { it.getNetworkCapabilities(it.activeNetwork) }
    } catch (e: Exception) {
        null
    }

    private fun hasNetwork() = capabilities()?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true

    fun networkText(): String {
        val caps = capabilities() ?: return "none"
        val kind = when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "vpn"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "mobile"
            else -> "other"
        }
        val checked = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        return if (checked) kind else "$kind without internet"
    }

    /** Without the query: sign-in addresses carry tokens, and the log is meant to be shared. */
    private fun shortUrl(full: String): String {
        val uri = Uri.parse(full)
        return uri.host.orEmpty() + uri.path.orEmpty().take(60)
    }

    private companion object {
        const val SLOW_MS = 6_000L
        const val STUCK_MS = 15_000L
        const val REPEAT_MS = 2_000L
        const val MIN_CHECK_MS = 1_500L
        const val ANSWER_MS = 2_000L
        const val NETWORK_BACK_MS = 1_000L
        const val MAX_RESTARTS = 2
        const val MIN_TEXT = 20
        val RETRY_DELAYS_MS = longArrayOf(3_000, 10_000, 30_000)

        /** host | readyState | length of the visible text | loaded pictures and videos */
        const val PROBE = "(function(){var b=document.body,n=0;" +
            "document.querySelectorAll('img,video').forEach(function(e){if(e.naturalWidth||e.videoWidth)n++;});" +
            "return location.host+'|'+document.readyState+'|'+(b?(b.innerText||'').trim().length:0)+'|'+n;})()"
    }
}
