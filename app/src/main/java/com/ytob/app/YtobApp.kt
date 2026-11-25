package com.ytob.app

import android.app.Application
import com.ytob.app.adblock.AdBlocker
import com.ytob.app.extras.ExtrasFeature
import com.ytob.app.extras.ExtrasSettings
import com.ytob.app.media.MediaHub

/** Holds app-wide singletons that must outlive a single WebView. */
class YtobApp : Application() {

    lateinit var adBlocker: AdBlocker
        private set

    lateinit var mediaHub: MediaHub
        private set

    /** SponsorBlock and Return YouTube Dislike; app-wide so its caches survive the activity. */
    lateinit var extras: ExtrasFeature
        private set

    override fun onCreate() {
        super.onCreate()
        adBlocker = AdBlocker(this)
        adBlocker.installServiceWorkerFilter()
        mediaHub = MediaHub(this)
        extras = ExtrasFeature(ExtrasSettings(this), mediaHub::log)
    }
}
