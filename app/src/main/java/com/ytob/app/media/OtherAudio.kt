package com.ytob.app.media

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager

/** Who else uses the phone's sound while our own video is paused. */
object OtherAudio {

    private const val CALL = "call"
    private const val RECORDING = "recording"
    private const val PLAYBACK = "another app"

    private val shortSounds = setOf(
        AudioAttributes.USAGE_NOTIFICATION,
        AudioAttributes.USAGE_NOTIFICATION_EVENT,
        AudioAttributes.USAGE_ASSISTANCE_SONIFICATION,
    )

    /** Empty when the sound is free. Android does not say whose playback it is, so ask only while the video is paused. */
    fun user(context: Context): String {
        val audio = context.getSystemService(AudioManager::class.java) ?: return ""
        return when {
            audio.mode != AudioManager.MODE_NORMAL -> CALL
            audio.activeRecordingConfigurations.isNotEmpty() -> RECORDING
            audio.activePlaybackConfigurations.any { it.audioAttributes.usage !in shortSounds } -> PLAYBACK
            else -> ""
        }
    }
}
