package com.ytob.app.web

import android.content.Context
import android.content.Intent
import android.content.pm.verify.domain.DomainVerificationManager
import android.content.pm.verify.domain.DomainVerificationUserState
import android.net.Uri
import android.os.Build
import android.provider.Settings

/**
 * YouTube links from other apps open here only after the user picks this app in the system's
 * "Open by default" screen: the app cannot verify youtube.com, so Android never makes it the
 * default by itself.
 */
object LinkHandling {

    private val hosts = listOf("youtube.com", "www.youtube.com", "m.youtube.com", "youtu.be")

    enum class Status { ON, PARTLY, OFF, UNKNOWN }

    fun status(context: Context): Status {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return Status.UNKNOWN
        return try {
            val manager = context.getSystemService(DomainVerificationManager::class.java) ?: return Status.UNKNOWN
            val state = manager.getDomainVerificationUserState(context.packageName) ?: return Status.UNKNOWN
            if (!state.isLinkHandlingAllowed) return Status.OFF
            val map = state.hostToStateMap
            val on = hosts.count { map[it] == DomainVerificationUserState.DOMAIN_STATE_SELECTED }
            when (on) {
                hosts.size -> Status.ON
                0 -> Status.OFF
                else -> Status.PARTLY
            }
        } catch (e: Exception) {
            Status.UNKNOWN
        }
    }

    /** The app's "Open by default" screen, or its app info screen where that one is missing. */
    fun openSettings(context: Context) {
        val uri = Uri.parse("package:${context.packageName}")
        val intents = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                add(Intent(Settings.ACTION_APP_OPEN_BY_DEFAULT_SETTINGS, uri))
            }
            add(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, uri))
        }
        for (intent in intents) {
            try {
                context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return
            } catch (e: Exception) {
                // try the next screen
            }
        }
    }
}
