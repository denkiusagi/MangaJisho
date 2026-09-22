package com.du.mangajisho.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import kotlin.math.max
import kotlin.math.min

class SelectionOverlayView(context: Context) : View(context) {

    var onCancel: (() -> Unit)? = null
    var onConfirm: ((Rect) -> Unit)? = null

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

    private val selection = Rect()
    private var hasSelection = false
    private var selecting = false

    private val closeBtnRect = RectF()
    private val confirmBtnRect = RectF()

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val btnSize = dp(36f)
        closeBtnRect.set(
            width - btnSize - dp(16f), dp(16f),
            width - dp(16f), dp(16f) + btnSize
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
        if (hasSelection) {
            val r = RectF(selection)
            canvas.drawRect(r, borderPaint)
            drawHandles(canvas, r)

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
                if (confirmBtnRect.contains(x, y)) {
                    onConfirm?.invoke(Rect(selection))
                    return true
                }
                selecting = true
                selection.set(x.toInt(), y.toInt(), x.toInt(), y.toInt())
                hasSelection = false
                invalidate()
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (selecting) {
                    selection.left = min(selection.left, x.toInt())
                    selection.top = min(selection.top, y.toInt())
                    selection.right = max(selection.right, x.toInt())
                    selection.bottom = max(selection.bottom, y.toInt())
                    invalidate()
                }
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (selecting) {
                    selecting = false
                    if (selection.width() > dp(4f) && selection.height() > dp(4f)) {
                        hasSelection = true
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

    private fun dp(value: Float): Float = value * density
}