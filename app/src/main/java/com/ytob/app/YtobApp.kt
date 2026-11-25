package com.ytob.app

import android.app.Application
import com.ytob.app.adblock.AdBlocker

/** Holds app-wide singletons that must outlive a single WebView. */
class YtobApp : Application() {

    lateinit var adBlocker: AdBlocker
        private set

    override fun onCreate() {
        super.onCreate()
        adBlocker = AdBlocker(this)
        adBlocker.installServiceWorkerFilter()
    }
}
