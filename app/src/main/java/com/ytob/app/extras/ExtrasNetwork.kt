package com.ytob.app.extras

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest

/** One segment to skip: [start] and [end] in seconds. */
data class Segment(val category: String, val start: Double, val end: Double, val uuid: String)

/** Votes from Return YouTube Dislike. */
data class Votes(val likes: Long, val dislikes: Long)

/**
 * Network side of SponsorBlock and Return YouTube Dislike. The requests are made by the app,
 * not by the page, so YouTube's Content Security Policy cannot block them. Blocking calls:
 * run them off the main thread.
 */
object ExtrasNetwork {

    private const val SPONSORBLOCK_API = "https://sponsor.ajay.app/api/skipSegments/"
    private const val DISLIKE_API = "https://returnyoutubedislikeapi.com/votes?videoId="
    private const val USER_AGENT = "Ytob (Android WebView app)"
    private const val TIMEOUT_MS = 8000

    private val videoIdPattern = Regex("^[A-Za-z0-9_-]{11}$")
    private val uuidPattern = Regex("^[A-Za-z0-9]{1,80}$")

    fun isVideoId(id: String?): Boolean = id != null && videoIdPattern.matches(id)

    /**
     * Segments of [videoId], all known categories. Private lookup: only the first 4 hex
     * characters of the SHA-256 of the video id are sent, the server answers with every video
     * whose hash starts with them, and the right one is picked here.
     */
    fun segments(videoId: String): List<Segment> {
        val prefix = sha256Hex(videoId).substring(0, 4)
        val categories = JSONArray(SegmentCategory.API_NAMES.toList()).toString()
        val actions = JSONArray(listOf("skip")).toString()
        val url = SPONSORBLOCK_API + prefix +
            "?categories=" + URLEncoder.encode(categories, "UTF-8") +
            "&actionTypes=" + URLEncoder.encode(actions, "UTF-8")
        val (code, body) = get(url)
        if (code == 404) return emptyList()    // no segments for any video with this prefix
        if (code != 200) throw IOException("HTTP $code")
        val videos = JSONArray(body)
        for (i in 0 until videos.length()) {
            val video = videos.optJSONObject(i) ?: continue
            if (video.optString("videoID") != videoId) continue
            return parseSegments(video.optJSONArray("segments") ?: JSONArray())
        }
        return emptyList()
    }

    private fun parseSegments(array: JSONArray): List<Segment> {
        val result = ArrayList<Segment>()
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val category = item.optString("category")
            if (category !in SegmentCategory.API_NAMES) continue
            if (item.optString("actionType", "skip") != "skip") continue
            val range = item.optJSONArray("segment") ?: continue
            val start = range.optDouble(0, Double.NaN)
            val end = range.optDouble(1, Double.NaN)
            if (!start.isFinite() || !end.isFinite() || end - start < 0.5 || start < 0) continue
            val uuid = item.optString("UUID").takeIf { uuidPattern.matches(it) } ?: "seg$i"
            result += Segment(category, start, end, uuid)
        }
        return result.sortedBy { it.start }
    }

    fun votes(videoId: String): Votes {
        val (code, body) = get(DISLIKE_API + videoId)
        if (code != 200) throw IOException("HTTP $code")
        val json = JSONObject(body)
        if (!json.has("dislikes")) throw IOException("no dislikes in answer")
        return Votes(json.optLong("likes", 0), json.optLong("dislikes", 0))
    }

    private fun get(url: String): Pair<Int, String> {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = TIMEOUT_MS
        connection.readTimeout = TIMEOUT_MS
        connection.setRequestProperty("User-Agent", USER_AGENT)
        connection.setRequestProperty("Accept", "application/json")
        return try {
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            code to body
        } finally {
            connection.disconnect()
        }
    }

    private fun sha256Hex(text: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }
}
