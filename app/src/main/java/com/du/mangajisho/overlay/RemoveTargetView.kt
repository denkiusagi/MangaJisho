package com.du.mangajisho.overlay

import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View
import kotlin.math.min

/**
 * "Remove" drop target shown while the side tab is being dragged: a clean
 * filled circle with an X and a soft drop shadow, mirroring the system
 * home-screen uninstall target. It is non-touchable, so it never steals the
 * drag; the host service hit-tests the tab's position against it and calls
 * [setHot] when the tab hovers over it. Releasing there disables the side tab.
 *
 * Colors follow the system light/dark theme and the hot state animates a
 * subtle scale-up and tint shift, like the platform target.
 */
class RemoveTargetView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val density = resources.displayMetrics.density
    private val dark: Boolean =
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

    private val idleFill = if (dark) DARK_IDLE_FILL else LIGHT_IDLE_FILL
    private val hotFill = if (dark) DARK_HOT_FILL else LIGHT_HOT_FILL
    private val idleIcon = if (dark) DARK_IDLE_ICON else LIGHT_IDLE_ICON
    private val hotIcon = if (dark) DARK_HOT_ICON else LIGHT_HOT_ICON
    private val shadowColor = if (dark) DARK_SHADOW else LIGHT_SHADOW

    private val colorEvaluator = ArgbEvaluator()
    private var hot = false
    private var hotProgress = 0f
    private var animator: ValueAnimator? = null

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    init {
        // A software layer so the drop shadow renders on the overlay window.
        setLayerType(LAYER_TYPE_SOFTWARE, null)
    }

    /** Animates between the idle and the highlighted (hovered) appearance. */
    fun setHot(hot: Boolean) {
        if (this.hot == hot) return
        this.hot = hot
        animator?.cancel()
        animator = ValueAnimator.ofFloat(hotProgress, if (hot) 1f else 0f).apply {
            duration = ANIM_MS
            addUpdateListener {
                hotProgress = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        val baseRadius = min(width, height) / 2f - SHADOW_PAD_DP * density
        val scale = 1f + HOT_SCALE * hotProgress
        val radius = baseRadius * scale

        fillPaint.color = colorEvaluator.evaluate(hotProgress, idleFill, hotFill) as Int
        fillPaint.setShadowLayer(
            SHADOW_RADIUS_DP * density,
            0f,
            SHADOW_DY_DP * density,
            shadowColor
        )
        canvas.drawCircle(cx, cy, radius, fillPaint)
        fillPaint.clearShadowLayer()

        iconPaint.color = colorEvaluator.evaluate(hotProgress, idleIcon, hotIcon) as Int
        iconPaint.strokeWidth = STROKE_DP * density * scale
        val arm = radius * 0.34f
        canvas.drawLine(cx - arm, cy - arm, cx + arm, cy + arm, iconPaint)
        canvas.drawLine(cx + arm, cy - arm, cx - arm, cy + arm, iconPaint)
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        animator = null
        super.onDetachedFromWindow()
    }

    companion object {
        /** Window diameter of the target, in dp (leaves room for the shadow). */
        const val SIZE_DP = 96

        /** Gap between the target and the top screen edge, in dp. */
        const val MARGIN_DP = 16

        /** Padding inside the window reserved for the drop shadow. */
        private const val SHADOW_PAD_DP = 12f
        private const val SHADOW_RADIUS_DP = 6f
        private const val SHADOW_DY_DP = 2f
        private const val STROKE_DP = 3.5f
        private const val HOT_SCALE = 0.05f
        private const val ANIM_MS = 140L

        // Light theme: white surface, dark X (like the platform target).
        private const val LIGHT_IDLE_FILL = 0xF2FFFFFF.toInt()
        private const val LIGHT_HOT_FILL = 0xFFD93036.toInt()
        private const val LIGHT_IDLE_ICON = 0xFF1B1B1B.toInt()
        private const val LIGHT_HOT_ICON = 0xFFFFFFFF.toInt()
        private const val LIGHT_SHADOW = 0x40000000.toInt()

        // Dark theme: elevated surface, light X.
        private const val DARK_IDLE_FILL = 0xE62E2E31.toInt()
        private const val DARK_HOT_FILL = 0xF2D93036.toInt()
        private const val DARK_IDLE_ICON = 0xFFEDEDED.toInt()
        private const val DARK_HOT_ICON = 0xFFFFFFFF.toInt()
        private const val DARK_SHADOW = 0x99000000.toInt()
    }
}
