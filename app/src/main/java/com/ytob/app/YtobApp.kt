package com.ytob.app

import android.app.ActivityManager
import android.app.Application
import android.app.ApplicationExitInfo
import com.ytob.app.adblock.AdBlocker
import com.ytob.app.extras.ExtrasFeature
import com.ytob.app.extras.ExtrasSettings
import com.ytob.app.media.MediaHub
import com.ytob.app.style.StyleFeature
import com.ytob.app.style.StyleSettings

/** Holds app-wide singletons that must outlive a single WebView. */
class YtobApp : Application() {

    lateinit var adBlocker: AdBlocker
        private set

    lateinit var mediaHub: MediaHub
        private set

    /** SponsorBlock and Return YouTube Dislike; app-wide so its caches survive the activity. */
    lateinit var extras: ExtrasFeature
        private set

    /** Look of the pages (compact sheets, hidden blocks, user.css and user.js). */
    lateinit var style: StyleFeature
        private set

    override fun onCreate() {
        super.onCreate()
        adBlocker = AdBlocker(this)
        adBlocker.installServiceWorkerFilter()
        mediaHub = MediaHub(this)
        logCrashes()
        mediaHub.log("app: started, Ytob ${BuildConfig.VERSION_NAME}" + lastExitText())
        extras = ExtrasFeature(ExtrasSettings(this), mediaHub::log)
        style = StyleFeature(this, StyleSettings(this), mediaHub::log)
    }

    private fun logCrashes() {
        val system = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            mediaHub.logCrash(error)
            system?.uncaughtException(thread, error)
        }
    }

    /** Why Android ended the previous run (crash, hang, low memory, closed by the user). */
    private fun lastExitText(): String = try {
        val last = getSystemService(ActivityManager::class.java)
            .getHistoricalProcessExitReasons(packageName, 0, 5)
            .firstOrNull { it.processName == packageName }
        if (last == null) {
            ""
        } else {
            val reason = when (last.reason) {
                ApplicationExitInfo.REASON_ANR -> "hang"
                ApplicationExitInfo.REASON_CRASH, ApplicationExitInfo.REASON_CRASH_NATIVE -> "crash"
                ApplicationExitInfo.REASON_LOW_MEMORY -> "low memory"
                ApplicationExitInfo.REASON_USER_REQUESTED -> "closed by the user"
                else -> "reason ${last.reason}"
            }
            ", previous run ended: $reason" + (last.description?.let { " (${it.take(120)})" } ?: "")
        }
    } catch (e: Exception) {
        ""
    }
}
