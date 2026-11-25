package com.ytob.app.ui

import android.annotation.SuppressLint
import android.content.Context
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.widget.ImageView
import com.ytob.app.R
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Small translucent round button that opens the app menu. It can be dragged anywhere;
 * on release it snaps to the nearest side edge and remembers its place.
 */
@SuppressLint("ViewConstructor")
class MenuButton(context: Context, private val onClick: () -> Unit) : ImageView(context) {

    private val prefs = context.getSharedPreferences("ytob_ui", Context.MODE_PRIVATE)
    private val sizePx = dp(36)
    private val marginPx = dp(6)
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop

    private var downRawX = 0f
    private var downRawY = 0f
    private var startX = 0f
    private var startY = 0f
    private var dragging = false

    init {
        setImageResource(R.drawable.ic_ytob_menu)
        setBackgroundResource(R.drawable.bg_menu_button)
        val pad = dp(7)
        setPadding(pad, pad, pad, pad)
        alpha = IDLE_ALPHA
        contentDescription = context.getString(R.string.menu_button)
        elevation = dp(4).toFloat()
        layoutParams = FrameLayout.LayoutParams(sizePx, sizePx, Gravity.TOP or Gravity.START)
    }

    /**
     * Keeps the button at its saved spot: placed on the parent's first layout and again
     * whenever the parent changes size (rotation, system bars, keyboard).
     */
    fun followParent(parent: View) {
        parent.addOnLayoutChangeListener { v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
            val resized = right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop
            if (resized || !placed) place(v)
        }
    }

    private var placed = false

    private fun place(parent: View) {
        if (dragging) return
        val w = parent.width - parent.paddingLeft - parent.paddingRight
        val h = parent.height - parent.paddingTop - parent.paddingBottom
        if (w <= 0 || h <= 0) return
        val onRight = prefs.getBoolean(KEY_RIGHT, true)
        val fraction = prefs.getFloat(KEY_Y, DEFAULT_Y)
        translationX = if (onRight) (w - sizePx - marginPx).toFloat() else marginPx.toFloat()
        translationY = clampY(fraction * h, h)
        placed = true
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val parentView = parent as? View ?: return false
        val w = parentView.width - parentView.paddingLeft - parentView.paddingRight
        val h = parentView.height - parentView.paddingTop - parentView.paddingBottom
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downRawX = event.rawX
                downRawY = event.rawY
                startX = translationX
                startY = translationY
                dragging = false
                alpha = 1f
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = event.rawX - downRawX
                val dy = event.rawY - downRawY
                if (!dragging && (abs(dx) > touchSlop || abs(dy) > touchSlop)) dragging = true
                if (dragging) {
                    translationX = (startX + dx).coerceIn(0f, (w - sizePx).toFloat().coerceAtLeast(0f))
                    translationY = clampY(startY + dy, h)
                }
            }
            MotionEvent.ACTION_UP -> {
                alpha = IDLE_ALPHA
                if (dragging) {
                    val onRight = translationX + sizePx / 2f > w / 2f
                    animate()
                        .translationX(if (onRight) (w - sizePx - marginPx).toFloat() else marginPx.toFloat())
                        .setDuration(150)
                        .start()
                    prefs.edit()
                        .putBoolean(KEY_RIGHT, onRight)
                        .putFloat(KEY_Y, if (h > 0) translationY / h else DEFAULT_Y)
                        .apply()
                } else {
                    performClick()
                }
            }
            MotionEvent.ACTION_CANCEL -> {
                alpha = IDLE_ALPHA
                dragging = false
            }
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        onClick()
        return true
    }

    private fun clampY(value: Float, parentHeight: Int): Float =
        value.coerceIn(marginPx.toFloat(), (parentHeight - sizePx - marginPx).toFloat().coerceAtLeast(marginPx.toFloat()))

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()

    private companion object {
        const val KEY_RIGHT = "menu_button_right"
        const val KEY_Y = "menu_button_y"
        const val DEFAULT_Y = 0.62f
        const val IDLE_ALPHA = 0.55f
    }
}
