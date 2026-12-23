package com.ytob.app.media

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.webkit.WebView
import androidx.core.content.ContextCompat
import com.ytob.app.R
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * App-wide playback state. One WebView at a time is the media "source": its page reports
 * the current video here, and every control (notification, lock screen, headset buttons,
 * PiP buttons) is sent back to it as a command.
 *
 * Owns the [MediaSession] (lock screen and headset), starts and stops [PlaybackService]
 * (the notification that keeps the app alive in the background), and pauses when
 * headphones are unplugged.
 */
class MediaHub(context: Context) {

    private val appContext = context.applicationContext
    val settings = PlaybackSettings(appContext)
    private val main = Handler(Looper.getMainLooper())
    private val listeners = mutableListOf<() -> Unit>()
    private val artworkExecutor = Executors.newSingleThreadExecutor()

    var state: MediaState = MediaState.EMPTY
        private set

    private var source: WebView? = null

    /** Artwork of the current video, once downloaded. */
    var artwork: Bitmap? = null
        private set
    private var artworkUrl = ""
    private var metadataKey = ""

    /** "Close" in the notification: no notification again until the video is paused and played. */
    private var serviceSuppressed = false

    val session: MediaSession = MediaSession(appContext, "Ytob").apply {
        setCallback(object : MediaSession.Callback() {
            override fun onPlay() {
                log("media session: play")
                command("play")
            }
            override fun onPause() {
                log("media session: pause")
                command("pause")
            }
            override fun onStop() {
                log("media session: stop")
                command("pause")
            }
            override fun onSkipToNext() = command("next")
            override fun onSkipToPrevious() = command("prev")
            override fun onFastForward() = command("seekBy", SEEK_STEP_MS)
            override fun onRewind() = command("seekBy", -SEEK_STEP_MS)
            override fun onSeekTo(pos: Long) = command("seekTo", pos)
            override fun onCustomAction(action: String, extras: android.os.Bundle?) {
                when (action) {
                    CUSTOM_REWIND -> command("seekBy", -SEEK_STEP_MS)
                    CUSTOM_FORWARD -> command("seekBy", SEEK_STEP_MS)
                }
            }
        })
    }

    private var noisyRegistered = false
    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                log("headphones unplugged")
                command("pause")
            }
        }
    }

    private val logLines = ArrayDeque<String>()
    private val logTime = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)
    private val logFile = LogFile(java.io.File(appContext.noBackupFilesDir, "log"))
    private val logExecutor = Executors.newSingleThreadExecutor()

    init {
        // Lines of earlier runs, before the ones of this run.
        logExecutor.execute {
            val earlier = logFile.lastLines(MAX_LOG_LINES)
            main.post {
                logLines.addAll(0, earlier)
                while (logLines.size > MAX_LOG_LINES) logLines.removeFirst()
            }
        }
    }

    /** Diagnostic log of playback (page events, app lifecycle, commands), newest last. */
    fun log(text: String) {
        val line = synchronized(logTime) { logTime.format(Date()) } + "  " + text
        logExecutor.execute { logFile.append(line) }
        main.post {
            logLines.addLast(line)
            while (logLines.size > MAX_LOG_LINES) logLines.removeFirst()
        }
    }

    fun logText(): String = logLines.joinToString("\n")

    fun clearLog() {
        logLines.clear()
        logExecutor.execute { logFile.clear() }
    }

    /** The app is about to end with an error: written at once, on the calling thread. */
    fun logCrash(error: Throwable) {
        val where = error.stackTrace.take(6).joinToString(" < ") { "${it.className.substringAfterLast('.')}.${it.methodName}:${it.lineNumber}" }
        val time = synchronized(logTime) { logTime.format(Date()) }
        logFile.append("$time  app: crashed: ${error.toString().replace('\n', ' ').take(300)} at $where")
    }

    /**
     * The page of the playing video wants to open another page ([String], a YouTube URL that
     * is not a video). Set by the activity, which moves the video into the mini player.
     */
    var onLeaveVideo: ((WebView, String) -> Unit)? = null

    /** Set by the activity: a command is coming, a sleeping page must wake up first. */
    var onWakePage: (() -> Unit)? = null

    fun addListener(listener: () -> Unit) {
        listeners += listener
    }

    fun removeListener(listener: () -> Unit) {
        listeners -= listener
    }

    /** Makes [webView] the media source (null: none). Its page is asked to report at once. */
    fun attach(webView: WebView?) {
        if (source === webView) return
        source = webView
        state = MediaState.EMPTY
        publish()
        webView?.let { MediaJs.refresh(it) }
    }

    fun isSource(webView: WebView?): Boolean = webView != null && source === webView

    /** A message from media.js in [view]'s top page. Must be called on the main thread. */
    fun onPageMessage(view: WebView, json: String) {
        if (json.startsWith("{\"type\":\"log\"")) {
            val text = try {
                org.json.JSONObject(json).optString("msg")
            } catch (e: Exception) {
                return
            }
            log((if (view === source) "page: " else "other page: ") + text)
            return
        }
        if (view !== source) return
        if (json.startsWith("{\"type\":\"resumeCheck\"")) {
            MediaJs.resumeAnswer(view, OtherAudio.user(appContext))
            return
        }
        if (json.startsWith("{\"type\":\"navigate\"")) {
            val url = try {
                org.json.JSONObject(json).optString("url")
            } catch (e: Exception) {
                return
            }
            if (url.startsWith("https://")) onLeaveVideo?.invoke(view, url)
            return
        }
        val next = MediaState.parse(json) ?: return
        if (next.playing != state.playing || next.hasMedia != state.hasMedia) {
            log("state: " + (if (!next.hasMedia) "no video" else if (next.playing) "playing" else "paused"))
        }
        state = next
        if (!next.playing) serviceSuppressed = false
        publish()
    }

    fun command(name: String, arg: Long = 0) {
        log("app command: $name")
        val view = source ?: return
        if (name != "pause") onWakePage?.invoke()
        MediaJs.command(view, name, arg)
    }

    fun handleAction(action: String) {
        log("button: " + action.substringAfterLast('.'))
        when (action) {
            MediaActions.PLAY -> command("play")
            MediaActions.PAUSE -> command("pause")
            MediaActions.REWIND -> command("seekBy", -SEEK_STEP_MS)
            MediaActions.FORWARD -> command("seekBy", SEEK_STEP_MS)
            MediaActions.NEXT -> command("next")
            MediaActions.PREVIOUS -> command("prev")
            MediaActions.CLOSE -> {
                command("pause")
                serviceSuppressed = state.playing
                stopService()
            }
        }
    }

    /** A switch in the menu changed. */
    fun onSettingsChanged() = publish()

    private fun publish() {
        val s = state
        if (!s.hasMedia) {
            if (session.isActive) session.isActive = false
            setNoisyReceiver(false)
            stopService()
            notifyListeners()
            return
        }
        updateMetadata(s)
        session.setPlaybackState(playbackState(s))
        if (!session.isActive) session.isActive = true
        setNoisyReceiver(s.playing)

        if (!settings.background) {
            stopService()
        } else if (s.playing && !serviceSuppressed && !PlaybackService.running) {
            startService()
        }
        notifyListeners()
    }

    private fun notifyListeners() {
        listeners.toList().forEach { it() }
    }

    private fun playbackState(s: MediaState): PlaybackState {
        var actions = PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or
            PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_STOP or
            PlaybackState.ACTION_FAST_FORWARD or PlaybackState.ACTION_REWIND
        if (s.durationMs > 0) actions = actions or PlaybackState.ACTION_SEEK_TO
        if (s.canNext) actions = actions or PlaybackState.ACTION_SKIP_TO_NEXT
        if (s.canPrev) actions = actions or PlaybackState.ACTION_SKIP_TO_PREVIOUS
        return PlaybackState.Builder()
            .setActions(actions)
            .setState(
                if (s.playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED,
                s.positionMs,
                if (s.playing) s.rate else 0f,
                s.reportedAt,
            )
            .addCustomAction(
                if (s.isShorts) {
                    PlaybackState.CustomAction.Builder(
                        CUSTOM_REWIND, appContext.getString(R.string.media_previous), R.drawable.ic_media_previous,
                    ).build()
                } else {
                    PlaybackState.CustomAction.Builder(
                        CUSTOM_REWIND, appContext.getString(R.string.media_rewind), R.drawable.ic_media_rewind,
                    ).build()
                }
            )
            .addCustomAction(
                if (s.isShorts) {
                    PlaybackState.CustomAction.Builder(
                        CUSTOM_FORWARD, appContext.getString(R.string.media_next), R.drawable.ic_media_next,
                    ).build()
                } else {
                    PlaybackState.CustomAction.Builder(
                        CUSTOM_FORWARD, appContext.getString(R.string.media_forward), R.drawable.ic_media_forward,
                    ).build()
                }
            )
            .build()
    }

    private fun updateMetadata(s: MediaState) {
        if (s.artworkUrl != artworkUrl) {
            artworkUrl = s.artworkUrl
            artwork = null
            if (s.artworkUrl.isNotEmpty()) loadArtwork(s.artworkUrl)
        }
        val title = s.title.ifEmpty { appContext.getString(R.string.app_name) }
        val key = listOf(title, s.artist, s.durationMs, artworkUrl, artwork != null).joinToString("|")
        if (key == metadataKey) return
        metadataKey = key
        val builder = MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, title)
            .putString(MediaMetadata.METADATA_KEY_ARTIST, s.artist)
            .putString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE, title)
            .putString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE, s.artist)
        if (s.durationMs > 0) builder.putLong(MediaMetadata.METADATA_KEY_DURATION, s.durationMs)
        artwork?.let { builder.putBitmap(MediaMetadata.METADATA_KEY_ART, it) }
        session.setMetadata(builder.build())
    }

    private fun loadArtwork(url: String) {
        artworkExecutor.execute {
            val bitmap = try {
                downloadBitmap(url)
            } catch (e: Exception) {
                Log.w(TAG, "artwork download failed", e)
                null
            }
            main.post {
                if (bitmap != null && url == artworkUrl) {
                    artwork = bitmap
                    publish()
                }
            }
        }
    }

    private fun downloadBitmap(url: String): Bitmap? {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 8000
        connection.readTimeout = 8000
        return try {
            if (connection.responseCode != 200) return null
            val bytes = connection.inputStream.use { it.readBytes() }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= MAX_ARTWORK_PX) sample *= 2
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
        } finally {
            connection.disconnect()
        }
    }

    private fun setNoisyReceiver(on: Boolean) {
        if (on == noisyRegistered) return
        if (on) {
            ContextCompat.registerReceiver(
                appContext, noisyReceiver,
                IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
        } else {
            try {
                appContext.unregisterReceiver(noisyReceiver)
            } catch (e: IllegalArgumentException) {
                // was not registered
            }
        }
        noisyRegistered = on
    }

    private fun startService() {
        try {
            ContextCompat.startForegroundService(appContext, Intent(appContext, PlaybackService::class.java))
        } catch (e: Exception) {
            // Android refuses to start it while the app is in the background; the next
            // play from the app's own screen starts it.
            Log.w(TAG, "cannot start playback service", e)
            log("cannot start notification service: ${e.javaClass.simpleName}")
        }
    }

    private fun stopService() {
        if (PlaybackService.running) {
            appContext.stopService(Intent(appContext, PlaybackService::class.java))
        }
    }

    companion object {
        private const val TAG = "MediaHub"
        const val SEEK_STEP_MS = 10_000L
        private const val MAX_ARTWORK_PX = 512
        private const val MAX_LOG_LINES = 1000
        private const val CUSTOM_REWIND = "ytob.rewind"
        private const val CUSTOM_FORWARD = "ytob.forward"
    }
}
