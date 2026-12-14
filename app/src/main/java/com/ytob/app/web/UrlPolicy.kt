package com.ytob.app.web

import android.net.Uri

/** Decides which URLs stay inside the app and which go to other apps. */
object UrlPolicy {

    const val HOME_URL = "https://m.youtube.com/"

    private val googleHost = Regex("""(^|\.)google\.[a-z]{2,3}(\.[a-z]{2})?$""")

    private val inAppSuffixes = listOf(
        "youtube.com",
        "youtu.be",
        "youtube-nocookie.com",
        "googlevideo.com",
        "ytimg.com",
        "gstatic.com",
        "googleusercontent.com",
        "googleapis.com",
        "ggpht.com",
        "withgoogle.com",
    )

    /** True for YouTube and Google sign-in/consent pages, which must load inside the WebView. */
    fun isInApp(uri: Uri): Boolean {
        val scheme = uri.scheme?.lowercase() ?: return false
        if (scheme != "https" && scheme != "http") return false
        val host = uri.host?.lowercase() ?: return false
        if (googleHost.containsMatchIn(host)) return true
        return inAppSuffixes.any { host == it || host.endsWith(".$it") }
    }

    /** True for links that point at YouTube content, used for links shared from other apps. */
    fun isYouTube(uri: Uri): Boolean {
        val host = uri.host?.lowercase() ?: return false
        return host == "youtu.be" || host == "youtube.com" || host.endsWith(".youtube.com")
    }

    /** A page whose main content is one video: /watch, /live/…, /shorts/…. */
    fun isPlayerPage(url: String?): Boolean {
        val uri = url?.let { Uri.parse(it) } ?: return false
        if (!isYouTube(uri)) return false
        val path = uri.path.orEmpty()
        return path.startsWith("/watch") || path.startsWith("/live/") || path.startsWith("/shorts/")
    }

    /** Converts youtube:// and vnd.youtube: links into a normal watch URL, or returns null. */
    fun fromYouTubeScheme(uri: Uri): String? {
        return when (uri.scheme?.lowercase()) {
            "vnd.youtube" -> {
                val id = uri.schemeSpecificPart?.substringBefore('?')?.trim('/')
                if (id.isNullOrEmpty()) HOME_URL else "https://m.youtube.com/watch?v=$id"
            }
            "youtube" -> {
                val rest = uri.toString().substringAfter("://", "")
                "https://m.youtube.com/$rest"
            }
            else -> null
        }
    }

    private val videoId = Regex("""^[A-Za-z0-9_-]{6,}$""")

    /**
     * A YouTube link from another app, rewritten to the m.youtube.com page the WebView shows,
     * so it opens without the youtu.be → www → m redirects:
     * youtu.be/ID → /watch?v=ID, /embed/ID → /watch?v=ID, youtube.com and www → m.youtube.com.
     * /watch, /shorts, /live, /playlist, channels and the rest keep their path and query.
     * Returns null for links that are not YouTube.
     */
    fun normalizeIncoming(uri: Uri): String? {
        fromYouTubeScheme(uri)?.let { return it }
        if (!isYouTube(uri)) return null
        val scheme = uri.scheme?.lowercase()
        if (scheme != "https" && scheme != "http") return null
        val host = uri.host!!.lowercase()
        // music.youtube.com, studio.youtube.com and the like are other sites: open them as they are.
        if (host != "youtu.be" && host != "youtube.com" && host != "www.youtube.com" && host != "m.youtube.com") {
            return uri.buildUpon().scheme("https").build().toString()
        }
        val segments = uri.pathSegments.orEmpty()
        val builder = Uri.Builder().scheme("https").authority("m.youtube.com")
        val id = when {
            host == "youtu.be" -> segments.firstOrNull()
            segments.size >= 2 && segments[0] == "embed" -> segments[1]
            else -> null
        }
        if (id != null && videoId.matches(id)) {
            builder.path("/watch").appendQueryParameter("v", id)
            // Keep t=, list= and the like; "si" is only YouTube's share tracking.
            for (name in uri.queryParameterNames) {
                if (name == "v" || name == "si" || name == "feature") continue
                uri.getQueryParameters(name).forEach { builder.appendQueryParameter(name, it) }
            }
            return builder.build().toString()
        }
        if (host == "youtu.be") return HOME_URL
        return builder.encodedPath(uri.encodedPath ?: "/")
            .encodedQuery(uri.encodedQuery)
            .encodedFragment(uri.encodedFragment)
            .build().toString()
    }

    /** Finds a YouTube URL inside shared text (e.g. "Check this https://youtu.be/xyz"). */
    fun extractYouTubeUrl(text: String?): String? {
        if (text.isNullOrBlank()) return null
        val match = Regex("""https?://\S+""").findAll(text)
            .map { it.value.trimEnd('.', ',', ')', '"', '\'') }
            .firstOrNull { isYouTube(Uri.parse(it)) }
        return match
    }
}
