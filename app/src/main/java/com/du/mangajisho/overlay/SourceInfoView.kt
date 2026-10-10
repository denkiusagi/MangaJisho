package com.du.mangajisho.overlay

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.os.SystemClock
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.du.mangajisho.R
import com.du.mangajisho.source.MangaSourceInfo
import com.du.mangajisho.ui.theme.PopupPalette

/**
 * Compact card that shows what source detection found in the app in front of
 * the user: the manga title, the chapter, and which reader it came from.
 *
 * This is the visible feedback for [com.du.mangajisho.source.SourceManager]
 * and doubles as its test surface — long-pressing the side tab runs a
 * detection and opens this, so a failed or misread extraction is obvious
 * without going through OCR or Anki.
 *
 * Follows the app theme via [palette] (same as [SourcePromptView]); tapping the
 * scrim or the close button dismisses it.
 */
class SourceInfoView(
    context: Context,
    private val palette: PopupPalette = PopupPalette.DEFAULT
) : FrameLayout(context) {

    var onClose: (() -> Unit)? = null

    private lateinit var titleLine: TextView
    private lateinit var chapterLine: TextView
    private lateinit var pageLine: TextView
    private lateinit var appLine: TextView

    /** When this window went up, for the dismiss grace window. */
    private var attachedAtUptimeMs = 0L

    init {
        setBackgroundColor(palette.scrim)
        isClickable = true
        setOnTouchListener { _, event ->
            // Swallow the tail of the gesture that opened this card.
            if (SystemClock.uptimeMillis() - attachedAtUptimeMs < DISMISS_GRACE_MS) {
                true
            } else {
                false
            }
        }
        setOnClickListener { onClose?.invoke() }

        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(16f)
                setColor(palette.actionBackground)
            }
            setPadding(dp(20f).toInt(), dp(14f).toInt(), dp(20f).toInt(), dp(8f).toInt())
            isClickable = true
        }

        val header = FrameLayout(context)
        val heading = TextView(context).apply {
            text = "Detected source"
            setTextColor(palette.text)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        }
        header.addView(
            heading,
            LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL }
        )
        val close = ImageView(context).apply {
            setImageResource(R.drawable.ic_close_rounded_24)
            setColorFilter(palette.icon)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            contentDescription = "Close"
            isClickable = true
            isFocusable = true
            setOnClickListener { onClose?.invoke() }
        }
        header.addView(
            close,
            LayoutParams(dp(36f).toInt(), dp(36f).toInt())
                .apply { gravity = Gravity.END or Gravity.CENTER_VERTICAL }
        )
        card.addView(header)

        val body = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(4f).toInt(), 0, dp(10f).toInt())
        }

        titleLine = addLine(body, 20f, palette.text, TEXT_STYLE_BOLD)
        chapterLine = addLine(body, 16f, palette.text, TEXT_STYLE_NORMAL)
        pageLine = addLine(body, 14f, palette.hint, TEXT_STYLE_NORMAL).apply {
            setPadding(0, dp(4f).toInt(), 0, 0)
        }
        appLine = addLine(body, 12f, palette.hint, TEXT_STYLE_NORMAL).apply {
            setPadding(0, dp(10f).toInt(), 0, 0)
        }

        card.addView(
            body,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        addView(
            card,
            LayoutParams(cardWidthPx(), ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { gravity = Gravity.CENTER }
        )

        // This card is opened by a long press on the side tab, so the finger is
        // still down when it appears and lifting it releases over this window.
        // Without the grace window that lift reads as "tap outside to dismiss"
        // and the card vanishes the instant it is shown. A short window is
        // imperceptible to a user and costs nothing.
        attachedAtUptimeMs = SystemClock.uptimeMillis()
    }

    /** Fills the card in. A null [info] reports "nothing recognised" instead. */
    fun bind(info: MangaSourceInfo?, status: String) {
        titleLine.text = info?.mangaTitle?.takeIf { it.isNotBlank() } ?: status
        chapterLine.setLine(info, info?.chapterLabel)
        pageLine.setLine(info, info?.pageLabel?.let { "Page $it" })
        appLine.setLine(info, info?.appLabel?.takeIf { it.isNotBlank() }?.let { "From $it" })
    }

    /** Hides the line entirely when there is nothing to say, so the card does not
     *  show an empty gap where a value would have been. */
    private fun TextView.setLine(info: MangaSourceInfo?, value: String?) {
        val text = info?.let { value }.orEmpty()
        this.text = text
        visibility = if (text.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun addLine(parent: LinearLayout, sp: Float, color: Int, style: Int): TextView {
        val view = TextView(context).apply {
            setTextColor(color)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
            typeface = Typeface.create(typeface, style)
            maxLines = 3
            ellipsize = TextUtils.TruncateAt.END
        }
        parent.addView(
            view,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )
        return view
    }

    /**
     * The card is `WRAP_CONTENT`, so a two-word title would collapse into a
     * narrow strip. It takes most of the screen width, clamped so it still
     * looks deliberate on a tablet.
     */
    private fun cardWidthPx(): Int {
        val screen = resources.displayMetrics.widthPixels
        return (screen * WIDTH_FRACTION).toInt()
            .coerceIn(dp(MIN_WIDTH_DP).toInt(), dp(MAX_WIDTH_DP).toInt())
    }

    private fun dp(value: Float): Float = value * resources.displayMetrics.density

    private companion object {
        const val WIDTH_FRACTION = 0.88f
        const val MIN_WIDTH_DP = 280f
        const val MAX_WIDTH_DP = 520f
        const val TEXT_STYLE_NORMAL = Typeface.NORMAL
        const val TEXT_STYLE_BOLD = Typeface.BOLD

        /**
         * How long after appearing this card refuses to be dismissed by a tap.
         * It is opened from a long press, so the finger is still down when it
         * shows and the lift would otherwise read as a tap on the scrim.
         */
        const val DISMISS_GRACE_MS = 600L
    }
}