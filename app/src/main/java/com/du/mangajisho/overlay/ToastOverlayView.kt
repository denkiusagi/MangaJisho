package com.du.mangajisho.overlay

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.TextView

/**
 * System-toast replacement for the overlay service.
 *
 * `Toast.makeText(service, ...)` never reaches the screen once our app is
 * backgrounded (which is exactly when the overlay is in use — e.g. the Anki
 * add confirmation from the popup dictionary), so service feedback goes
 * through this always-on-top chip instead. It lives in its own
 * touch-transparent `TYPE_ACCESSIBILITY_OVERLAY` window managed by
 * [SideTabAccessibilityService], updates in place on repeat calls and
 * auto-hides. Must be touched on the main thread.
 */
class ToastOverlayView(context: Context) : FrameLayout(context) {

    private val label: TextView
    private val hideRunnable = Runnable { visibility = GONE }

    init {
        background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(12f)
            setColor(Color.parseColor("#323232"))
        }
        val padH = dp(16f).toInt()
        val padV = dp(10f).toInt()
        setPadding(padH, padV, padH, padV)
        label = TextView(context).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            gravity = Gravity.CENTER
        }
        addView(
            label,
            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER)
        )
        visibility = GONE
    }

    /** Shows the chip with [message], resetting the auto-hide timer. */
    fun show(message: String) {
        label.text = message
        removeCallbacks(hideRunnable)
        visibility = VISIBLE
        postDelayed(hideRunnable, DURATION_MS)
    }

    fun hideNow() {
        removeCallbacks(hideRunnable)
        visibility = GONE
    }

    private fun dp(value: Float): Float = value * resources.displayMetrics.density

    companion object {
        const val DURATION_MS = 2500L

        /** Bottom offset of the chip window, floating above gestures/nav. */
        const val BOTTOM_OFFSET_DP = 128
    }
}
