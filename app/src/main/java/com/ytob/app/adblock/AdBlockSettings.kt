package com.ytob.app.adblock

import android.content.Context

/** Small persistent settings of the ad blocker. */
class AdBlockSettings(context: Context) {

    private val prefs = context.getSharedPreferences("ytob_adblock", Context.MODE_PRIVATE)

    var enabled: Boolean
        get() = prefs.getBoolean(KEY_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_ENABLED, value).apply()

    /** Rules address entered by the user; empty means the built-in list of sources. */
    var customSourceUrl: String
        get() = prefs.getString(KEY_SOURCE, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_SOURCE, value.trim()).apply()

    /** When rules were last downloaded successfully (ms since epoch), 0 if never. */
    var lastDownloadAt: Long
        get() = prefs.getLong(KEY_DOWNLOADED_AT, 0L)
        set(value) = prefs.edit().putLong(KEY_DOWNLOADED_AT, value).apply()

    /** Newest app build the user was already told about. */
    var announcedBuild: Int
        get() = prefs.getInt(KEY_ANNOUNCED, 0)
        set(value) = prefs.edit().putInt(KEY_ANNOUNCED, value).apply()

    private companion object {
        const val KEY_ANNOUNCED = "announced_build"
        const val KEY_ENABLED = "enabled"
        const val KEY_SOURCE = "source_url"
        const val KEY_DOWNLOADED_AT = "downloaded_at"
    }
}
