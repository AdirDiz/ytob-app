package com.ytob.app.web

/**
 * Google refuses sign-in inside embedded WebViews and spots them by the "; wv" marker and the
 * "Version/4.0" token in the User-Agent. Removing both turns the default WebView UA into the
 * same string Chrome for Android sends on this device, with the real Chrome version.
 */
object UserAgents {

    private val versionToken = Regex("""\s?Version/\d+(\.\d+)*""")

    fun chromeLike(defaultUa: String): String {
        return defaultUa
            .replace("; wv)", ")")
            .replace(versionToken, "")
            .replace(Regex("""\s{2,}"""), " ")
            .trim()
    }
}
