package app.mangajisho.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.os.Build
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.webkit.WebView
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.RequiresApi
import androidx.compose.material3.ColorScheme
import app.mangajisho.R
import app.mangajisho.ocr.FuriganaSentence
import app.mangajisho.ui.theme.PopupPalette
import app.mangajisho.webview.DictionaryWebViewClient
import app.mangajisho.webview.PopupHistory
import app.mangajisho.webview.RESULT_BASE_URL
import kotlin.math.abs

/**
 * Dictionary popup: a compact header row (back arrow left, drag grabber
 * centered, kana toggle and close right — all on one vertical line) that is
 * draggable, an interactive OCR text field (see [OcrSelectionView]), and a
 * WebView rendering the Yomitan-style result HTML (see `ResultPageBuilder`).
 * Hosted as a `TYPE_ACCESSIBILITY_OVERLAY` window by the accessibility service,
 * either as a floating window or a full-width bottom sheet.
 *
 * The OCR field lets the user choose where a word begins (tap a character or
 * drag the underline bar) or fix the text (long-press to edit); the host runs
 * the lookup, finds the word end and highlights the matched span. Both forms of
 * the recognised text (with and without its readings) live in the field, so the
 * kana toggle switches what is *shown* without touching the query — see
 * [FuriganaSentence]. Tapping an internal "see also" link loads that term's
 * results into the same view and pushes the current page onto a local
 * back-stack; the top-left back button pops the stack (local back behavior, no
 * JavaScript involved).
 */
class DictionaryPopupView(
    context: Context,
    /** Theme colours for the header, OCR field and selection bar. */
    private val palette: PopupPalette,
    /**
     * The host's resolved Material color scheme — the same `appColorScheme`
     * the settings screens use — handed to the trim slider's real Compose
     * `RangeSlider` so it renders with the identical default colors. Null
     * falls back to Compose's own dark scheme (hosts always pass one).
     */
    private val scheme: ColorScheme? = null,
    /** Bottom sheets round only their top corners. */
    private val roundTopOnly: Boolean = false,
    /** Floating windows get a dotted bottom-right resize corner. */
    private val resizable: Boolean = false,
    /** Draw a thin highlight-coloured outline around the window. */
    outline: Boolean = false,
    /** Whether result-page dictionary CSS may load external HTTP(S) resources. */
    private val allowExternalResources: () -> Boolean = { false },
) : FrameLayout(context) {

    var onClose: (() -> Unit)? = null
    var onBack: (() -> Unit)? = null
    var onDrag: ((deltaX: Int, deltaY: Int) -> Unit)? = null
    var onDragStart: (() -> Unit)? = null
    var onDragEnd: (() -> Unit)? = null

    /** Tapping (not dragging) the grabber toggles the hidden/collapsed state. */
    var onGrabberTap: (() -> Unit)? = null

    /** Dragging the bottom resize handle (floating window). */
    var onResize: ((deltaX: Int, deltaY: Int) -> Unit)? = null
    var onResizeEnd: (() -> Unit)? = null

    /** Fired when an internal dictionary link is tapped; host loads the term. */
    var onLookupTerm: ((String) -> Unit)? = null

    /** Fired when the user picks a new word start; host looks the remainder up. */
    var onAnchorChanged: ((anchorIndex: Int) -> Unit)? = null

    /**
     * Fired when the user taps a sentence chevron in the OCR field; [delta] is
     * -1/+1. The host swaps the displayed sentence and re-anchors the lookup.
     */
    var onSentenceStep: ((delta: Int) -> Unit)? = null

    /**
     * Fired when the user moves a trim handle in the OCR field: [lead]/[trail]
     * are the character counts chopped off the displayed unit's start/end.
     * The host re-derives the lookup and the Anki sentence from the kept
     * window; the field has already re-rendered its preview.
     */
    var onTrimChanged: ((lead: Int, trail: Int) -> Unit)? = null
    /** Fired when an Anki add button is tapped; host runs the add flow. */
    var onAnkiAction: ((entryIndex: Int, formatIndex: Int) -> Unit)? = null

    /** Fired when the ADDED note-card icon is tapped; host shows the duplicate card. */
    var onAnkiDuplicate: ((entryIndex: Int, formatIndex: Int) -> Unit)? = null

    /** Fired when a play-audio button is tapped; host plays entry audio. */
    var onAudioAction: ((entryIndex: Int) -> Unit)? = null

    /** Fired when the audio debug button is tapped; host shows the debug view. */
    var onAudioDebugOpen: ((entryIndex: Int) -> Unit)? = null

    /** Fired when a debug-view recording is tapped; host plays it. */
    var onAudioDebugPlay: ((entryIndex: Int, sourceId: String, urlIndex: Int) -> Unit)? = null

    /** Fired after the user saves an edit; host re-anchors and re-looks-up. */
    var onTextEdited: ((String) -> Unit)? = null

    /**
     * Fired when the inline editor opens (true) or closes (false). Hosted here
     * so the host can move the window up before the soft keyboard covers it.
     */
    var onEditModeChanged: ((Boolean) -> Unit)? = null

    /** Content column; overlaid by the resize corner / outline. */
    private val content = LinearLayout(context)
    private val webView: WebView
    private val ocrSelectionView: OcrSelectionView
    private lateinit var grabber: View
    private lateinit var furiganaButton: TextView
    private var resizeGrip: View? = null
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val history = PopupHistory()

    /**
     * The overlay window's Compose lifecycle. The Material trim slider
     * composes through it; the owner has to be installed on **this view** —
     * the window root — because the recomposer factory resolves
     * `ViewTreeLifecycleOwner` from the root, not from the ComposeView.
     * [destroy] disposes it, cancelling that recomposer.
     */
    private val composeLifecycle = OverlayComposeLifecycle()

    /** Thin highlight-coloured outline around the whole window. */
    private var outlineEnabled = outline
    private val outlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val outlinePath = Path()
    private val outlineRect = RectF()
    // Per-frame allocations are per-frame garbage: the radii never change.
    private val outlineRadii = cornerRadii()

    /** True while the picker bar under the OCR text is shown. */
    private var barVisible = true

    /** True while the two-handle trim slider under the picker bar is shown. */
    private var trimVisible = false

    /** True while the trim feature is on (row + its header toggle exist). */
    private var trimFeatureEnabled = false

    private lateinit var trimButton: ImageView

    /**
     * Window-level back callback on Android 13+, held so it can be unregistered
     * when the popup detaches. OS back from a header button press or a
     * predictive-back gesture closes this popup; the selection/screenshot
     * overlay stays untouched and keeps ignoring back.
     */
    private var backInvokedCallback: android.window.OnBackInvokedCallback? = null

    /** True while the dictionary WebView is hidden (only the OCR field shows). */
    private var collapsed = false

    /** False when the user locked the floating window size. */
    private var resizeEnabled = true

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
        background = roundedBackground(palette.background)
        clipToOutline = true

        // The trim slider composes in this window; without an Activity decor
        // the view tree has no lifecycle owner, so supply one on the root
        // before the window can attach anything (see [composeLifecycle]).
        composeLifecycle.installOn(this)
        composeLifecycle.activate()

        content.orientation = LinearLayout.VERTICAL
        val header = buildHeader()
        content.addView(
            header,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(HEADER_SIZE)
            )
        )

        ocrSelectionView = OcrSelectionView(context, palette, scheme).apply {
            // Qualify the outer property: unqualified `onAnchorChanged` here would
            // resolve to this OcrSelectionView's own property and recurse forever.
            onAnchorChanged = { index ->
                this@DictionaryPopupView.onAnchorChanged?.invoke(index)
            }
            onSentenceStep = { delta ->
                this@DictionaryPopupView.onSentenceStep?.invoke(delta)
            }
            onTrimChanged = { lead, trail ->
                this@DictionaryPopupView.onTrimChanged?.invoke(lead, trail)
            }
            onTextEdited = { text ->
                this@DictionaryPopupView.onTextEdited?.invoke(text)
            }
            // Keeps the kana toggle in step with the field: it has to appear and
            // disappear with the readings, including when an edit drops them.
            onFuriganaStateChanged = { applyFuriganaButton() }
            onEditModeChanged = { editing ->
                this@DictionaryPopupView.onEditModeChanged?.invoke(editing)
            }
        }
        content.addView(
            ocrSelectionView,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(OcrSelectionView.HEIGHT_DP)
            )
        )

        webView = buildWebView()
        content.addView(
            webView,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        )
        addView(
            content,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        )

        if (resizable) {
            buildCornerGrip().also {
                resizeGrip = it
                addView(
                    it,
                    LayoutParams(dp(GRIP_TOUCH_DP), dp(GRIP_TOUCH_DP), Gravity.END or Gravity.BOTTOM)
                )
            }
        }
    }

    /** Height of the popup when the dictionary WebView is hidden. */
    fun collapsedHeightPx(): Int =
        dp(HEADER_SIZE) +
            dp(OcrSelectionView.heightDpFor(barVisible, trimVisible))

    /** Hides/shows the dictionary WebView; the grabber is highlighted when hidden. */
    fun setCollapsed(value: Boolean) {
        if (collapsed == value) return
        collapsed = value
        webView.visibility = if (value) View.GONE else View.VISIBLE
        applyGrabberColor()
        resizeGrip?.visibility =
            if (value || !resizeEnabled) View.GONE else View.VISIBLE
    }

    /** Enables/disables the corner resize grip (Settings → Popup → lock). */
    fun setResizeEnabled(enabled: Boolean) {
        resizeEnabled = enabled
        resizeGrip?.visibility =
            if (!enabled || collapsed) View.GONE else View.VISIBLE
    }

    /** Turns the thin highlight-coloured window outline on/off. */
    fun setOutlineEnabled(enabled: Boolean) {
        if (outlineEnabled == enabled) return
        outlineEnabled = enabled
        invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerSystemBack()
        }
    }

    override fun onDetachedFromWindow() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            unregisterSystemBack()
        }
        super.onDetachedFromWindow()
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun registerSystemBack() {
        if (backInvokedCallback != null) return
        val dispatcher = findOnBackInvokedDispatcher() ?: return
        val callback = android.window.OnBackInvokedCallback { closeFromSystemBack() }
        backInvokedCallback = callback
        dispatcher.registerOnBackInvokedCallback(
            android.window.OnBackInvokedDispatcher.PRIORITY_OVERLAY,
            callback
        )
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun unregisterSystemBack() {
        val callback = backInvokedCallback ?: return
        backInvokedCallback = null
        runCatching { findOnBackInvokedDispatcher()?.unregisterOnBackInvokedCallback(callback) }
    }

    /**
     * Legacy back delivery (API < 33, or apps with predictive back disabled).
     * Consume both DOWN and UP so the back never falls through to the app
     * underneath the popup.
     */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode == KeyEvent.KEYCODE_BACK) {
            if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) {
                closeFromSystemBack()
            }
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    /** OS back always closes the popup dictionary (not local page history). */
    private fun closeFromSystemBack() {
        onClose?.invoke()
    }

    /** Draws the optional outline on top of the window content. */
    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        if (!outlineEnabled || width == 0 || height == 0) return
        val stroke = dpF(OUTLINE_DP)
        outlinePaint.color = palette.outline
        outlinePaint.strokeWidth = stroke
        outlinePath.reset()
        if (roundTopOnly) {
            // Bottom sheet: outline only along the rounded top edge.
            val r = dpF(CORNER_DP)
            val left = stroke
            val top = stroke
            val right = width - stroke
            outlinePath.moveTo(left, top + r)
            outlinePath.arcTo(
                RectF(left, top, left + 2 * r, top + 2 * r), 180f, 90f, false
            )
            outlinePath.lineTo(right - r, top)
            outlinePath.arcTo(
                RectF(right - 2 * r, top, right, top + 2 * r), 270f, 90f, false
            )
        } else {
            outlineRect.set(stroke, stroke, width - stroke, height - stroke)
            outlinePath.addRoundRect(outlineRect, outlineRadii, Path.Direction.CW)
        }
        canvas.drawPath(outlinePath, outlinePaint)
    }

    /**
     * Fills the OCR field with a passage carrying furigana, shown or hidden per
     * [showFurigana]. The kana toggle appears next to the close button only when
     * the passage actually has readings to show.
     */
    fun setOcrText(sentence: FuriganaSentence, showFurigana: Boolean) {
        ocrSelectionView.setText(sentence, showFurigana)
    }

    /**
     * Shows one sentence of the passage (the sentence unit). [plainOffset] is
     * the sentence's start inside the passage the anchors are reported in;
     * the chevrons appear per [canPrev]/[canNext].
     */
    fun showOcrSentence(
        slice: FuriganaSentence,
        plainOffset: Int,
        canPrev: Boolean,
        canNext: Boolean,
        showFurigana: Boolean
    ) {
        ocrSelectionView.showSentenceSlice(slice, plainOffset, canPrev, canNext, showFurigana)
    }

    /** Highlights the engine-matched word span for the given plain-text start. */
    fun showOcrWord(plainAnchorIndex: Int, plainMatchedLength: Int) {
        ocrSelectionView.showWord(plainAnchorIndex, plainMatchedLength)
    }

    /** The word-start character currently picked, in plain-text coordinates. */
    fun currentOcrAnchor(): Int = ocrSelectionView.plainAnchor()

    /**
     * Shows or hides the underline picker bar under the OCR text, shrinking
     * the field to the text row when hidden.
     */
    fun setSelectionBarVisible(visible: Boolean) {
        barVisible = visible
        ocrSelectionView.setSelectionBarVisible(visible)
        updateOcrFieldHeight()
    }

    /**
     * Shows or hides the two-handle trim slider under the picker bar, growing
     * or shrinking the field to fit it. The quick per-popup toggle (the header
     * button) and the at-start setting both go through this.
     */
    fun setTrimSliderVisible(visible: Boolean) {
        if (visible && !trimFeatureEnabled) return
        trimVisible = visible
        ocrSelectionView.setTrimSliderVisible(visible)
        updateOcrFieldHeight()
        applyTrimButtonState()
    }

    /**
     * Enables the trim feature for this popup: when [enabled] the header keeps
     * its quick show/hide button (left of the kana toggle) and the slider row
     * starts [shownAtStart]; when disabled both the row and the button are
     * gone for the popup's lifetime. Read once per popup from Settings →
     * Popup dictionary.
     */
    fun setTrimFeatureEnabled(enabled: Boolean, shownAtStart: Boolean) {
        trimFeatureEnabled = enabled
        trimButton.visibility = if (enabled) View.VISIBLE else View.GONE
        updateHeaderButtonSpacing()
        setTrimSliderVisible(enabled && shownAtStart)
    }

    /** Tints the trim show/hide button for the row's current visibility. */
    private fun applyTrimButtonState() {
        if (trimButton.visibility != View.VISIBLE) return
        trimButton.setColorFilter(if (trimVisible) palette.confirm else palette.hint)
        trimButton.contentDescription =
            if (trimVisible) "Hide trim slider" else "Show trim slider"
    }

    /**
     * Moves the kana toggle over by one header slot while the trim button
     * shares the right-hand side; resetting the spacing is what keeps the two
     * right-edge buttons — and the close button at the edge — from overlapping.
     */
    private fun updateHeaderButtonSpacing() {
        (furiganaButton.layoutParams as? FrameLayout.LayoutParams)?.let {
            it.marginEnd = dp(HEADER_SIZE * if (trimFeatureEnabled) 2 else 1)
            furiganaButton.layoutParams = it
        }
    }

    /** Sizes the OCR field for the current picker-bar/trim-slider visibility. */
    private fun updateOcrFieldHeight() {
        val params = ocrSelectionView.layoutParams ?: return
        params.height = dp(OcrSelectionView.heightDpFor(barVisible, trimVisible))
        ocrSelectionView.layoutParams = params
    }

    /**
     * Single compact header row: back arrow on the left, the drag grabber
     * centered, kana toggle and close on the right — all centered on the same
     * vertical line. The whole row is the drag handle for floating mode.
     */
    private fun buildHeader(): View {
        val row = FrameLayout(context).apply {
            // Flat app background: the header blends into the window instead of
            // reading as a separate bar (the root's rounded outline does the
            // corner clipping).
            setBackgroundColor(palette.background)
        }

        val back = ImageView(context).apply {
            setImageResource(R.drawable.ic_arrow_back_rounded_24)
            setColorFilter(palette.icon)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            background = circularRipple()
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

        grabber = View(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpF(2)
                setColor(palette.grabber)
            }
        }
        row.addView(
            grabber,
            FrameLayout.LayoutParams(dp(36), dp(4), Gravity.CENTER)
        )

        furiganaButton = buildFuriganaButton()
        row.addView(
            furiganaButton,
            FrameLayout.LayoutParams(
                dp(HEADER_SIZE),
                dp(HEADER_SIZE),
                Gravity.END or Gravity.CENTER_VERTICAL
            ).apply { marginEnd = dp(HEADER_SIZE) }
        )

        // The trim slider's quick show/hide button, left of the kana toggle;
        // enabled per popup by [setTrimFeatureEnabled] from the settings.
        // One slot from the close button; the kana toggle gets pushed left
        // over this slot only while the feature is enabled (see
        // [updateHeaderButtonSpacing]).
        trimButton = ImageView(context).apply {
            setImageResource(R.drawable.ic_tune_24)
            setColorFilter(palette.hint)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            background = circularRipple()
            contentDescription = "Show trim slider"
            isClickable = true
            isFocusable = true
            setOnClickListener {
                // The row is the toggle's own state: read it back after the
                // flip, like the kana toggle does.
                setTrimSliderVisible(!trimVisible)
            }
        }
        row.addView(
            trimButton,
            FrameLayout.LayoutParams(
                dp(HEADER_SIZE),
                dp(HEADER_SIZE),
                Gravity.END or Gravity.CENTER_VERTICAL
            ).apply { marginEnd = dp(HEADER_SIZE) }
        )
        trimButton.visibility = View.GONE

        val close = ImageView(context).apply {
            setImageResource(R.drawable.ic_close_rounded_24)
            setColorFilter(palette.icon)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            background = circularRipple()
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
                        onDragStart?.invoke()
                    }
                    if (dragging) {
                        onDrag?.invoke(deltaX, deltaY)
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (dragging) {
                        onDragEnd?.invoke()
                    } else if (event.actionMasked == MotionEvent.ACTION_UP &&
                        isGrabberTap(row, event)
                    ) {
                        onGrabberTap?.invoke()
                    }
                    true
                }
                else -> false
            }
        }
        return row
    }

    /**
     * True for a tap (not a drag) on the centred grabber. The grabber line is
     * only 4dp tall, so its touch zone is widened horizontally; back/close are
     * clickable children that consume their own touches, so they never reach
     * this listener.
     */
    private fun isGrabberTap(row: View, event: MotionEvent): Boolean {
        if (row.width <= 0) return false
        val centerX = row.width / 2f
        return abs(event.x - centerX) <= dpF(GRABBER_TAP_HALF_DP)
    }

    /**
     * Furigana show/hide toggle, sitting immediately left of the close button.
     *
     * A text button rather than a vector: 「あ」 *is* the kana glyph every
     * Japanese reader recognises, and drawing it as a path would only produce a
     * worse copy of the font that is already on the device. The on/off state is
     * carried by the glyph's own colour, and the circle is left to the ripple
     * so it means "you tapped this" rather than doing duty as a state light.
     */
    private fun buildFuriganaButton(): TextView = TextView(context).apply {
        text = KANA_GLYPH
        setTextSize(TypedValue.COMPLEX_UNIT_SP, FURIGANA_BUTTON_SP)
        gravity = Gravity.CENTER
        includeFontPadding = false
        contentDescription = "Show furigana"
        isClickable = true
        isFocusable = true
        background = circularRipple()
        setOnClickListener {
            // Swap first: the view owns the text, so the state has to be read
            // back from it rather than tracked here.
            if (ocrSelectionView.setFuriganaShown(!ocrSelectionView.isFuriganaShown())) {
                applyFuriganaButton()
            }
        }
    }

    /** Hides the toggle when there are no readings, and tints it for the state. */
    private fun applyFuriganaButton() {
        val available = ocrSelectionView.hasFurigana()
        furiganaButton.visibility = if (available) View.VISIBLE else View.GONE
        if (!available) return
        val shown = ocrSelectionView.isFuriganaShown()
        furiganaButton.setTextColor(if (shown) palette.confirm else palette.hint)
        furiganaButton.contentDescription =
            if (shown) "Hide furigana" else "Show furigana"
    }

    /**
     * Tap feedback shared by the header buttons: a circular ripple in the
     * theme's highlight colour over a transparent content layer, so nothing is
     * painted at rest and a state (e.g. the kana toggle being on) can never be
     * mistaken for a press.
     */
    private fun circularRipple(): Drawable = RippleDrawable(
        ColorStateList.valueOf(palette.highlight),
        null,
        GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.WHITE)
        }
    )

    /** Highlight the grabber (primary colour) while the popup is collapsed. */
    private fun applyGrabberColor() {
        (grabber.background as? GradientDrawable)?.setColor(
            if (collapsed) palette.accent else palette.grabber
        )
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
            onAnkiDuplicate = { entry, format -> onAnkiDuplicate?.invoke(entry, format) },
            onAudioAction = { entry -> onAudioAction?.invoke(entry) },
            onAudioDebugOpen = { entry -> onAudioDebugOpen?.invoke(entry) },
            onAudioDebugPlay = { entry, sourceId, index ->
                onAudioDebugPlay?.invoke(entry, sourceId, index)
            },
            allowExternalResources = allowExternalResources,
            onPageFinished = {
                if (pendingScrollY != null && pendingScrollGen == loadGen) {
                    val y = pendingScrollY
                    pendingScrollY = null
                    post { scrollTo(0, y ?: 0) }
                }
            }
        )
        // JavaScript is ON for our own UI scripts only (in-place button
        // updates via mjPatchAnki/mjPatchAudio/mjPatchAudioDebug): dictionary scripts are
        // stripped at render unless the user trusts the dictionary.
        settings.javaScriptEnabled = true
        settings.textZoom = 100
        // The renderer's clear color, not the View drawable, is what shows
        // before the first page paint (and between loadDataWithBaseURL
        // reloads, e.g. the Anki probe refresh / sentence re-lookups): unset,
        // Chromium clears WHITE, which flashed over the dark frame while the
        // page parsed. Same fix the Search tab's ResultWebView applies.
        setBackgroundColor(palette.background)
        background = roundedBackground(palette.background)
        clipToOutline = true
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

    fun patchAudioDebugButton(entryIndex: Int, buttonHtml: String) {
        val quoted = org.json.JSONObject.quote(buttonHtml)
        post {
            webView.evaluateJavascript("try{mjPatchAudioDebug($entryIndex,$quoted)}catch(e){}", null)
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

    fun destroy() {
        // Compose first: the trim slider's recomposer is rooted at the popup's
        // overlay-window lifecycle owner; cancelling it before the WebView
        // teardown keeps the destroy order deterministic.
        composeLifecycle.dispose()
        try {
            webView.stopLoading()
            webView.loadUrl("about:blank")
            webView.destroy()
        } catch (_: Exception) {
        }
    }

    /**
     * Dotted bottom-right resize corner for a floating window. Dragging it
     * resizes the window (host applies/clamps and persists the size).
     */
    private fun buildCornerGrip(): View {
        val grip = CornerGripView(context, palette.grabber)
        var downRawX = 0f
        var downRawY = 0f
        var resizing = false
        grip.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    resizing = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!resizing &&
                        (abs(event.rawX - downRawX) > touchSlop ||
                            abs(event.rawY - downRawY) > touchSlop)
                    ) {
                        resizing = true
                    }
                    if (resizing) {
                        onResize?.invoke(
                            (event.rawX - downRawX).toInt(),
                            (event.rawY - downRawY).toInt()
                        )
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (resizing) onResizeEnd?.invoke()
                    true
                }
                else -> false
            }
        }
        return grip
    }

    /** Corner radii shared by the background drawable and the outline path. */
    private fun cornerRadii(): FloatArray {
        val r = dpF(CORNER_DP)
        return if (roundTopOnly) {
            floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
        } else {
            floatArrayOf(r, r, r, r, r, r, r, r)
        }
    }

    /** Rounded panel background, clipped so the overlay window has soft corners. */
    private fun roundedBackground(color: Int): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadii = cornerRadii()
        setColor(color)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun dpF(value: Int): Float = value * resources.displayMetrics.density

    companion object {
        private const val HEADER_SIZE = 36

        /** Glyph on the furigana toggle; 「あ」 is the universal kana icon. */
        private const val KANA_GLYPH = "あ"

        private const val FURIGANA_BUTTON_SP = 15f

        /** Subtle corner radius for the popup / bottom sheet. */
        private const val CORNER_DP = 12

        /** Touch size of the dotted bottom-right resize corner. */
        private const val GRIP_TOUCH_DP = 40

        /** Hairline thickness of the optional window outline. */
        private const val OUTLINE_DP = 1

        /** Half-width of the grabber's tap zone (the drawn line is only 4dp). */
        private const val GRABBER_TAP_HALF_DP = 32
    }
}

/**
 * Small triangle of dots in the bottom-right corner, the standard "resize
 * from this corner" affordance. Only draws; touches are handled by the host.
 */
private class CornerGripView(context: Context, dotColor: Int) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = dotColor }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val density = resources.displayMetrics.density
        val spacing = 6f * density
        val radius = 1.1f * density
        val margin = 5f * density
        // Lower-right 3x3 triangle of dots (col + row >= 2).
        for (row in 0..2) {
            for (col in 0..2) {
                if (col + row < 2) continue
                val x = width - margin - (2 - col) * spacing
                val y = height - margin - (2 - row) * spacing
                canvas.drawCircle(x, y, radius, paint)
            }
        }
    }
}
