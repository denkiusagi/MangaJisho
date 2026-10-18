package app.mangajisho.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.util.AttributeSet
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import kotlin.math.abs

/**
 * Floating OCR handle: a small dark shape parked flush against the screen
 * edge. The [Shape] picks the outline — [Shape.SQUARE] shows a viewfinder/lines
 * glyph (tap opens the screen-area selector), [Shape.SLIM] is a narrow 1:3
 * pill carrying only a grabber line. While the selector is active the square
 * handle shows an eye / eye-crossed glyph (tap hides and re-shows the
 * selector); the slim handle has no room for that and keeps its grabber.
 *
* Parked, only the outer side (away from the edge) is rounded; the edge-facing
     * side stays flat like a tab. Being dragged, the whole handle rounds into a
     * circle instead — it is no longer a tab on an edge but something held in the
     * hand, and half-rounded would look like a rendering bug mid-screen. The host
     * service widens the window to a square for the drag so the circle has room to
     * be a circle (see `showSideTab`). Drag repositions (snapped to the nearer edge
     * on release by the host service).
     *
     * A slim handle is a narrow target, so the gestures are tuned for grabbing
     * rather than for a comfortable long press: see [dragSlop] and
     * [longPressTimeoutMs].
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

    /**
     * Handle outline. The size preference is always the **height**; the width
     * follows from the shape ([widthFor]), so switching shape keeps the tab the
     * same height as the rest of its options.
     */
    enum class Shape {
        /** Square handle with the viewfinder / eye glyph. */
        SQUARE,

        /** Narrow 1:3 pill with just a grabber line. */
        SLIM;

        /** Window width for this shape at a given height ([sizePx]). */
        fun widthFor(sizePx: Int): Int = when (this) {
            SQUARE -> sizePx
            SLIM -> (sizePx / SLIM_WIDTH_DIVISOR).coerceAtLeast(1)
        }
    }

    var onTap: (() -> Unit)? = null
    var onDrag: ((deltaX: Int, deltaY: Int) -> Unit)? = null
    var onDragEnd: (() -> Unit)? = null

    /**
     * Fired the moment a finger lands, before any movement.
     *
     * The host uses it to switch the window to its dragged geometry (a square
     * that fits the circle glyph) while nothing is moving yet. Doing that on the
     * first MOVE instead put a window resize — relayout, new surface buffer and
     * a gesture-exclusion update — between the finger moving and the handle
     * moving with it, which is exactly the delay a drag cannot hide: everything
     * after it tracks the finger perfectly. At press time the finger is resting
     * and the drawn shape does not change (only the drag draws the circle), so
     * the cost is invisible.
     */
    var onPress: (() -> Unit)? = null

    /**
     * Fired when the handle is held down without moving (source detection).
     *
     * Delivered through a posted runnable rather than a GestureDetector so it
     * composes with the manual tap/drag discrimination below instead of
     * competing with it — a long press that turns into a drag must not also fire.
     *
     * Off unless [longPressEnabled] says otherwise: it opens a full-screen
     * card, which is a diagnostic, not something a handle should do by
     * accident while you are trying to drag a narrow target.
     */
    var onLongPress: (() -> Unit)? = null

    /**
     * Whether a held finger may fire [onLongPress]. Ignored when off — the
     * runnable is not even posted, so a hold costs nothing.
     */
    var longPressEnabled: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            if (!value) removeCallbacks(longPressRunnable)
        }

    private val density = resources.displayMetrics.density
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop

    /**
     * Movement needed to start a drag, in px.
     *
     * Smaller than [touchSlop] on purpose. [touchSlop] is ~8dp (28px on a 3.5
     * density screen), which on a slim handle is over half its width: the tab
     * would visibly refuse to move for the first finger movement and read as
     * lag. A handle is not a scrolling list, so nothing is gained by waiting
     * out the full slop — only a tap/drag misjudgement, and a couple of dp of
     * finger travel is enough to tell those apart.
     */
    private val dragSlop = minOf(touchSlop, (DRAG_SLOP_DP * density).toInt())

    /**
     * How long a hold must last before it counts as a long press, if long
     * presses are enabled at all ([longPressEnabled]). Longer than the platform
     * default because the handle is a small target and dragging is its primary
     * gesture, while the long press opens a full-screen card that also tears the
     * handle's window down and back up under the finger, killing any drag in
     * progress. Dragging gets to win.
     */
    private val longPressTimeoutMs =
        maxOf(ViewConfiguration.getLongPressTimeout().toLong(), LONG_PRESS_MS)
    private var onRightEdge = true
    private var shape = Shape.SQUARE
    private val background = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        setColor(BACKGROUND_COLOR)
    }
    private val eyePath = android.graphics.Path()
    // Reused by applyBackgroundShape, which runs on every drag MOVE frame.
    private val shapeRect = RectF()
    private val cornerTemps = FloatArray(8)
    private val glyphPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = GLYPH_COLOR
        style = Paint.Style.STROKE
        strokeWidth = STROKE_DP * density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val grabberPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = GLYPH_COLOR
        style = Paint.Style.STROKE
        strokeWidth = GRABBER_STROKE_DP * density
        strokeCap = Paint.Cap.ROUND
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

    init {
        applyBackgroundShape()
    }

    /** Switches the glyph (OCR viewfinder vs eye / eye-crossed toggle). */
    fun setMode(mode: Mode) {
        if (this.mode == mode) return
        this.mode = mode
        applyBackgroundShape()
        invalidate()
    }

    /** Which edge this handle is parked against. */
    fun isOnRightEdge(): Boolean = onRightEdge

    /**
     * Width the window should rest at: the 1:3 pill while the grabber is up, the
     * full square while an eye glyph is (they have no room in a pill).
     *
     * The host asks for this rather than recomputing it from the shape, so
     * "what this handle looks like when parked" is decided in exactly one place
     * — the same rule [applyBackgroundShape] draws from. Deriving it from the
     * shape alone is what made a drag that started in the eye state snap back to
     * a pill-sized window with the eye still in it.
     */
    fun restingWidth(): Int = when {
        shape == Shape.SLIM && mode == Mode.OCR -> shape.widthFor(height)
        else -> height
    }

    /**
     * Switches the handle outline. The window size belongs to the host, so this
     * only re-shapes what is drawn inside it.
     */
    fun setShape(shape: Shape) {
        if (this.shape == shape) return
        this.shape = shape
        applyBackgroundShape()
        invalidate()
    }

    /**
     * Which screen edge the handle is parked against. Only the outer side
     * (away from the edge) is rounded; the edge-facing side stays flat.
     */
    fun setEdge(onRightEdge: Boolean) {
        if (this.onRightEdge == onRightEdge) return
        this.onRightEdge = onRightEdge
        applyBackgroundShape()
        invalidate()
    }

/**
     * Positions and shapes the handle's background, returning the rect it
     * occupies.
 *
 * The window is deliberately wider than the handle at times — the host widens
 * it on press so the drag circle fits, and again for the eye glyphs — so the
 * outline is **not** drawn to the window bounds. It is drawn centred, which
 * keeps it exactly where it already was when a window grew around it (the host
 * widens around the handle's centre) and is identical to filling the window
 * once the window is back to the resting size. Drawing to the bounds instead is
 * what made a slim handle flash into a big rounded blob the instant it was
 * pressed.
 *
 * While a selection session is up the handle fills the window again: the eye
 * glyphs need the room, and the eye is the hide/re-show toggle, so it gets the
 * full square for as long as it is live.
 *
 * Parked, only the outer side is rounded; the edge-facing side stays flat so
 * the handle sits flush against the screen. Dragged, the handle is a circle on
 * every side, whichever glyph it is carrying.
 */
private fun applyBackgroundShape(): RectF {
    val drawnWidth = when {
        // Picked up: the window is the square the drag circle needs, and the
        // handle fills it.
        dragging -> width
        // Parked, a slim handle is the pill — unless an eye glyph is up, which
        // has no room in one, so the eye gets the full square.
        shape == Shape.SLIM && mode == Mode.OCR -> shape.widthFor(height).coerceAtMost(width)
        else -> width
    }
    val left = (width - drawnWidth) / 2
    background.setBounds(left, 0, left + drawnWidth, height)
    val rect = shapeRect
    rect.set(left.toFloat(), 0f, (left + drawnWidth).toFloat(), height.toFloat())
    val shortSide = minOf(rect.width(), rect.height())
    if (dragging) {
        // A picked-up handle is a circle on every side: it is no longer a tab
        // hanging off an edge, and keeping one flat side would read as a bug
        // mid-screen.
        background.cornerRadius = shortSide / 2f
    } else {
        // Proportional to the handle's short side rather than a fixed dp value:
        // the same roundness the square handle has (14dp on 48dp) on a slim
        // one, where a fixed radius is wider than half the pill and turns the
        // outer end into a full semicircular cap — which shifts the drawn mass
        // and makes a centred grabber look off-centre however exact its x is.
        background.cornerRadii = edgeCornerRadii(
            onRightEdge,
            (shortSide * CORNER_RADIUS_RATIO).coerceAtMost(shortSide / 2f),
            cornerTemps
        )
    }
    return rect
}

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        applyBackgroundShape()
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
        val rect = applyBackgroundShape()
        val w = rect.width()
        val h = rect.height()
        background.draw(canvas)
        if (shape == Shape.SLIM && mode == Mode.OCR) {
            // The slim pill has no room for the scan-frame / eye glyphs, so it
            // carries only the grabber — which is also the honest icon for a
            // handle whose whole job is being dragged along the edge.
            drawGrabber(canvas, rect, w, h)
            return
        }
        when (mode) {
            Mode.OCR -> drawOcrGlyph(canvas, w, h)
            Mode.EYE -> drawEyeGlyph(canvas, w, h, crossed = false)
            Mode.EYE_OFF -> drawEyeGlyph(canvas, w, h, crossed = true)
        }
    }

    /**
     * Grabber glyph: one short, thick vertical line — the handle's axis runs
     * along the screen edge, so the line does too. It gets its own paint
     * because it is the only glyph without a frame to sit in, and at the
     * outline weight of the other glyphs it all but disappears in a 12dp-wide
     * pill.
     *
     * Parked, it sits closer to the screen edge than the geometric centre of the
     * handle, mirrored per edge so it is always the same distance from the
     * screen: on a handle this narrow the rounded outer end reads as the body of
     * the tab, so the centre of the bounding box looks like the line is drifting
     * away from the edge. Picked up, the handle is a circle centred in its
     * window and so is the line.
     */
    private fun drawGrabber(canvas: Canvas, rect: RectF, w: Float, h: Float) {
        val half = (h * GRABBER_LENGTH_FRACTION) / 2f
        val cx = when {
            dragging -> rect.centerX()
            onRightEdge -> rect.right - w * GRABBER_EDGE_BIAS
            else -> rect.left + w * GRABBER_EDGE_BIAS
        }
        canvas.drawLine(cx, h / 2f - half, cx, h / 2f + half, grabberPaint)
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
        // Almond outline via two quadratic curves. The Path is reused per draw
        // — this runs on every frame while a drag moves the handle.
        eyePath.reset()
        eyePath.moveTo(cx - halfW, cy)
        eyePath.quadTo(cx, cy - halfH * 2f, cx + halfW, cy)
        eyePath.quadTo(cx, cy + halfH * 2f, cx - halfW, cy)
        eyePath.close()
        canvas.drawPath(eyePath, glyphPaint)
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
                onPress?.invoke()
                if (longPressEnabled) postDelayed(longPressRunnable, longPressTimeoutMs)
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                val deltaX = (event.rawX - downRawX).toInt()
                val deltaY = (event.rawY - downRawY).toInt()
                if (!dragging &&
                    (abs(event.rawX - downRawX) > dragSlop || abs(event.rawY - downRawY) > dragSlop)
                ) {
                    dragging = true
                    removeCallbacks(longPressRunnable)
                    applyBackgroundShape()
                    invalidate()
                }
                if (dragging) {
                    onDrag?.invoke(deltaX, deltaY)
                }
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(longPressRunnable)
                if (dragging) {
                    dragging = false
                    applyBackgroundShape()
                    invalidate()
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

        /**
         * Corner radius as a fraction of the handle's short side — 14dp on the
         * 48dp square handle, and proportionally smaller on a slim one.
         */
        private const val CORNER_RADIUS_RATIO = 14f / 48f
        private const val STROKE_DP = 2f
        /** The grabber is drawn heavier than the outlined glyphs. */
        private const val GRABBER_STROKE_DP = 3.5f
        private const val GLYPH_INSET_DP = 12f
        private const val BRACKET_ARM_DP = 6f

        /** Grabber line length as a fraction of the handle's height. */
        private const val GRABBER_LENGTH_FRACTION = 0.4f

        /**
         * How far across the handle the grabber sits, as a fraction of its
         * width, measured from the screen edge (see [drawGrabber]).
         */
        private const val GRABBER_EDGE_BIAS = 0.35f

        /** Movement that starts a drag, in dp (see [SideTabView.dragSlop]). */
        private const val DRAG_SLOP_DP = 4f

        /** Hold time that counts as a long press, in ms. */
        private const val LONG_PRESS_MS = 700L

        /** Default side length of the square handle, in dp. */
        const val SIZE_DP = 48

        /** [Shape.SLIM] is one third as wide as it is tall. */
        private const val SLIM_WIDTH_DIVISOR = 3

        /** Persisted ids for [Shape]; unknown/absent values fall back to SQUARE. */
        const val SHAPE_SQUARE = "square"
        const val SHAPE_SLIM = "slim"

        /** Resolves a persisted [Shape] id, defaulting to [Shape.SQUARE]. */
        fun shapeFor(id: String?): Shape = if (id == SHAPE_SLIM) Shape.SLIM else Shape.SQUARE

        /** The persisted id of this shape. */
        fun idOf(shape: Shape): String = when (shape) {
            Shape.SQUARE -> SHAPE_SQUARE
            Shape.SLIM -> SHAPE_SLIM
        }

        /**
         * Corner radii with only the outer side rounded: [top-left, top-right,
         * bottom-right, bottom-left] pairs. Right-edge handle rounds the left
         * side; left-edge handle mirrors it. Written into a reused array —
         * this runs per drag MOVE frame.
         */
        fun edgeCornerRadii(onRightEdge: Boolean, r: Float, out: FloatArray): FloatArray {
            if (onRightEdge) {
                out[0] = r; out[1] = r; out[2] = 0f; out[3] = 0f
                out[4] = 0f; out[5] = 0f; out[6] = r; out[7] = r
            } else {
                out[0] = 0f; out[1] = 0f; out[2] = r; out[3] = r
                out[4] = r; out[5] = r; out[6] = 0f; out[7] = 0f
            }
            return out
        }
    }
}
