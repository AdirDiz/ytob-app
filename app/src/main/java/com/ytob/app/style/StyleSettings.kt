package com.ytob.app.style

import android.content.Context

/** Switches of the look of YouTube pages, shown in the app menu under "Вид". */
class StyleSettings(context: Context) {

    private val prefs = context.getSharedPreferences("ytob_style", Context.MODE_PRIVATE)

    /** Bottom sheets, menus, comments and description closer to the native app's size. */
    var compact: Boolean
        get() = prefs.getBoolean(KEY_COMPACT, true)
        set(value) = prefs.edit().putBoolean(KEY_COMPACT, value).apply()

    /** Working icons under comments (replies, like, dislike, three dots) and GIFs in comments. */
    var comments: Boolean
        get() = prefs.getBoolean(KEY_COMMENTS, true)
        set(value) = prefs.edit().putBoolean(KEY_COMMENTS, value).apply()

    /** Shorts shelves in feeds and search, Shorts in the bottom bar and channel tabs. */
    var hideShorts: Boolean
        get() = prefs.getBoolean(KEY_SHORTS, false)
        set(value) = prefs.edit().putBoolean(KEY_SHORTS, value).apply()

    /** Premium and other promo banners, surveys, info panels, merch and ticket shelves. */
    var hideClutter: Boolean
        get() = prefs.getBoolean(KEY_CLUTTER, true)
        set(value) = prefs.edit().putBoolean(KEY_CLUTTER, value).apply()

    /** The user's own user.css and user.js. */
    var userFiles: Boolean
        get() = prefs.getBoolean(KEY_USER, true)
        set(value) = prefs.edit().putBoolean(KEY_USER, value).apply()

    /** When user.css / user.js were last checked successfully (ms since epoch), 0 if never. */
    var lastCheckAt: Long
        get() = prefs.getLong(KEY_CHECKED_AT, 0L)
        set(value) = prefs.edit().putLong(KEY_CHECKED_AT, value).apply()

    private companion object {
        const val KEY_COMPACT = "compact"
        const val KEY_COMMENTS = "comments"
        const val KEY_SHORTS = "hide_shorts"
        const val KEY_CLUTTER = "hide_clutter"
        const val KEY_USER = "user_files"
        const val KEY_CHECKED_AT = "checked_at"
    }
}
