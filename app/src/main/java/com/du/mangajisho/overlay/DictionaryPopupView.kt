package com.du.mangajisho.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.webkit.WebView
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import com.du.mangajisho.R
import com.du.mangajisho.webview.DictionaryWebViewClient
import com.du.mangajisho.webview.PopupHistory
import com.du.mangajisho.webview.RESULT_BASE_URL
import kotlin.math.abs

/**
 * Dictionary popup: a compact header row (back arrow left, drag grabber
 * centered, close X right — all on one vertical line) that is draggable, the
 * interactive OCR text field (see [OcrSelectionView]) and a WebView rendering the Yomitan-style result HTML
 * (see ResultPageBuilder). Hosted as a `TYPE_ACCESSIBILITY_OVERLAY` window by
 * the accessibility service, either as a floating window or a full-width bottom
 * sheet.
 *
 * The OCR field lets the user choose where a word begins (tap a character or
 * drag the underline bar) or fix the text (long-press to edit); the host runs
 * the lookup, finds the word end and highlights the matched span. Tapping an
 * internal "see also" link loads that term's results into the same view and
 * pushes the current page onto a local back-stack; the top-left back button
 * pops the stack (local back behavior, no JavaScript involved).
 */
class DictionaryPopupView(context: Context) : LinearLayout(context) {

    var onClose: (() -> Unit)? = null
    var onBack: (() -> Unit)? = null
    var onDrag: ((deltaX: Int, deltaY: Int) -> Unit)? = null
    var onDragEnd: (() -> Unit)? = null

    /** Fired when an internal dictionary link is tapped; host loads the term. */
    var onLookupTerm: ((String) -> Unit)? = null

    /** Fired when the user picks a new word start; host looks the remainder up. */
    var onAnchorChanged: ((anchorIndex: Int, remainder: String) -> Unit)? = null

    /** Fired when an Anki add button is tapped; host runs the add flow. */
    var onAnkiAction: ((entryIndex: Int, formatIndex: Int) -> Unit)? = null

    /** Fired when a play-audio button is tapped; host plays entry audio. */
    var onAudioAction: ((entryIndex: Int) -> Unit)? = null

    /** Fired when the audio debug button is tapped; host shows the debug view. */
    var onAudioDebugOpen: ((entryIndex: Int) -> Unit)? = null

    /** Fired when a debug-view recording is tapped; host plays it. */
    var onAudioDebugPlay: ((entryIndex: Int, sourceId: String, urlIndex: Int) -> Unit)? = null

    /** Fired after the user saves an edit; host re-anchors and re-looks-up. */
    var onTextEdited: ((String) -> Unit)? = null

    private val webView: WebView
    private val ocrSelectionView: OcrSelectionView
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val history = PopupHistory()

    /**
     * Scroll position saved before a state-only re-render (button throbbers
     * etc.) and restored in `onPageFinished`, so refreshing the page never
     * yanks the user back to the top. Only set for same-content refreshes;
     * navigation pushes clear it. Only nonzero positions are saved (a load
     * that hasn't laid out yet reports 0, which must not clobber the real
     * position on rapid successive refreshes). The generation guard makes
     * sure only the *latest* load restores: a finish from an already
     * superseded load is ignored instead of yanking mid-load.
     */
    private var pendingScrollY: Int? = null
    private var pendingScrollGen = 0
    private var loadGen = 0

    private var downRawX = 0f
    private var downRawY = 0f
    private var dragging = false

    init {
        orientation = VERTICAL
        setBackgroundColor(BACKGROUND_COLOR)

        val header = buildHeader()
        addView(header, LayoutParams(LayoutParams.MATCH_PARENT, dp(HEADER_SIZE)))

        ocrSelectionView = OcrSelectionView(context).apply {
            // Qualify the outer property: unqualified `onAnchorChanged` here would
            // resolve to this OcrSelectionView's own property and recurse forever.
            onAnchorChanged = { index, remainder ->
                this@DictionaryPopupView.onAnchorChanged?.invoke(index, remainder)
            }
            onTextEdited = { text ->
                this@DictionaryPopupView.onTextEdited?.invoke(text)
            }
        }
        addView(
            ocrSelectionView,
            LayoutParams(LayoutParams.MATCH_PARENT, dp(OcrSelectionView.HEIGHT_DP))
        )

        webView = buildWebView()
        addView(webView, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
    }

    /** Fills the interactive OCR text field (clears any highlight). */
    fun setOcrText(text: String) {
        ocrSelectionView.setText(text)
    }

    /** Highlights the engine-matched word span for the given start character. */
    fun showOcrWord(anchorIndex: Int, matchedLength: Int) {
        ocrSelectionView.showWord(anchorIndex, matchedLength)
    }

    /** The word-start character currently picked in the OCR field, or -1. */
    fun currentOcrAnchor(): Int = ocrSelectionView.currentAnchor()

    /**
     * Shows or hides the underline picker bar under the OCR text, shrinking
     * the field to the text row when hidden.
     */
    fun setSelectionBarVisible(visible: Boolean) {
        ocrSelectionView.setSelectionBarVisible(visible)
        val params = ocrSelectionView.layoutParams
        if (params != null) {
            params.height = dp(
                if (visible) OcrSelectionView.HEIGHT_DP else OcrSelectionView.HEIGHT_NO_BAR_DP
            )
            ocrSelectionView.layoutParams = params
        }
    }

    /**
     * Single compact header row: back arrow on the left, the drag grabber
     * centered, close on the right — all centered on the same vertical line.
     * The whole row is the drag handle for floating mode.
     */
    private fun buildHeader(): View {
        val row = FrameLayout(context).apply {
            setBackgroundColor(HEADER_COLOR)
        }

        val back = ImageView(context).apply {
            setImageResource(R.drawable.ic_arrow_back_24)
            setColorFilter(ICON_COLOR)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            contentDescription = "Back"
            isClickable = true
            isFocusable = true
            setOnClickListener { onBack?.invoke() }
        }
        row.addView(
            back,
            FrameLayout.LayoutParams(
                dp(HEADER_SIZE),
                dp(HEADER_SIZE),
                Gravity.START or Gravity.CENTER_VERTICAL
            )
        )

        val grabber = View(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpF(2)
                setColor(GRABBER_COLOR)
            }
        }
        row.addView(
            grabber,
            FrameLayout.LayoutParams(dp(36), dp(4), Gravity.CENTER)
        )

        val close = ImageView(context).apply {
            setImageResource(R.drawable.ic_close_24)
            setColorFilter(ICON_COLOR)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            contentDescription = "Close"
            isClickable = true
            isFocusable = true
            setOnClickListener { onClose?.invoke() }
        }
        row.addView(
            close,
            FrameLayout.LayoutParams(
                dp(HEADER_SIZE),
                dp(HEADER_SIZE),
                Gravity.END or Gravity.CENTER_VERTICAL
            )
        )

        row.setOnTouchListener { _, event ->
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
        return row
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
            },
            onAnkiAction = { entry, format -> onAnkiAction?.invoke(entry, format) },
            onAudioAction = { entry -> onAudioAction?.invoke(entry) },
            onAudioDebugOpen = { entry -> onAudioDebugOpen?.invoke(entry) },
            onAudioDebugPlay = { entry, sourceId, index ->
                onAudioDebugPlay?.invoke(entry, sourceId, index)
            },
            onPageFinished = {
                if (pendingScrollY != null && pendingScrollGen == loadGen) {
                    val y = pendingScrollY
                    pendingScrollY = null
                    post { scrollTo(0, y ?: 0) }
                }
            }
        )
        // JavaScript is ON for our own UI scripts only (in-place button
        // updates via mjPatchAnki/mjPatchAudio): dictionary scripts are
        // stripped at render unless the user trusts the dictionary.
        settings.javaScriptEnabled = true
        settings.textZoom = 100
        setBackgroundColor(BACKGROUND_COLOR)
    }

    fun loadHtml(html: String) {
        pendingScrollY = null
        loadGen++
        history.show(html)
        webView.loadDataWithBaseURL(RESULT_BASE_URL, html, "text/html", "utf-8", null)
    }

    /**
     * Shows the audio debug view for an entry, pushed onto the back-stack so
     * the header back button returns to the results.
     */
    fun showDebug(html: String) {
        pendingScrollY = null
        loadGen++
        history.show(html)
        webView.loadDataWithBaseURL(RESULT_BASE_URL, html, "text/html", "utf-8", null)
    }

    /**
     * In-place button updates via our own page scripts (no reload, so no
     * scroll jump). [buttonHtml] is server-rendered with the same renderers
     * as first paint, so the patched DOM matches a rebuilt page exactly.
     */
    fun patchAnkiButton(entryIndex: Int, formatIndex: Int, buttonHtml: String) {
        val quoted = org.json.JSONObject.quote(buttonHtml)
        post {
            webView.evaluateJavascript(
                "try{mjPatchAnki($entryIndex,$formatIndex,$quoted)}catch(e){}", null
            )
        }
    }

    fun patchAudioButton(entryIndex: Int, buttonHtml: String) {
        val quoted = org.json.JSONObject.quote(buttonHtml)
        post {
            webView.evaluateJavascript("try{mjPatchAudio($entryIndex,$quoted)}catch(e){}", null)
        }
    }

    /**
     * Replaces the currently shown page without touching the back-stack — used
     * for OCR selection changes, which refine the current lookup rather than
     * navigating to a new page.
     *
     * @param preserveScroll true for same-content state refreshes (button
     * throbbers, probe results): the pre-reload scroll position is restored
     * on finish instead of jumping to the top.
     */
    fun replaceHtml(html: String, preserveScroll: Boolean = false) {
        loadGen++
        if (preserveScroll) {
            // Re-stamp the generation even when the view reports 0 (mid-load):
            // the pending position stays valid, only its load does not.
            val cur = webView.scrollY
            if (cur != 0) pendingScrollY = cur
            pendingScrollGen = loadGen
        } else {
            pendingScrollY = null
        }
        history.replaceCurrent(html)
        webView.loadDataWithBaseURL(RESULT_BASE_URL, html, "text/html", "utf-8", null)
    }

    /** Pops the local back-stack; false when there is no previous page. */
    fun goBack(): Boolean {
        val previous = history.goBack() ?: return false
        pendingScrollY = null
        loadGen++
        webView.loadDataWithBaseURL(RESULT_BASE_URL, previous, "text/html", "utf-8", null)
        return true
    }

    fun clear() {
        pendingScrollY = null
        loadGen++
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
    private const val GRABBER_COLOR = 0xFF5A5A5A.toInt()
    private const val ICON_COLOR = 0xFFE8E6E3.toInt()
    private const val HEADER_SIZE = 36
    }
}