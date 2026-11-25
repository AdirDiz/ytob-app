package com.ytob.app.media

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.ytob.app.YtobApp

/** Buttons of the notification and of the PiP window. They all end up in [MediaHub.handleAction]. */
object MediaActions {
    const val PLAY = "com.ytob.app.media.PLAY"
    const val PAUSE = "com.ytob.app.media.PAUSE"
    const val REWIND = "com.ytob.app.media.REWIND"
    const val FORWARD = "com.ytob.app.media.FORWARD"
    const val NEXT = "com.ytob.app.media.NEXT"
    const val PREVIOUS = "com.ytob.app.media.PREVIOUS"
    const val CLOSE = "com.ytob.app.media.CLOSE"

    private val requestCodes = mapOf(PLAY to 1, PAUSE to 2, REWIND to 3, FORWARD to 4, NEXT to 5, PREVIOUS to 6, CLOSE to 7)

    fun pendingIntent(context: Context, action: String): PendingIntent {
        val intent = Intent(action).setClass(context, MediaActionReceiver::class.java)
        return PendingIntent.getBroadcast(
            context,
            requestCodes[action] ?: 0,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }
}

class MediaActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        (context.applicationContext as YtobApp).mediaHub.handleAction(action)
    }
}
