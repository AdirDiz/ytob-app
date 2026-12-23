package com.ytob.app.adblock

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * The newest published build of the app. The app's own repository is private, so its release
 * workflow writes the number to app.json in the public rules repository.
 */
class AppUpdate(val build: Int, val version: String) {

    companion object {
        /** Opens in the browser; needs a GitHub sign-in while the repository is private. */
        const val DOWNLOAD_URL = "https://github.com/AdirDiz/ytob-app/releases/latest"
        private const val SOURCE = "https://raw.githubusercontent.com/AdirDiz/ytob-rules/main/app.json"

        /** Null when nothing is published. Blocking network call: run it off the main thread. */
        fun fetch(): AppUpdate? {
            val connection = URL(SOURCE).openConnection() as HttpURLConnection
            try {
                connection.connectTimeout = 10_000
                connection.readTimeout = 10_000
                connection.useCaches = false
                if (connection.responseCode != 200) return null
                val json = JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
                val build = json.optInt("build")
                return if (build > 0) AppUpdate(build, json.optString("version").take(20)) else null
            } finally {
                connection.disconnect()
            }
        }
    }
}
