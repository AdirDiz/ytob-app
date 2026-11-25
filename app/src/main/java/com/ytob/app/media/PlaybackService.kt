package com.ytob.app.media

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.os.IBinder
import android.util.Log
import com.ytob.app.MainActivity
import com.ytob.app.R
import com.ytob.app.YtobApp

/**
 * Foreground service that keeps the app (and the WebView playing the video) alive while it
 * is in the background, and shows the media notification with its controls.
 * Started and stopped by [MediaHub]; it only draws what the hub knows.
 */
class PlaybackService : Service() {

    private val hub: MediaHub get() = (application as YtobApp).mediaHub
    private val listener: () -> Unit = { onStateChanged() }
    private var inForeground = false

    override fun onCreate() {
        super.onCreate()
        running = true
        val manager = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(CHANNEL_ID, getString(R.string.media_channel), NotificationManager.IMPORTANCE_LOW).apply {
            setShowBadge(false)
            description = getString(R.string.media_channel_description)
        }
        manager.createNotificationChannel(channel)
        hub.addListener(listener)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            startForeground(NOTIFICATION_ID, buildNotification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
            inForeground = true
        } catch (e: Exception) {
            Log.w(TAG, "startForeground refused", e)
            stopSelf()
            return START_NOT_STICKY
        }
        if (!hub.state.hasMedia || !hub.settings.background) stopSelf()
        return START_NOT_STICKY
    }

    private fun onStateChanged() {
        if (!hub.state.hasMedia) {
            stopSelf()
            return
        }
        if (inForeground) {
            getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, buildNotification())
        }
    }

    private fun buildNotification(): Notification {
        val s = hub.state
        val playPause = if (s.playing) {
            action(R.drawable.ic_media_pause, R.string.media_pause, MediaActions.PAUSE)
        } else {
            action(R.drawable.ic_media_play, R.string.media_play, MediaActions.PLAY)
        }
        // Shorts: previous / next Short instead of rewind / forward.
        val actions = if (s.isShorts) {
            mutableListOf(
                action(R.drawable.ic_media_previous, R.string.media_previous, MediaActions.PREVIOUS),
                playPause,
                action(R.drawable.ic_media_next, R.string.media_next, MediaActions.NEXT),
            )
        } else {
            mutableListOf(
                action(R.drawable.ic_media_rewind, R.string.media_rewind, MediaActions.REWIND),
                playPause,
                action(R.drawable.ic_media_forward, R.string.media_forward, MediaActions.FORWARD),
            ).also { if (s.canNext) it += action(R.drawable.ic_media_next, R.string.media_next, MediaActions.NEXT) }
        }
        actions += action(R.drawable.ic_media_close, R.string.media_close, MediaActions.CLOSE)

        val openApp = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java)
                .setAction(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        val builder = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_media_play)
            .setContentTitle(s.title.ifEmpty { getString(R.string.app_name) })
            .setContentText(s.artist)
            .setContentIntent(openApp)
            .setDeleteIntent(MediaActions.pendingIntent(this, MediaActions.CLOSE))
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setCategory(Notification.CATEGORY_TRANSPORT)
            .setShowWhen(false)
            .setOnlyAlertOnce(true)
            .setOngoing(s.playing)
            .setStyle(
                Notification.MediaStyle()
                    .setMediaSession(hub.session.sessionToken)
                    .setShowActionsInCompactView(0, 1, 2)
            )
        hub.artwork?.let { builder.setLargeIcon(it) }
        actions.forEach { builder.addAction(it) }
        return builder.build()
    }

    private fun action(icon: Int, title: Int, action: String): Notification.Action =
        Notification.Action.Builder(
            Icon.createWithResource(this, icon),
            getString(title),
            MediaActions.pendingIntent(this, action),
        ).build()

    override fun onTaskRemoved(rootIntent: Intent?) {
        // The app was swiped away from recents: the WebView is gone, so is the video.
        stopSelf()
    }

    override fun onDestroy() {
        hub.removeListener(listener)
        running = false
        inForeground = false
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val TAG = "PlaybackService"
        private const val CHANNEL_ID = "playback"
        private const val NOTIFICATION_ID = 1

        @Volatile
        var running = false
            private set
    }
}
