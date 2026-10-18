package app.mangajisho.overlay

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
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

class SelectionOverlayView(context: Context) : View(context) {

    var onCancel: (() -> Unit)? = null
    var onConfirm: ((Rect) -> Unit)? = null

    /**
     * Invoked by the full-screen button (left of the close X): take a
     * full-screen capture instead of a region. When set the button is drawn
     * (the Anki card-screenshot overlay and the plain OCR overlay alike).
     */
    var onFullScreenshot: (() -> Unit)? = null

    /**
     * Invoked on a double-tap anywhere that is not one of the drawn buttons —
     * including while a selection has been drawn but not confirmed. Only set
     * when the user's double-tap preference is on, which also switches the
     * tap-outside close into a deferred (double-tap-aware) mode: the first tap
     * waits one double-tap window before closing, so the two gestures can
     * never both fire.
     */
    var onDoubleTap: (() -> Unit)? = null

    /**
     * When false, no Confirm button is drawn and releasing a valid drag
     * calls [onConfirm] immediately.
     */
    var showConfirmButton: Boolean = true

    /** When true, draw the full-screen capture button next to the close X. */
    var showFullScreenshotButton: Boolean = false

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

    // Double-tap detection, hand-rolled to coexist with the deferred-drag
    // logic above (a GestureDetector would need the whole stream). The
    // previous quick tap's position/time is remembered; a second DOWN within
    // the double-tap window and slop of it fires [onDoubleTap] on UP. While
    // detection is live ([onDoubleTap] set), the tap-outside close defers one
    // double-tap window, giving the second tap the chance to arrive.
    private val doubleTapTimeout = ViewConfiguration.getDoubleTapTimeout().toLong()
    private val doubleTapSlop = ViewConfiguration.get(context).scaledDoubleTapSlop
    private var lastTapUpTime = 0L
    private var lastTapUpX = 0f
    private var lastTapUpY = 0f
    private var secondTapDown = false
    private var pendingClose: Runnable? = null

    private fun cancelPendingClose() {
        pendingClose?.let { removeCallbacks(it) }
        pendingClose = null
    }

    private val closeBtnRect = RectF()
    private val fullBtnRect = RectF()
    private val confirmBtnRect = RectF()
    // Reused in onDraw — allocating RectFs there is per-frame garbage.
    private val drawRect = RectF()

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val btnSize = dp(36f)
        closeBtnRect.set(
            width - btnSize - dp(16f), dp(16f),
            width - dp(16f), dp(16f) + btnSize
        )
        // Full-screen capture button sits immediately left of the close X.
        val fullRight = closeBtnRect.left - dp(12f)
        fullBtnRect.set(fullRight - btnSize, dp(16f), fullRight, dp(16f) + btnSize)
        // Opt the whole picker out of the OS back gesture: a selection drag
        // frequently starts at the screen edge, and without this the OS claims
        // the touch as edge-back before it reaches us. The system normally caps
        // the exclusion to 200dp per edge, but that cap is lifted while the
        // system bars are stickily hidden (see [suppressSystemGestures]), which
        // this view enters while it is up — so the whole edge is protected.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            systemGestureExclusionRects = listOf(Rect(0, 0, w, h))
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        savedSystemUiVisibility = systemUiVisibility
        suppressSystemGestures(true)
    }

    override fun onDetachedFromWindow() {
        cancelPendingClose()
        secondTapDown = false
        suppressSystemGestures(false)
        super.onDetachedFromWindow()
    }

    /**
     * Enters/exits sticky immersive mode so the OS back gesture cannot claim a
     * selection drag that starts at a screen edge.
     *
     * Hiding the navigation bar is what lifts the system's 200dp cap on
     * [systemGestureExclusionRects] (the cap only applies while the bars are
     * visible); with the cap gone the full-screen exclusion set in
     * [onSizeChanged] blocks the edge-back gesture anywhere along the edge. In
     * sticky mode the bars come back transiently on a swipe from the bottom,
     * and are restored when the picker is dismissed. This is the same approach
     * drawing/game apps use for edge interactions; the picker is modal, so
     * losing the back gesture for its duration is intended.
     *
     * Uses the legacy system-UI flags rather than [windowInsetsController]:
     * the overlay window is not focusable, so the controller path is not
     * reliably honoured, while the flags are applied by the window manager for
     * whichever window owns them (both the accessibility overlay and the in-app
     * activity window).
     */
    @Suppress("DEPRECATION")
    /** Window flags as they were before immersive suppression (L29 restore). */
    private var savedSystemUiVisibility = -1

    private fun suppressSystemGestures(suppress: Boolean) {
        if (suppress) {
            systemUiVisibility = View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
        } else {
            // Restore what the host window had before we entered, not the
            // blanket SYSTEM_UI_FLAG_VISIBLE — the picker can be attached from
            // the in-app activity (which may itself be immersive) and the
            // on/off cycle must round-trip, not overwrite.
            systemUiVisibility = savedSystemUiVisibility
        }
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
            val r = drawRect
            r.set(selection)
            canvas.drawRect(r, borderPaint)
            drawHandles(canvas, r)

            if (hasSelection && showConfirmButton) {
                val cw = dp(96f)
                val ch = dp(40f)
                val cx = width / 2f - cw / 2f
                val cy = (r.bottom + dp(16f)).coerceAtMost(h - ch - dp(24f))
                confirmBtnRect.set(cx, cy, cx + cw, cy + ch)
                canvas.drawRoundRect(confirmBtnRect, dp(20f), dp(20f), confirmPaint)
                val textY = confirmBtnRect.centerY() -
                        (confirmTextPaint.ascent() + confirmTextPaint.descent()) / 2f
                canvas.drawText("Confirm", confirmBtnRect.centerX(), textY, confirmTextPaint)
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

        if (showFullScreenshotButton) {
            val fb = fullBtnRect
            canvas.drawCircle(fb.centerX(), fb.centerY(), fb.width() / 2f, buttonBgPaint)
            // Four corner brackets = "capture the whole screen".
            val inset = dp(11f)
            val arm = dp(6f)
            val l = fb.left + inset
            val t = fb.top + inset
            val r = fb.right - inset
            val b = fb.bottom - inset
            canvas.drawLine(l, t, l + arm, t, buttonFgPaint)
            canvas.drawLine(l, t, l, t + arm, buttonFgPaint)
            canvas.drawLine(r, t, r - arm, t, buttonFgPaint)
            canvas.drawLine(r, t, r, t + arm, buttonFgPaint)
            canvas.drawLine(l, b, l + arm, b, buttonFgPaint)
            canvas.drawLine(l, b, l, b - arm, buttonFgPaint)
            canvas.drawLine(r, b, r - arm, b, buttonFgPaint)
            canvas.drawLine(r, b, r, b - arm, buttonFgPaint)
        }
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
                // A second DOWN within the double-tap window of the previous
                // quick tap is that tap's second half: cancel the deferred
                // single-tap close (if any) and fire on UP.
                secondTapDown = onDoubleTap != null &&
                    lastTapUpTime != 0L &&
                    event.eventTime - lastTapUpTime <= doubleTapTimeout &&
                    abs(x - lastTapUpX) <= doubleTapSlop &&
                    abs(y - lastTapUpY) <= doubleTapSlop
                if (secondTapDown) cancelPendingClose()
                if (showFullScreenshotButton && fullBtnRect.contains(x, y)) {
                    secondTapDown = false
                    cancelPendingClose()
                    onFullScreenshot?.invoke()
                    return true
                }
                if (closeBtnRect.contains(x, y)) {
                    secondTapDown = false
                    cancelPendingClose()
                    onCancel?.invoke()
                    return true
                }
                if (showConfirmButton && confirmBtnRect.contains(x, y)) {
                    secondTapDown = false
                    cancelPendingClose()
                    onConfirm?.invoke(Rect(selection))
                    return true
                }
                val corner = findCorner(x, y)
                if (corner >= 0) {
                    secondTapDown = false
                    cancelPendingClose()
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
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (resizingCorner >= 0) {
                    resizeCorner(resizingCorner, x, y)
                    invalidate()
                    return true
                }
                if (pendingStart) {
                    if (abs(x - downX) > touchSlop || abs(y - downY) > touchSlop) {
                        pendingStart = false
                        // Movement: this stream is a new selection, not the
                        // second half of a double-tap, and the earlier tap's
                        // deferred close is superseded by the drag.
                        secondTapDown = false
                        cancelPendingClose()
                        selecting = true
                        selection.set(
                            min(downX, x).toInt(), min(downY, y).toInt(),
                            max(downX, x).toInt(), max(downY, y).toInt()
                        )
                        hasSelection = false
                        invalidate()
                    }
                    return true
                }
                if (selecting) {
                    selection.set(
                        min(downX, x).toInt(), min(downY, y).toInt(),
                        max(downX, x).toInt(), max(downY, y).toInt()
                    )
                    invalidate()
                }
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (secondTapDown) {
                    secondTapDown = false
                    if (event.actionMasked == MotionEvent.ACTION_UP) {
                        lastTapUpTime = 0L
                        onDoubleTap?.invoke()
                    }
                    return true
                }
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
                    if (event.actionMasked == MotionEvent.ACTION_UP) {
                        // Remember this tap for the double-tap pairing.
                        lastTapUpTime = event.eventTime
                        lastTapUpX = x
                        lastTapUpY = y
                        if (tapOutsideToClose && showConfirmButton) {
                            val inside =
                                hasSelection && selection.contains(x.toInt(), y.toInt())
                            if (!inside) {
                                if (onDoubleTap != null) {
                                    // Defer one double-tap window: if a second
                                    // tap arrives it becomes the full-screen
                                    // double-tap instead of the close.
                                    val close = Runnable {
                                        pendingClose = null
                                        onCancel?.invoke()
                                    }
                                    pendingClose = close
                                    postDelayed(close, doubleTapTimeout)
                                } else {
                                    onCancel?.invoke()
                                    return true
                                }
                            }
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

    private fun dp(value: Float): Float = value * density
}