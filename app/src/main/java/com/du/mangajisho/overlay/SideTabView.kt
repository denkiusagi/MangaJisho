package com.du.mangajisho.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.util.AttributeSet
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import kotlin.math.abs

/**
 * Floating OCR handle: a small dark square parked flush against the screen
 * edge. Normally shows a viewfinder/lines glyph (tap opens the screen-area
 * selector); while the selector is active it shows an eye / eye-crossed
 * glyph (tap hides and re-shows the selector). Only the outer side (away
 * from the edge) is rounded; the edge-facing side stays flat like a tab.
 * Drag repositions (snapped to the nearer edge on release by the host
 * service).
 */
class SideTabView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    /** Which glyph the handle currently shows. */
    enum class Mode {
        /** Viewfinder glyph: tap opens the selector. */
        OCR,
        /** Open eye: selector is hidden, tap re-shows it. */
        EYE,
        /** Crossed eye: selector is visible, tap hides it. */
        EYE_OFF
    }

    var onTap: (() -> Unit)? = null
    var onDrag: ((deltaX: Int, deltaY: Int) -> Unit)? = null
    var onDragEnd: (() -> Unit)? = null

    /**
     * Fired when the handle is held down without moving (source detection).
     *
     * Delivered through a posted runnable rather than a GestureDetector so it
     * composes with the manual tap/drag discrimination below instead of
     * competing with it — a long press that turns into a drag must not also fire.
     */
    var onLongPress: (() -> Unit)? = null

    private val density = resources.displayMetrics.density
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var onRightEdge = true
    private val background = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadii = edgeCornerRadii(true, CORNER_RADIUS_DP * density)
        setColor(BACKGROUND_COLOR)
    }
    private val glyphPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = GLYPH_COLOR
        style = Paint.Style.STROKE
        strokeWidth = STROKE_DP * density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private var downRawX = 0f
    private var downRawY = 0f
    private var dragging = false
    private var longPressed = false
    private var mode = Mode.OCR

    private val longPressRunnable = Runnable {
        longPressed = true
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        onLongPress?.invoke()
    }

    /** Switches the glyph (OCR viewfinder vs eye / eye-crossed toggle). */
    fun setMode(mode: Mode) {
        if (this.mode == mode) return
        this.mode = mode
        invalidate()
    }

    /**
     * Which screen edge the handle is parked against. Only the outer side
     * (away from the edge) is rounded; the edge-facing side stays flat.
     */
    fun setEdge(onRightEdge: Boolean) {
        if (this.onRightEdge == onRightEdge) return
        this.onRightEdge = onRightEdge
        background.cornerRadii = edgeCornerRadii(onRightEdge, CORNER_RADIUS_DP * density)
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        background.setBounds(0, 0, w, h)
        updateGestureExclusion(w, h)
    }

    /**
     * Opt this edge-anchored handle out of the system back gesture. Without it
     * a quick drag that starts on the tab is claimed by edge-back before the
     * touch reaches us. The exclusion rects are in view coordinates, so the
     * handle's square (well under the system's 200dp-per-edge budget) is
     * excluded wherever it is parked along the edge.
     */
    private fun updateGestureExclusion(w: Int, h: Int) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        systemGestureExclusionRects = listOf(Rect(0, 0, w, h))
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        background.draw(canvas)
        when (mode) {
            Mode.OCR -> drawOcrGlyph(canvas, width.toFloat(), height.toFloat())
            Mode.EYE -> drawEyeGlyph(canvas, width.toFloat(), height.toFloat(), crossed = false)
            Mode.EYE_OFF -> drawEyeGlyph(canvas, width.toFloat(), height.toFloat(), crossed = true)
        }
    }

    /**
     * Scan-frame glyph: four corner brackets with three text lines between
     * them, centered in the square.
     */
    private fun drawOcrGlyph(canvas: Canvas, w: Float, h: Float) {
        val inset = GLYPH_INSET_DP * density
        val arm = BRACKET_ARM_DP * density
        val left = inset
        val top = inset
        val right = w - inset
        val bottom = h - inset

        // Corner brackets.
        // Top-left.
        canvas.drawLine(left, top + arm, left, top, glyphPaint)
        canvas.drawLine(left, top, left + arm, top, glyphPaint)
        // Top-right.
        canvas.drawLine(right - arm, top, right, top, glyphPaint)
        canvas.drawLine(right, top, right, top + arm, glyphPaint)
        // Bottom-left.
        canvas.drawLine(left, bottom - arm, left, bottom, glyphPaint)
        canvas.drawLine(left, bottom, left + arm, bottom, glyphPaint)
        // Bottom-right.
        canvas.drawLine(right - arm, bottom, right, bottom, glyphPaint)
        canvas.drawLine(right, bottom, right, bottom - arm, glyphPaint)

        // Text lines.
        val lineLeft = left + arm * 0.5f
        val lineRight = right - arm * 0.5f
        val gap = (bottom - top - 2 * arm) / 4f
        for (i in 1..3) {
            val y = top + arm + gap * i
            val end = if (i == 3) lineLeft + (lineRight - lineLeft) * 0.6f else lineRight
            canvas.drawLine(lineLeft, y, end, y, glyphPaint)
        }
    }

    /**
     * Eye glyph: almond outline with a pupil dot; the crossed variant adds
     * a diagonal slash to mark "hidden".
     */
    private fun drawEyeGlyph(canvas: Canvas, w: Float, h: Float, crossed: Boolean) {
        val inset = GLYPH_INSET_DP * density
        val cx = w / 2f
        val cy = h / 2f
        val halfW = w / 2f - inset
        val halfH = halfW * 0.62f
        // Almond outline via two quadratic curves.
        val path = android.graphics.Path().apply {
            moveTo(cx - halfW, cy)
            quadTo(cx, cy - halfH * 2f, cx + halfW, cy)
            quadTo(cx, cy + halfH * 2f, cx - halfW, cy)
            close()
        }
        canvas.drawPath(path, glyphPaint)
        canvas.drawCircle(cx, cy, halfH * 0.55f, glyphPaint)
        if (crossed) {
            canvas.drawLine(
                cx - halfW, cy + halfH * 1.4f,
                cx + halfW, cy - halfH * 1.4f,
                glyphPaint
            )
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downRawX = event.rawX
                downRawY = event.rawY
                dragging = false
                longPressed = false
                postDelayed(longPressRunnable, ViewConfiguration.getLongPressTimeout().toLong())
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                val deltaX = (event.rawX - downRawX).toInt()
                val deltaY = (event.rawY - downRawY).toInt()
                if (!dragging &&
                    (abs(event.rawX - downRawX) > touchSlop || abs(event.rawY - downRawY) > touchSlop)
                ) {
                    dragging = true
                    removeCallbacks(longPressRunnable)
                }
                if (dragging) {
                    onDrag?.invoke(deltaX, deltaY)
                }
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(longPressRunnable)
                if (dragging) {
                    onDragEnd?.invoke()
                } else if (!longPressed) {
                    onTap?.invoke()
                }
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(longPressRunnable)
        super.onDetachedFromWindow()
    }

    companion object {
        private const val BACKGROUND_COLOR = 0xFF1E1E1E.toInt()
        private const val GLYPH_COLOR = 0xFFE8E6E3.toInt()
        private const val CORNER_RADIUS_DP = 14f
        private const val STROKE_DP = 2f
        private const val GLYPH_INSET_DP = 12f
        private const val BRACKET_ARM_DP = 6f

        /** Default side length of the square handle, in dp. */
        const val SIZE_DP = 48

        /**
         * Corner radii with only the outer side rounded: [top-left, top-right,
         * bottom-right, bottom-left] pairs. Right-edge handle rounds the left
         * side; left-edge handle mirrors it.
         */
        private fun edgeCornerRadii(onRightEdge: Boolean, r: Float): FloatArray =
            if (onRightEdge) {
                floatArrayOf(r, r, 0f, 0f, 0f, 0f, r, r)
            } else {
                floatArrayOf(0f, 0f, r, r, r, r, 0f, 0f)
            }
    }
}
