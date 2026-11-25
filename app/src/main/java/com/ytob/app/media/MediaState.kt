package com.ytob.app.media

import android.os.SystemClock
import org.json.JSONObject

/** What the page reports about its current video (see assets/inject/media.js). */
data class MediaState(
    val hasMedia: Boolean,
    /** "watch" (also live), "shorts" or "" for other pages. */
    val kind: String,
    val playing: Boolean,
    val positionMs: Long,
    val durationMs: Long,
    val rate: Float,
    val width: Int,
    val height: Int,
    val title: String,
    val artist: String,
    val artworkUrl: String,
    val ad: Boolean,
    val canNext: Boolean,
    val canPrev: Boolean,
    val url: String,
    /** SystemClock.elapsedRealtime() when the position was reported. */
    val reportedAt: Long,
) {
    val isWatchPage: Boolean get() = kind == "watch"

    /** Shorts: the app's rewind/forward buttons switch to the previous/next Short instead. */
    val isShorts: Boolean get() = kind == "shorts"

    companion object {
        val EMPTY = MediaState(
            hasMedia = false, kind = "", playing = false, positionMs = 0, durationMs = 0, rate = 1f,
            width = 0, height = 0, title = "", artist = "", artworkUrl = "", ad = false,
            canNext = false, canPrev = false, url = "", reportedAt = 0,
        )

        fun parse(json: String): MediaState? = try {
            val o = JSONObject(json)
            if (o.optString("type") != "state") {
                null
            } else {
                MediaState(
                    hasMedia = o.optBoolean("has"),
                    kind = o.optString("kind"),
                    playing = o.optBoolean("playing"),
                    positionMs = o.optLong("position").coerceAtLeast(0),
                    durationMs = o.optLong("duration").coerceAtLeast(0),
                    rate = o.optDouble("rate", 1.0).toFloat().takeIf { it > 0f } ?: 1f,
                    width = o.optInt("width"),
                    height = o.optInt("height"),
                    title = o.optString("title").take(300),
                    artist = o.optString("artist").take(200),
                    artworkUrl = o.optString("artwork").takeIf { it.startsWith("https://") }.orEmpty(),
                    ad = o.optBoolean("ad"),
                    canNext = o.optBoolean("next"),
                    canPrev = o.optBoolean("prev"),
                    url = o.optString("url"),
                    reportedAt = SystemClock.elapsedRealtime(),
                )
            }
        } catch (e: Exception) {
            null
        }
    }
}
