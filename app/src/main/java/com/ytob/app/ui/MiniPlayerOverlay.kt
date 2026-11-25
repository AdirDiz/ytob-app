package com.ytob.app.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Outline
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import com.ytob.app.R
import kotlin.math.roundToInt

/**
 * Touch layer over the mini player (the WebView with the video, shrunk to a corner).
 * Tap: back to the full video. Center button: play/pause. Corner button: close the video.
 */
@SuppressLint("ViewConstructor")
class MiniPlayerOverlay(
    context: Context,
    onExpand: () -> Unit,
    onPlayPause: () -> Unit,
    onClose: () -> Unit,
) : FrameLayout(context) {

    private val playPause: ImageView

    init {
        isClickable = true
        isFocusable = true
        contentDescription = context.getString(R.string.mini_expand)
        setOnClickListener { onExpand() }
        clipToOutline = true
        outlineProvider = roundedOutline(dp(10).toFloat())

        playPause = roundButton(R.drawable.ic_media_pause, R.string.media_pause, dp(40)) { onPlayPause() }
        addView(playPause, LayoutParams(dp(40), dp(40), Gravity.CENTER))

        val close = roundButton(R.drawable.ic_media_close, R.string.media_close, dp(28)) { onClose() }
        addView(close, LayoutParams(dp(28), dp(28), Gravity.TOP or Gravity.END).apply {
            setMargins(0, dp(4), dp(4), 0)
        })
    }

    fun setPlaying(playing: Boolean) {
        playPause.setImageResource(if (playing) R.drawable.ic_media_pause else R.drawable.ic_media_play)
        playPause.contentDescription = context.getString(if (playing) R.string.media_pause else R.string.media_play)
    }

    private fun roundButton(icon: Int, description: Int, size: Int, action: () -> Unit) = ImageView(context).apply {
        setImageResource(icon)
        setBackgroundResource(R.drawable.bg_mini_button)
        val pad = size / 5
        setPadding(pad, pad, pad, pad)
        contentDescription = context.getString(description)
        setOnClickListener { action() }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()

    companion object {
        fun roundedOutline(radius: Float) = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, radius)
            }
        }
    }
}
