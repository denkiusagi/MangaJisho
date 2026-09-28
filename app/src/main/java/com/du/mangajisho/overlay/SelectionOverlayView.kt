package com.du.mangajisho.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.os.Build
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowInsetsController
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

class SelectionOverlayView(context: Context) : View(context) {

    var onCancel: (() -> Unit)? = null
    var onConfirm: ((Rect) -> Unit)? = null

    /**
     * When false, no Confirm button is drawn and releasing a valid drag
     * calls [onConfirm] immediately.
     */
    var showConfirmButton: Boolean = true

    /**
     * When true (and [showConfirmButton] is true), a quick tap outside the
     * selection dismisses the overlay. Dragging still starts a new selection.
     */
    var tapOutsideToClose: Boolean = false

    private val density = resources.displayMetrics.density

    private val dimPaint = Paint().apply { color = 0x99000000.toInt() }
    private val clearPaint = Paint().apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
    }
    private val borderPaint = Paint().apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1.5f)
        color = 0xFF4CAF50.toInt()
        isAntiAlias = true
    }
    private val handlePaint = Paint().apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(3f)
        color = 0xFF4CAF50.toInt()
        isAntiAlias = true
    }
    private val buttonBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xCC000000.toInt() }
    private val buttonFgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = dp(2f)
    }
    private val confirmPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF4CAF50.toInt() }
    private val confirmTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        textSize = dp(14f)
    }
    private val cornerKnobPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0xFF4CAF50.toInt()
    }

    private val selection = Rect()
    private var hasSelection = false
    private var selecting = false

    // Corner resize: -1 = none, 0 = top-left, 1 = top-right,
    // 2 = bottom-left, 3 = bottom-right.
    private var resizingCorner = -1

    // Deferred drag start: a fresh touch waits for movement past touch slop
    // before becoming a new selection, so a plain tap can dismiss (when
    // enabled) instead of always destroying the current selection.
    private var pendingStart = false
    private var downX = 0f
    private var downY = 0f
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop

    // Last finger-following gesture-exclusion rects (coarse bucket), to avoid
    // re-sending identical rects to the window manager on every move event.
    private var lastExclusionTop = Int.MIN_VALUE
    private var lastExclusionBottom = Int.MIN_VALUE

    private val closeBtnRect = RectF()
    private val confirmBtnRect = RectF()

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val btnSize = dp(36f)
        closeBtnRect.set(
            width - btnSize - dp(16f), dp(16f),
            width - dp(16f), dp(16f) + btnSize
        )
        updateStaticExclusion()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        enterImmersiveSticky()
        updateStaticExclusion()
    }

    /**
     * Sticky immersive mode for the selection session: edge swipes are
     * delivered to this overlay (system bars only peek transiently) instead
     * of triggering back/home. Removed automatically with the view. This is
     * the primary back-gesture defense — exclusion rects below are capped at
     * 200dp per side and can only cover part of the edge.
     */
    private fun enterImmersiveSticky() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val controller = windowInsetsController
            if (controller != null) {
                controller.hide(WindowInsets.Type.systemBars())
                controller.systemBarsBehavior =
                    WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                return
            }
        }
        @Suppress("DEPRECATION")
        systemUiVisibility = (SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            or SYSTEM_UI_FLAG_FULLSCREEN
            or SYSTEM_UI_FLAG_HIDE_NAVIGATION
            or SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
            or SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            or SYSTEM_UI_FLAG_LAYOUT_STABLE)
    }

    /**
     * Static edge exclusion, installed before any touch can start (the system
     * decides edge-back at touch-down, so rects set during a drag arrive too
     * late for that same gesture). Full-height strips are passed; the system
     * honors the bottom 200dp per side. The finger-following update during a
     * drag covers the active region on top of this.
     */
    private fun updateStaticExclusion() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || width == 0 || height == 0) return
        val w = edgeExclusionWidth()
        lastExclusionTop = 0
        lastExclusionBottom = height
        systemGestureExclusionRects = listOf(
            Rect(0, 0, w, height),
            Rect(width - w, 0, width, height)
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()

        canvas.saveLayer(0f, 0f, w, h, null)
        canvas.drawRect(0f, 0f, w, h, dimPaint)

        if (hasSelection || selecting) {
            canvas.drawRect(
                selection.left.toFloat(), selection.top.toFloat(),
                selection.right.toFloat(), selection.bottom.toFloat(),
                clearPaint
            )
        }
        if (hasSelection || selecting) {
            val r = RectF(selection)
            canvas.drawRect(r, borderPaint)
            drawHandles(canvas, r)

            if (hasSelection && showConfirmButton) {
                val cw = dp(96f)
                val ch = dp(40f)
                val cx = width / 2f - cw / 2f
                val cy = (r.bottom + dp(16f)).coerceAtMost(h - ch - dp(24f))
                confirmBtnRect.set(cx, cy, cx + cw, cy + ch)
                val rb = RectF(confirmBtnRect)
                canvas.drawRoundRect(rb, dp(20f), dp(20f), confirmPaint)
                val textY = rb.centerY() - (confirmTextPaint.ascent() + confirmTextPaint.descent()) / 2f
                canvas.drawText("Confirm", rb.centerX(), textY, confirmTextPaint)
            } else {
                confirmBtnRect.setEmpty()
            }
        } else {
            confirmBtnRect.setEmpty()
        }
        canvas.restore()

        val cb = closeBtnRect
        canvas.drawCircle(cb.centerX(), cb.centerY(), cb.width() / 2f, buttonBgPaint)
        val pad = dp(12f)
        canvas.drawLine(cb.left + pad, cb.top + pad, cb.right - pad, cb.bottom - pad, buttonFgPaint)
        canvas.drawLine(cb.right - pad, cb.top + pad, cb.left + pad, cb.bottom - pad, buttonFgPaint)
    }

    private fun drawHandles(canvas: Canvas, r: RectF) {
        val len = dp(20f)
        canvas.drawLine(r.left, r.top, r.left + len, r.top, handlePaint)
        canvas.drawLine(r.left, r.top, r.left, r.top + len, handlePaint)
        canvas.drawLine(r.right - len, r.top, r.right, r.top, handlePaint)
        canvas.drawLine(r.right, r.top, r.right, r.top + len, handlePaint)
        canvas.drawLine(r.left, r.bottom - len, r.left, r.bottom, handlePaint)
        canvas.drawLine(r.left, r.bottom, r.left + len, r.bottom, handlePaint)
        canvas.drawLine(r.right - len, r.bottom, r.right, r.bottom, handlePaint)
        canvas.drawLine(r.right, r.bottom - len, r.right, r.bottom, handlePaint)
        // Filled knobs mark the corners as draggable resize targets.
        val knob = dp(5f)
        canvas.drawCircle(r.left, r.top, knob, cornerKnobPaint)
        canvas.drawCircle(r.right, r.top, knob, cornerKnobPaint)
        canvas.drawCircle(r.left, r.bottom, knob, cornerKnobPaint)
        canvas.drawCircle(r.right, r.bottom, knob, cornerKnobPaint)
    }

    /** Corner index under the touch, or -1 when none is near. */
    private fun findCorner(x: Float, y: Float): Int {
        if (!hasSelection) return -1
        val radius = dp(28f)
        val corners = arrayOf(
            selection.left.toFloat() to selection.top.toFloat(),
            selection.right.toFloat() to selection.top.toFloat(),
            selection.left.toFloat() to selection.bottom.toFloat(),
            selection.right.toFloat() to selection.bottom.toFloat()
        )
        corners.forEachIndexed { index, (cx, cy) ->
            if (abs(x - cx) <= radius && abs(y - cy) <= radius) return index
        }
        return -1
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val x = event.x
        val y = event.y
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (closeBtnRect.contains(x, y)) {
                    onCancel?.invoke()
                    return true
                }
                if (showConfirmButton && confirmBtnRect.contains(x, y)) {
                    onConfirm?.invoke(Rect(selection))
                    return true
                }
                val corner = findCorner(x, y)
                if (corner >= 0) {
                    resizingCorner = corner
                    pendingStart = false
                    selecting = false
                    return true
                }
                // Defer: a drag past touch slop becomes a new selection,
                // a plain tap may dismiss (when enabled) instead.
                pendingStart = true
                downX = x
                downY = y
                updateGestureExclusion(y)
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (resizingCorner >= 0) {
                    resizeCorner(resizingCorner, x, y)
                    updateGestureExclusion(y)
                    invalidate()
                    return true
                }
                if (pendingStart) {
                    if (abs(x - downX) > touchSlop || abs(y - downY) > touchSlop) {
                        pendingStart = false
                        selecting = true
                        selection.set(
                            min(downX, x).toInt(), min(downY, y).toInt(),
                            max(downX, x).toInt(), max(downY, y).toInt()
                        )
                        hasSelection = false
                        updateGestureExclusion(y)
                        invalidate()
                    }
                    return true
                }
                if (selecting) {
                    selection.set(
                        min(downX, x).toInt(), min(downY, y).toInt(),
                        max(downX, x).toInt(), max(downY, y).toInt()
                    )
                    updateGestureExclusion(y)
                    invalidate()
                }
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (resizingCorner >= 0) {
                    resizingCorner = -1
                    if (selection.width() > dp(4f) && selection.height() > dp(4f)) {
                        hasSelection = true
                    } else {
                        hasSelection = false
                        selection.setEmpty()
                    }
                    invalidate()
                    return true
                }
                if (pendingStart) {
                    pendingStart = false
                    if (event.actionMasked == MotionEvent.ACTION_UP &&
                        tapOutsideToClose && showConfirmButton
                    ) {
                        val inside = hasSelection && selection.contains(x.toInt(), y.toInt())
                        if (!inside) {
                            onCancel?.invoke()
                            return true
                        }
                    }
                    return true
                }
                if (selecting) {
                    selecting = false
                    if (selection.width() > dp(4f) && selection.height() > dp(4f)) {
                        hasSelection = true
                        if (!showConfirmButton && event.actionMasked == MotionEvent.ACTION_UP) {
                            onConfirm?.invoke(Rect(selection))
                            return true
                        }
                    } else {
                        hasSelection = false
                        selection.setEmpty()
                    }
                    invalidate()
                }
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun resizeCorner(corner: Int, x: Float, y: Float) {
        val minSize = dp(8f).toInt()
        val leftBound = 0
        val topBound = 0
        val rightBound = width
        val bottomBound = height
        when (corner) {
            0 -> {
                selection.left = x.toInt().coerceIn(leftBound, selection.right - minSize)
                selection.top = y.toInt().coerceIn(topBound, selection.bottom - minSize)
            }
            1 -> {
                selection.right = x.toInt().coerceIn(selection.left + minSize, rightBound)
                selection.top = y.toInt().coerceIn(topBound, selection.bottom - minSize)
            }
            2 -> {
                selection.left = x.toInt().coerceIn(leftBound, selection.right - minSize)
                selection.bottom = y.toInt().coerceIn(selection.top + minSize, bottomBound)
            }
            3 -> {
                selection.right = x.toInt().coerceIn(selection.left + minSize, rightBound)
                selection.bottom = y.toInt().coerceIn(selection.top + minSize, bottomBound)
            }
        }
    }

    /**
     * Opts the active drag region out of the system edge-back gesture so a
     * selection starting at the screen edge draws a rectangle instead of
     * triggering back. The system honors at most 200dp of vertical exclusion
     * per side, so a 200dp strip on each edge follows the finger; rects are
     * only re-sent when the finger moves to a new 24dp bucket. No-op below
     * API 29 (no gesture back exists there).
     */
    private fun updateGestureExclusion(touchY: Float) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || width == 0 || height == 0) return
        val halfH = (EXCLUSION_HEIGHT_DP * density / 2f).toInt()
        val cy = touchY.toInt().coerceIn(0, height)
        val top = (cy - halfH).coerceAtLeast(0)
        val bottom = (cy + halfH).coerceAtMost(height)
        // Coarse buckets: re-send only on noticeable movement.
        val bucketTop = top / EXCLUSION_BUCKET_PX
        val bucketBottom = bottom / EXCLUSION_BUCKET_PX
        if (bucketTop == lastExclusionTop && bucketBottom == lastExclusionBottom) return
        lastExclusionTop = bucketTop
        lastExclusionBottom = bucketBottom
        val w = edgeExclusionWidth()
        systemGestureExclusionRects = listOf(
            Rect(0, top, w, bottom),
            Rect(width - w, top, width, bottom)
        )
    }

    /** Width of the system back-gesture zone on each edge, in px. */
    private fun edgeExclusionWidth(): Int {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val insets = rootWindowInsets
                ?.getInsetsIgnoringVisibility(WindowInsets.Type.mandatorySystemGestures())
            if (insets != null && (insets.left > 0 || insets.right > 0)) {
                return max(insets.left, insets.right)
            }
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            @Suppress("DEPRECATION")
            val insets = rootWindowInsets?.mandatorySystemGestureInsets
            if (insets != null && (insets.left > 0 || insets.right > 0)) {
                return max(insets.left, insets.right)
            }
        }
        return (EDGE_FALLBACK_DP * density).toInt()
    }

    private fun dp(value: Float): Float = value * density

    companion object {
        private const val EXCLUSION_HEIGHT_DP = 200f
        private const val EXCLUSION_BUCKET_PX = 24
        private const val EDGE_FALLBACK_DP = 48f
    }
}