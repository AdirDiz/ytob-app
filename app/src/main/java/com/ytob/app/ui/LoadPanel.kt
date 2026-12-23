package com.ytob.app.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.ytob.app.R
import com.ytob.app.web.PageWatch
import kotlin.math.roundToInt

/**
 * "The page does not load" card with "Retry" and "Restart", over the page. While a page is only
 * slow, the rest of the screen stays usable; a failed page (WebView's own error text) is covered.
 */
@SuppressLint("ViewConstructor")
class LoadPanel(
    context: Context,
    onRetry: () -> Unit,
    onRestart: () -> Unit,
) : FrameLayout(context) {

    private val message = TextView(context).apply {
        setTextColor(Color.WHITE)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        gravity = Gravity.CENTER
    }

    init {
        visibility = View.GONE
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(20), dp(20), dp(20), dp(12))
            isClickable = true
            background = GradientDrawable().apply {
                setColor(CARD_COLOR)
                cornerRadius = dp(16).toFloat()
            }
        }
        card.addView(message)
        // One under the other: both labels fit at any font size.
        card.addView(button(R.string.load_retry, onRetry))
        card.addView(button(R.string.load_restart, onRestart))
        addView(card, LayoutParams(dp(280), LayoutParams.WRAP_CONTENT, Gravity.CENTER))
    }

    fun show(problem: PageWatch.Problem) {
        message.setText(
            when (problem) {
                PageWatch.Problem.SLOW -> R.string.load_slow
                PageWatch.Problem.OFFLINE -> R.string.load_slow_offline
                PageWatch.Problem.FAILED -> R.string.load_failed
                PageWatch.Problem.FROZEN -> R.string.load_frozen
            }
        )
        val cover = problem == PageWatch.Problem.FAILED || problem == PageWatch.Problem.OFFLINE
        setBackgroundColor(if (cover) COVER_COLOR else Color.TRANSPARENT)
        isClickable = cover
        visibility = View.VISIBLE
    }

    fun hide() {
        visibility = View.GONE
    }

    private fun button(text: Int, action: () -> Unit) = Button(context, null, android.R.attr.borderlessButtonStyle).apply {
        setText(text)
        setTextColor(BUTTON_COLOR)
        isAllCaps = false
        setOnClickListener { action() }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()

    private companion object {
        val CARD_COLOR = Color.rgb(0x21, 0x21, 0x21)
        val COVER_COLOR = Color.rgb(0x0F, 0x0F, 0x0F)
        val BUTTON_COLOR = Color.rgb(0x3E, 0xA6, 0xFF)
    }
}
