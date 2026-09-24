package com.du.mangajisho.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.text.method.ScrollingMovementMethod
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.webkit.WebView
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.du.mangajisho.webview.DictionaryWebViewClient
import com.du.mangajisho.webview.PopupHistory
import com.du.mangajisho.webview.RESULT_BASE_URL
import kotlin.math.abs

/**
 * Dictionary popup: a header (grabber on top, back button on the left, close X
 * on the right) that is draggable, the raw OCR result text for testing, and a
 * WebView rendering the Yomitan-style result HTML (see ResultPageBuilder).
 * Hosted as a `TYPE_ACCESSIBILITY_OVERLAY` window by the accessibility service,
 * either as a floating window or a full-width bottom sheet.
 *
 * Tapping an internal "see also" link loads that term's results into the same
 * view and pushes the current page onto a local back-stack; the top-left back
 * button pops the stack (local back behavior, no JavaScript involved).
 */
class DictionaryPopupView(context: Context) : LinearLayout(context) {

    var onClose: (() -> Unit)? = null
    var onBack: (() -> Unit)? = null
    var onDrag: ((deltaX: Int, deltaY: Int) -> Unit)? = null
    var onDragEnd: (() -> Unit)? = null

    /** Fired when an internal dictionary link is tapped; host loads the term. */
    var onLookupTerm: ((String) -> Unit)? = null

    private val webView: WebView
    private val ocrTextView: TextView
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val history = PopupHistory()

    private var downRawX = 0f
    private var downRawY = 0f
    private var dragging = false

    init {
        orientation = VERTICAL
        setBackgroundColor(BACKGROUND_COLOR)

        val header = buildHeader()
        addView(header, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        ocrTextView = buildOcrTextView()
        addView(ocrTextView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        webView = buildWebView()
        addView(webView, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
    }

    /** Shows the exact OCR output at the top of the window (for testing). */
    fun setOcrText(text: String) {
        ocrTextView.text = "OCR: $text"
        ocrTextView.visibility = if (text.isBlank()) View.GONE else View.VISIBLE
    }

    private fun buildOcrTextView(): TextView = TextView(context).apply {
        typeface = Typeface.MONOSPACE
        textSize = 13f
        setTextColor(Color.WHITE)
        setBackgroundColor(OCR_BG_COLOR)
        setPadding(dp(12), dp(8), dp(12), dp(8))
        setTextIsSelectable(true)
        movementMethod = ScrollingMovementMethod()
        setMaxHeight(dp(160))
        visibility = View.GONE
    }

    private fun buildHeader(): View {
        val container = LinearLayout(context).apply {
            orientation = VERTICAL
            setBackgroundColor(HEADER_COLOR)
        }

        // Grabber bar at the top.
        val grabber = View(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpF(2)
                setColor(GRABBER_COLOR)
            }
        }
        container.addView(
            grabber,
            LinearLayout.LayoutParams(dp(36), dp(4)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = dp(6)
                bottomMargin = dp(6)
            }
        )

        // Header row: back | title | close.
        val row = FrameLayout(context)

        val back = TextView(context).apply {
            text = "←"
            setTextColor(Color.WHITE)
            textSize = 18f
            gravity = Gravity.CENTER
            isClickable = true
            setOnClickListener { onBack?.invoke() }
        }
        row.addView(
            back,
            FrameLayout.LayoutParams(
                dp(44),
                FrameLayout.LayoutParams.MATCH_PARENT,
                Gravity.START or Gravity.CENTER_VERTICAL
            )
        )

        val title = TextView(context).apply {
            text = "MangaJisho"
            setTextColor(Color.WHITE)
            textSize = 14f
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(48), 0, dp(48), 0)
        }
        row.addView(
            title,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        val close = TextView(context).apply {
            text = "✕"
            setTextColor(Color.WHITE)
            textSize = 18f
            gravity = Gravity.CENTER
            isClickable = true
            setOnClickListener { onClose?.invoke() }
        }
        row.addView(
            close,
            FrameLayout.LayoutParams(
                dp(44),
                FrameLayout.LayoutParams.MATCH_PARENT,
                Gravity.END or Gravity.CENTER_VERTICAL
            )
        )

        container.addView(row, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, dp(40)))

        container.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    dragging = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val deltaX = (event.rawX - downRawX).toInt()
                    val deltaY = (event.rawY - downRawY).toInt()
                    if (!dragging &&
                        (abs(event.rawX - downRawX) > touchSlop || abs(event.rawY - downRawY) > touchSlop)
                    ) {
                        dragging = true
                    }
                    if (dragging) {
                        onDrag?.invoke(deltaX, deltaY)
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (dragging) {
                        onDragEnd?.invoke()
                    }
                    true
                }
                else -> false
            }
        }
        return container
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun buildWebView(): WebView = WebView(context).apply {
        webViewClient = DictionaryWebViewClient(
            onInternalLookup = { onLookupTerm?.invoke(it) },
            onExternalLink = { url ->
                runCatching {
                    context.startActivity(
                        Intent(Intent.ACTION_VIEW, Uri.parse(url))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                }
            }
        )
        settings.javaScriptEnabled = false
        settings.textZoom = 100
        setBackgroundColor(BACKGROUND_COLOR)
    }

    fun loadHtml(html: String) {
        history.show(html)
        webView.loadDataWithBaseURL(RESULT_BASE_URL, html, "text/html", "utf-8", null)
    }

    /** Pops the local back-stack; false when there is no previous page. */
    fun goBack(): Boolean {
        val previous = history.goBack() ?: return false
        webView.loadDataWithBaseURL(RESULT_BASE_URL, previous, "text/html", "utf-8", null)
        return true
    }

    fun clear() {
        history.clear()
        webView.loadUrl("about:blank")
    }

    fun destroy() {
        try {
            webView.stopLoading()
            webView.loadUrl("about:blank")
            webView.destroy()
        } catch (_: Exception) {
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun dpF(value: Int): Float = value * resources.displayMetrics.density

    companion object {
        private const val BACKGROUND_COLOR = 0xFF1E1E1E.toInt()
        private const val HEADER_COLOR = 0xFF2D2D2D.toInt()
        private const val OCR_BG_COLOR = 0xFF262626.toInt()
        private const val GRABBER_COLOR = 0xFF5A5A5A.toInt()
    }
}