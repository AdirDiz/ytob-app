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

    /** Finds a YouTube URL inside shared text (e.g. "Check this https://youtu.be/xyz"). */
    fun extractYouTubeUrl(text: String?): String? {
        if (text.isNullOrBlank()) return null
        val match = Regex("""https?://\S+""").findAll(text)
            .map { it.value.trimEnd('.', ',', ')', '"', '\'') }
            .firstOrNull { isYouTube(Uri.parse(it)) }
        return match
    }
}
