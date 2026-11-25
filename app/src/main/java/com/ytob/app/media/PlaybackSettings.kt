package com.ytob.app.media

import android.content.Context

/** Switches of the playback features, shown in the app menu. */
class PlaybackSettings(context: Context) {

    private val prefs = context.getSharedPreferences("ytob_playback", Context.MODE_PRIVATE)

    /** Keep playing when the app is minimized or the screen is locked. */
    var background: Boolean
        get() = prefs.getBoolean(KEY_BACKGROUND, true)
        set(value) = prefs.edit().putBoolean(KEY_BACKGROUND, value).apply()

    /** "Home" while a video plays opens a small window over other apps. */
    var pip: Boolean
        get() = prefs.getBoolean(KEY_PIP, true)
        set(value) = prefs.edit().putBoolean(KEY_PIP, value).apply()

    /** "Back" from a playing video keeps it in a small player over the feed. */
    var miniPlayer: Boolean
        get() = prefs.getBoolean(KEY_MINI, true)
        set(value) = prefs.edit().putBoolean(KEY_MINI, value).apply()

    /** The notification permission was already asked for once. */
    var notificationPermissionAsked: Boolean
        get() = prefs.getBoolean(KEY_NOTIF_ASKED, false)
        set(value) = prefs.edit().putBoolean(KEY_NOTIF_ASKED, value).apply()

    private companion object {
        const val KEY_BACKGROUND = "background"
        const val KEY_PIP = "pip"
        const val KEY_MINI = "mini_player"
        const val KEY_NOTIF_ASKED = "notification_permission_asked"
    }
}
