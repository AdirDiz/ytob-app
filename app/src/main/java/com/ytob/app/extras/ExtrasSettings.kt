package com.ytob.app.extras

import android.content.Context

/** SponsorBlock segment categories offered in the menu, in menu order. */
enum class SegmentCategory(val apiName: String, val label: String, val defaultOn: Boolean) {
    SPONSOR("sponsor", "Спонсор", true),
    SELF_PROMO("selfpromo", "Самореклама", true),
    INTERACTION("interaction", "Просьбы подписаться и лайкнуть", true),
    INTRO("intro", "Вступление", false),
    OUTRO("outro", "Концовка и титры", false),
    OFF_TOPIC("music_offtopic", "Не по теме (немузыкальная часть клипа)", false),
    FILLER("filler", "Наполнитель и отступления", false);

    companion object {
        val API_NAMES: Set<String> = entries.map { it.apiName }.toSet()
    }
}

/** Switches of SponsorBlock and Return YouTube Dislike, shown in the app menu. */
class ExtrasSettings(context: Context) {

    private val prefs = context.getSharedPreferences("ytob_extras", Context.MODE_PRIVATE)

    /** Skip sponsor and other segments found by SponsorBlock users. */
    var sponsorBlock: Boolean
        get() = prefs.getBoolean(KEY_SPONSORBLOCK, true)
        set(value) = prefs.edit().putBoolean(KEY_SPONSORBLOCK, value).apply()

    /** Coloured marks of the segments on the seek bar. */
    var seekBarMarks: Boolean
        get() = prefs.getBoolean(KEY_MARKS, true)
        set(value) = prefs.edit().putBoolean(KEY_MARKS, value).apply()

    /** Dislike count from Return YouTube Dislike beside the dislike button. */
    var dislikes: Boolean
        get() = prefs.getBoolean(KEY_DISLIKES, true)
        set(value) = prefs.edit().putBoolean(KEY_DISLIKES, value).apply()

    /** Categories that are skipped automatically. */
    var categories: Set<SegmentCategory>
        get() {
            val saved = prefs.getStringSet(KEY_CATEGORIES, null)
                ?: return SegmentCategory.entries.filter { it.defaultOn }.toSet()
            return SegmentCategory.entries.filter { it.apiName in saved }.toSet()
        }
        set(value) = prefs.edit().putStringSet(KEY_CATEGORIES, value.map { it.apiName }.toSet()).apply()

    private companion object {
        const val KEY_SPONSORBLOCK = "sponsorblock"
        const val KEY_MARKS = "seekbar_marks"
        const val KEY_DISLIKES = "dislikes"
        const val KEY_CATEGORIES = "sponsorblock_categories"
    }
}
