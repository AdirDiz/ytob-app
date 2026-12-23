package com.ytob.app.web

import android.net.Uri

/** Decides which URLs stay inside the app and which go to other apps. */
object UrlPolicy {

    const val HOME_URL = "https://m.youtube.com/"

    private val googleHost = Regex("""(^|\.)google\.[a-z]{2,3}(\.[a-z]{2})?$""")

    /** Google services with their own apps. The rest of google.* stays inside: sign-in uses many hosts. */
    private val googleApps = setOf(
        "play", "maps", "docs", "drive", "sheets", "slides", "forms", "sites", "mail", "calendar",
        "photos", "meet", "chat", "news", "translate", "keep",
    )

    internal fun isGoogleApp(host: String, path: String): Boolean =
        host.substringBefore('.') in googleApps || path == "/maps" || path.startsWith("/maps/")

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
        if (googleHost.containsMatchIn(host)) return !isGoogleApp(host, uri.path.orEmpty())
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
        val scheme = uri.scheme?.lowercase()
        if (scheme != "vnd.youtube" && scheme != "youtube") return null
        return fromAppLink(uri.toString().substringAfter(':'), bareId = scheme == "vnd.youtube")
    }

    private val youTubeHostPrefix = Regex("""^(?:www\.|m\.)?youtube\.com(?=[/?#]|$)""", RegexOption.IGNORE_CASE)
    private val shortHostPrefix = Regex("""^youtu\.be/""", RegexOption.IGNORE_CASE)

    /**
     * What follows the scheme in an app link: a page with or without its host
     * ("//www.youtube.com/watch?v=ID", "//watch?v=ID"), or, with [bareId], only the video id
     * ("ID?t=30").
     */
    internal fun fromAppLink(afterScheme: String, bareId: Boolean): String {
        val rest = afterScheme.trimStart('/')
        val host = youTubeHostPrefix.find(rest)
        if (host != null) return HOME_URL + rest.substring(host.range.last + 1).trimStart('/')
        val short = shortHostPrefix.find(rest)
        val target = if (short != null) rest.substring(short.range.last + 1) else rest
        val id = target.substringBefore('?').substringBefore('#').trim('/')
        if ((bareId || short != null) && id != "watch" && videoId.matches(id)) {
            val query = target.substringBefore('#').substringAfter('?', "")
            return HOME_URL + "watch?v=" + id + if (query.isEmpty()) "" else "&$query"
        }
        return HOME_URL + target
    }

    /** Where a youtube.com/redirect?q=… link (links in descriptions and comments) really leads. */
    fun redirectTarget(uri: Uri): Uri? {
        if (!isYouTube(uri) || uri.path != "/redirect") return null
        val target = uri.getQueryParameter("q")?.let { Uri.parse(it) } ?: return null
        val scheme = target.scheme?.lowercase()
        return target.takeIf { (scheme == "https" || scheme == "http") && !it.host.isNullOrEmpty() }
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
