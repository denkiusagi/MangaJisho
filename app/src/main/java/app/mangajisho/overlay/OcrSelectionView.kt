package app.mangajisho.overlay

import android.content.Context
import android.content.res.ColorStateList
import android.os.Build
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.Drawable
import android.text.InputType
import android.text.Spannable
import android.text.SpannableString
import android.text.style.BackgroundColorSpan
import android.util.TypedValue
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import app.mangajisho.R
import app.mangajisho.ocr.FuriganaSentence
import app.mangajisho.ui.theme.PopupPalette

/**
 * Interactive OCR text field for the dictionary popup, modelled on how Yomitan
 * picks a word: the **user chooses where the word starts** (tap a character, or
 * drag the underline bar under the text) and the dictionary engine decides
 * where it ends (the longest prefix of the text from that point that resolves
 * to an entry after deinflection). This view only renders that span; the host
 * runs the lookup and calls [showWord] with the engine's matched length.
 *
 * The text exists in two forms ([FuriganaSentence]) — with and without the
 * readings — and the view owns the mapping between them, so it reports the
 * picked anchor in [plain] coordinates ([plainAnchor]) whatever form is on
 * screen, and keeps the highlight on the same word when the reader flips the
 * display.
 *
 * A rounded box spans the popup width and is always visible. Inside it the
 * recognised string scrolls horizontally on a single line, with a full-width
 * selection bar pinned below it. Because the bar is the same width as the text
 * viewport, a bar x maps 1:1 to the character shown directly above it (the
 * current horizontal scroll offset is added when resolving the character).
 *
 * Long-pressing the text enters edit mode (an inline [EditText] with save/
 * cancel); saving reports the new string through [onTextEdited].
 */
class OcrSelectionView(
    context: Context,
    private val palette: PopupPalette,
) : FrameLayout(context) {

    /**
     * Fired when the user picks a new word start. [anchorIndex] is the character
     * index in the **displayed** text; hosts use [plainAnchor] instead to get the
     * position the dictionary engine should be queried from.
     */
    var onAnchorChanged: ((anchorIndex: Int) -> Unit)? = null

    /** Fired when the user saves an edit; the host re-anchors and re-looks-up. */
    var onTextEdited: ((text: String) -> Unit)? = null

    /**
     * Fired whenever the passage or its furigana visibility changes — on set,
     * on toggle and when an edit drops the readings. The host uses it to keep
     * a furigana control in step; nothing here is a lookup trigger.
     */
    var onFuriganaStateChanged: (() -> Unit)? = null

    /**
     * Fired when the inline editor opens (true) or closes (false). The host
     * uses it to raise the popup so the soft keyboard does not cover it.
     */
    var onEditModeChanged: ((editing: Boolean) -> Unit)? = null

    /**
     * Fired when the user taps a sentence chevron: [delta] is -1 for the
     * previous sentence, +1 for the next. Only reachable while a sentence
     * slice is displayed (see [showSentenceSlice]); the host swaps the slice
     * and re-anchors the lookup.
     */
    var onSentenceStep: ((delta: Int) -> Unit)? = null

    private val box: LinearLayout
    private val textRow: LinearLayout
    private val scrollView: HorizontalScrollView
    private val textView: TextView
    private val bar: TextSelectionBar
    private val sentenceNav: LinearLayout
    private lateinit var prevSentenceButton: TextView
    private lateinit var nextSentenceButton: TextView
    private lateinit var editContainer: LinearLayout
    private lateinit var editText: EditText

    private var fullText: String = ""

    /** Bare main text; identical to [fullText] when there is no furigana. */
    private var plainText: String = ""

    /** Both forms of the current passage, or null when nothing was annotated. */
    private var furigana: FuriganaSentence? = null

    /** Whether [fullText] currently shows the readings. */
    private var furiganaShown = false

    /**
     * Where the displayed text starts inside the host's plain passage: the
     * field can show one sentence of a longer block (the popup's sentence
     * unit), and the anchor the dictionary engine is queried from is a
     * position in the whole passage. 0 when the whole passage is displayed —
     * which is every configuration except an active sentence slice.
     */
    private var plainOffset = 0

    /** Anchor in [fullText] coordinates. */
    private var anchorIndex = -1

    /** Anchor in [plainText] coordinates (slice-local); the engine gets [plainAnchorIndex]. */
    private var plainAnchorIndex = -1

    /** Engine-matched length, in [plainText] characters. */
    private var plainMatchLength = 0

    private var editing = false

    private var displaySpannable: Spannable? = null
    private var highlight: BackgroundColorSpan? = null

    init {
        setBackgroundColor(palette.background)

        textView = TextView(context).apply {
            setTextColor(palette.text)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            setSingleLine(true)
            gravity = Gravity.CENTER_VERTICAL
            setTextIsSelectable(false)
        }

        scrollView = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(
                textView,
                LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT)
            )
            setOnScrollChangeListener { _, _, _, _, _ ->
                if (!editing) updateBarSelection()
            }
        }

        // The bar is fixed (viewport space), so convert its x to content space
        // by adding the scroll offset, the same space text taps already use.
        bar = TextSelectionBar(context, palette.boxStroke, palette.accent).apply {
            onAnchorPick = { x -> pickAnchor(x + scrollView.scrollX) }
        }

        // Sentence chevrons (‹ ›), stacked at the trailing edge of the text row
        // and hidden unless the host is showing one sentence of a multi-sentence
        // block. GONE, not transparent: the text viewport widens back when they
        // are not there.
        prevSentenceButton = chevronButton("‹", "Previous sentence") { onSentenceStep?.invoke(-1) }
        nextSentenceButton = chevronButton("›", "Next sentence") { onSentenceStep?.invoke(1) }
        sentenceNav = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            addView(
                prevSentenceButton,
                LinearLayout.LayoutParams(dp(SENTENCE_NAV_DP), dp(SENTENCE_NAV_DP))
            )
            addView(
                nextSentenceButton,
                LinearLayout.LayoutParams(dp(SENTENCE_NAV_DP), dp(SENTENCE_NAV_DP))
            )
            visibility = View.GONE
        }

        textRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(
                scrollView,
                LinearLayout.LayoutParams(0, dp(TEXT_ROW_DP), 1f)
            )
            addView(
                sentenceNav,
                LinearLayout.LayoutParams(dp(SENTENCE_NAV_DP * 2), dp(TEXT_ROW_DP))
            )
        }

        box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = boxBackground()
            setPadding(dp(BOX_PAD_H), 0, dp(BOX_PAD_H), 0)
        }
        box.addView(
            textRow,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(TEXT_ROW_DP)
            )
        )
        box.addView(
            bar,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(BAR_ROW_DP)
            )
        )
        addView(box, boxLayoutParams())

        editContainer = buildEditContainer()
        addView(editContainer, editLayoutParams())
        editContainer.visibility = View.GONE

        val gesture = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
            override fun onLongPress(e: MotionEvent) {
                enterEditMode()
            }

            override fun onSingleTapUp(e: MotionEvent): Boolean {
                // Tap on the text picks the word start, like hovering a Yomitan word.
                pickAnchor(e.x)
                return true
            }
        })
        textView.setOnTouchListener { _, event ->
            // Feed every event to the detector so a stationary long-press and a
            // tap both fire, but consume the stream so the parent scroll view can
            // still take over on a horizontal drag (it intercepts MOVE).
            gesture.onTouchEvent(event)
            true
        }
    }

    /** The character index currently picked as the word start, or -1. */
    fun currentAnchor(): Int = anchorIndex

    /**
     * The picked word start in the **host passage's** plain coordinates — the
     * position the dictionary engine has to be queried from. The displayed
     * sentence's offset ([showSentenceSlice]) is added to the slice-local
     * anchor, skipping readings when they are on screen.
     */
    fun plainAnchor(): Int =
        if (plainAnchorIndex < 0) -1 else plainOffset + plainAnchorIndex

    /** True when the passage carries readings that can be shown or hidden. */
    fun hasFurigana(): Boolean = furigana?.hasFurigana == true

    /** True when the readings are currently displayed. */
    fun isFuriganaShown(): Boolean = furiganaShown

    /**
     * Switches between the annotated and bare forms in place, keeping the
     * picked word and its highlight on the same characters. Returns false when
     * there is nothing to switch.
     *
     * The dictionary lookup does **not** change — only what is shown does — so
     * the caller does not need to re-query. Deliberately instance-local: the
     * popup's toggle never writes the Settings preference.
     */
    fun setFuriganaShown(shown: Boolean): Boolean {
        val sentence = furigana?.takeIf { it.hasFurigana } ?: return false
        val next = shown
        if (next == furiganaShown) return false
        furiganaShown = next
        val keepAnchor = plainAnchorIndex
        val keepMatch = plainMatchLength
        fullText = sentence.text(next)
        anchorIndex = -1
        plainAnchorIndex = -1
        plainMatchLength = 0
        renderText()
        if (keepAnchor >= 0) showWord(keepAnchor, keepMatch)
        onFuriganaStateChanged?.invoke()
        return true
    }

    /** Shows or hides the underline picker bar under the text. */
    fun setSelectionBarVisible(visible: Boolean) {
        bar.visibility = if (visible) View.VISIBLE else View.GONE
    }

    /**
     * Replaces the displayed text with a passage that carries furigana in both
     * forms, clears the highlight and scrolls to the start.
     */
    fun setText(sentence: FuriganaSentence, showFurigana: Boolean) {
        val next = showFurigana && sentence.hasFurigana
        furigana = sentence
        furiganaShown = next
        plainOffset = 0
        fullText = sentence.text(next)
        plainText = sentence.plain
        sentenceNav.visibility = View.GONE
        resetSelection()
        onFuriganaStateChanged?.invoke()
    }

    /** Replaces the displayed text with plain text (no furigana available). */
    fun setPlainText(text: String) {
        furigana = null
        furiganaShown = false
        plainOffset = 0
        fullText = text
        plainText = text
        sentenceNav.visibility = View.GONE
        resetSelection()
        onFuriganaStateChanged?.invoke()
    }

    /**
     * Shows one sentence of the passage the host is holding — the popup's
     * sentence unit. [slice] carries that sentence in both of its forms with
     * slice-local maps; [plainOffsetInPassage] is where it starts in the
     * host's plain text, so anchors this view reports are passage coordinates.
     *
     * The chevrons appear only when the passage has a sentence on that side;
     * with everything hidden this is exactly a plain [setText]/[setPlainText]
     * field (a single-sentence block shows no navigation).
     */
    fun showSentenceSlice(
        slice: FuriganaSentence,
        plainOffsetInPassage: Int,
        canPrev: Boolean,
        canNext: Boolean,
        showFurigana: Boolean
    ) {
        plainOffset = plainOffsetInPassage.coerceAtLeast(0)
        furigana = slice
        furiganaShown = showFurigana && slice.hasFurigana
        fullText = slice.text(furiganaShown)
        plainText = slice.plain
        resetSelection()
        prevSentenceButton.visibility = if (canPrev) View.VISIBLE else View.GONE
        nextSentenceButton.visibility = if (canNext) View.VISIBLE else View.GONE
        sentenceNav.visibility = if (canPrev || canNext) View.VISIBLE else View.GONE
        onFuriganaStateChanged?.invoke()
    }

    private fun resetSelection() {
        cancelEdit()
        anchorIndex = -1
        plainAnchorIndex = -1
        plainMatchLength = 0
        renderText()
        bar.clearSelection()
        scrollView.post {
            scrollView.scrollTo(0, 0)
            updateBarSelection()
        }
    }

    /**
     * Sets the word span from the engine result. [anchor] and [length] are in
     * **passage** plain coordinates (the form the engine was queried with), so
     * the host never has to know which sentence slice or furigana form is on
     * screen. An [anchor] outside the displayed slice — a reply to a previous
     * sentence — is a stale reply and ignored.
     */
    fun showWord(anchor: Int, length: Int) {
        val local = anchor - plainOffset
        if (local < 0 || local >= plainText.length) return
        // No anchor yet (initial lookup / after an edit): adopt the host's.
        if (plainAnchorIndex < 0) {
            plainAnchorIndex = local.coerceIn(0, plainText.length - 1)
        }
        if (local != plainAnchorIndex) return
        plainMatchLength = length.coerceAtLeast(0)
        anchorIndex = displayedAnchorOf(plainAnchorIndex)
        updateHighlight()
        updateBarSelection()
    }

    /** Displayed offset for a plain-text offset. */
    private fun displayedAnchorOf(plainAnchor: Int): Int {
        val sentence = furigana
        return if (sentence == null || !furiganaShown) plainAnchor
        else sentence.annotatedIndexOf(plainAnchor)
    }

    /** [contentX] is in the text's own coordinate space (i.e. already includes the
     * horizontal scroll), which is what MotionEvent x is for the TextView but not
     * for the fixed bar.
     */
    private fun pickAnchor(contentX: Float) {
        if (fullText.isEmpty()) return
        val index = charIndexAtContentX(contentX).coerceIn(0, fullText.length - 1)
        if (index == anchorIndex) return
        val sentence = furigana
        plainAnchorIndex =
            if (sentence == null || !furiganaShown) index else sentence.plainIndexOf(index)
        anchorIndex = index
        plainMatchLength = 0
        updateHighlight()
        updateBarSelection()
        onAnchorChanged?.invoke(index)
    }

    /** Provisional highlight is a single character until the engine replies. */
    private fun highlightEnd(): Int {
        if (anchorIndex < 0) return anchorIndex
        val sentence = furigana
        if (sentence != null && plainAnchorIndex >= 0 && furiganaShown) {
            val span = sentence.annotatedSpanFor(
                plainAnchorIndex,
                plainAnchorIndex + plainMatchLength
            )
            // A zero match length (nothing found, or the tap has not been
            // answered yet) yields an empty span, which still highlights one
            // character — and must never reach IntRange.last, which throws.
            return if (span.isEmpty()) anchorIndex + 1 else span.last + 1
        }
        val length = if (plainMatchLength > 0) plainMatchLength else 1
        return (anchorIndex + length).coerceAtMost(fullText.length)
    }

    private fun renderText() {
        val sp = SpannableString(fullText)
        displaySpannable = sp
        highlight = null
        textView.setText(sp, TextView.BufferType.SPANNABLE)
        updateHighlight()
        textView.post { updateBarSelection() }
    }

    private fun updateHighlight() {
        val sp = displaySpannable ?: return
        highlight?.let { runCatching { sp.removeSpan(it) } }
        highlight = null
        val end = highlightEnd()
        if (anchorIndex in 0 until fullText.length && end > anchorIndex) {
            BackgroundColorSpan(palette.highlight).also {
                sp.setSpan(it, anchorIndex, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                highlight = it
            }
        }
        textView.invalidate()
    }

    private fun updateBarSelection() {
        if (anchorIndex < 0) {
            bar.clearSelection()
            return
        }
        bar.setSelection(offsetToX(anchorIndex), offsetToX(highlightEnd()))
    }

    /** Character whose horizontal cell contains [contentX] (text content space). */
    private fun charIndexAtContentX(contentX: Float): Int {
        val layout = textView.layout ?: return 0
        val length = fullText.length
        if (length == 0) return 0
        for (i in 0 until length) {
            val right = layout.getPrimaryHorizontal(i + 1)
            if (contentX < right) return i
        }
        return length - 1
    }

    /** Text offset -> bar x (may be off the bar when the text is scrolled). */
    private fun offsetToX(offset: Int): Float {
        val layout = textView.layout ?: return 0f
        if (fullText.isEmpty()) return 0f
        return layout.getPrimaryHorizontal(offset.coerceIn(0, fullText.length)) -
            scrollView.scrollX
    }

    // --- Edit mode ---------------------------------------------------------

    private fun buildEditContainer(): LinearLayout {
        editText = EditText(context).apply {
            setTextColor(palette.text)
            setHintTextColor(palette.hint)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            inputType = InputType.TYPE_CLASS_TEXT
            setSingleLine(true)
            background = null
            imeOptions = EditorInfo.IME_ACTION_DONE
        }
        editText.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                commitEdit()
                true
            } else {
                false
            }
        }

        val actions = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        // Utility group on the left…
        actions.addView(
            iconActionButton(
                R.drawable.ic_backspace_24,
                palette.text,
                "Clear text"
            ) { editText.setText("") },
            actionButtonParams()
        )
        actions.addView(
            iconActionButton(
                R.drawable.ic_content_copy_24,
                palette.text,
                "Copy text"
            ) { copyEditText() },
            actionButtonParams()
        )
        // …dismiss/confirm group on the right.
        actions.addView(
            View(context),
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
        )
        actions.addView(
            iconActionButton(
                R.drawable.ic_close_24,
                palette.text,
                "Cancel edit"
            ) { cancelEdit() },
            actionButtonParams()
        )
        actions.addView(
            iconActionButton(
                R.drawable.ic_check_24,
                palette.confirm,
                "Confirm edit"
            ) { commitEdit() },
            actionButtonParams()
        )

        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = boxBackground()
            setPadding(dp(BOX_PAD_H), 0, dp(BOX_PAD_H), 0)
            addView(
                editText,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    dp(EDIT_TEXT_ROW_DP)
                )
            )
            addView(
                actions,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    dp(EDIT_ACTION_ROW_DP)
                )
            )
        }
    }

    private fun actionButtonParams(): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(
            dp(ACTION_SIZE_DP),
            LinearLayout.LayoutParams.MATCH_PARENT
        ).apply {
            gravity = Gravity.CENTER_VERTICAL
        }

    /** Circular tonal icon button for the edit-mode action row. */
    private fun iconActionButton(
        drawableRes: Int,
        tint: Int,
        description: String,
        onClick: () -> Unit
    ): ImageView = ImageView(context).apply {
        setImageResource(drawableRes)
        setColorFilter(tint)
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        contentDescription = description
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(palette.actionBackground)
        }
        // Inset the background from the touch bounds so the circle reads
        // smaller than the row while keeping a generous touch target.
        setPadding(dp(ACTION_PAD_DP), dp(ACTION_PAD_DP), dp(ACTION_PAD_DP), dp(ACTION_PAD_DP))
        isClickable = true
        isFocusable = true
        setOnClickListener { onClick() }
    }

    private fun copyEditText() {
        val text = editText.text.toString()
        if (text.isEmpty()) return
        val manager = context.getSystemService(Context.CLIPBOARD_SERVICE)
            as android.content.ClipboardManager
        // Android 12+ only reads the system clipboard preview for clips the
        // *user* copied; the sensitive flag on ours stops apps that log the
        // preview picking up OCR'd text on every write.
        manager.setPrimaryClip(
            android.content.ClipData.newPlainText("ocr", text).apply {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    description.extras = android.os.PersistableBundle().apply {
                        putBoolean("android.content.extra.IS_SENSITIVE", true)
                    }
                }
            }
        )
        AppToast.show(context, "Copied")
    }

    private fun enterEditMode() {
        if (editing) return
        editing = true
        editText.setText(fullText)
        editText.setSelection(0, fullText.length)
        box.visibility = View.INVISIBLE
        editContainer.visibility = View.VISIBLE
        editText.requestFocus()
        editText.post {
            val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            imm.showSoftInput(editText, 0)
        }
        onEditModeChanged?.invoke(true)
    }

    private fun commitEdit() {
        if (!editing) return
        val newText = editText.text.toString()
        exitEditMode()
        if (newText.isBlank()) return
        // An edit is authoritative: any readings the user deleted or retyped go
        // away with the furigana data, so the field drops back to plain text.
        setPlainText(newText)
        onTextEdited?.invoke(newText)
    }

    private fun cancelEdit() {
        if (!editing) return
        exitEditMode()
    }

    private fun exitEditMode() {
        editing = false
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(editText.windowToken, 0)
        editContainer.visibility = View.GONE
        box.visibility = View.VISIBLE
        onEditModeChanged?.invoke(false)
    }

    private fun boxLayoutParams(): LayoutParams =
        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT).apply {
            leftMargin = dp(BOX_MARGIN)
            rightMargin = dp(BOX_MARGIN)
            topMargin = dp(BOX_MARGIN)
            bottomMargin = dp(BOX_MARGIN)
        }

    /**
     * Edit-mode container params: slimmer vertical margins so the taller
     * action row (40dp touch targets) still fits the host's fixed height.
     */
    private fun editLayoutParams(): LayoutParams =
        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT).apply {
            leftMargin = dp(BOX_MARGIN)
            rightMargin = dp(BOX_MARGIN)
            topMargin = dp(EDIT_MARGIN_V)
            bottomMargin = dp(EDIT_MARGIN_V)
        }

    private fun boxBackground(): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = dpF(BOX_CORNER_DP)
        setColor(palette.boxFill)
        setStroke(dp(BOX_STROKE_DP), palette.boxStroke)
    }

    /** One ‹ / › sentence-navigation button at the trailing edge of the text row. */
    private fun chevronButton(glyph: String, description: String, onClick: () -> Unit): TextView =
        TextView(context).apply {
            text = glyph
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            gravity = Gravity.CENTER
            includeFontPadding = false
            contentDescription = description
            setTextColor(palette.text)
            isClickable = true
            isFocusable = true
            background = circularRipple()
            setOnClickListener { onClick() }
        }

    /** Tap feedback shared with the popup header (circular ripple, no resting state). */
    private fun circularRipple(): Drawable = RippleDrawable(
        ColorStateList.valueOf(palette.highlight),
        null,
        GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.WHITE)
        }
    )

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun dpF(value: Int): Float = value * resources.displayMetrics.density

    companion object {
        /** Total height of the view; the host adds it at this height. */
        const val HEIGHT_DP = 84

        /** Height when the picker bar is hidden (text row + box margins). */
        const val HEIGHT_NO_BAR_DP = 56

        private const val BOX_MARGIN = 6
        private const val EDIT_MARGIN_V = 2
        private const val BOX_PAD_H = 12
        private const val TEXT_ROW_DP = 44
        private const val BAR_ROW_DP = 28
        private const val EDIT_TEXT_ROW_DP = 40
        private const val EDIT_ACTION_ROW_DP = 40
        private const val ACTION_SIZE_DP = 40
        private const val ACTION_PAD_DP = 10
        private const val BOX_CORNER_DP = 10
        private const val BOX_STROKE_DP = 1

        /** Size of one ‹/› sentence-navigation chevron button. */
        private const val SENTENCE_NAV_DP = 22
    }
}

/**
 * The full-width word-start picker. It is fixed (does not scroll with the text);
 * [OcrSelectionView] converts its x positions to character indices using the
 * current horizontal scroll offset, so the drawn word span always lines up with
 * the characters shown above it.
 */
private class TextSelectionBar(
    context: Context,
    trackColor: Int,
    selectColor: Int,
) : View(context) {

    /** Called with the touch x (in bar space) whenever the user picks a start. */
    var onAnchorPick: ((x: Float) -> Unit)? = null

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = trackColor
        strokeCap = Paint.Cap.ROUND
        strokeWidth = dp(3f)
    }
    private val selectionPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = selectColor
        strokeCap = Paint.Cap.ROUND
        strokeWidth = dp(6f)
    }
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = selectColor }

    private var selStartX = -1f
    private var selEndX = -1f
    private var hasSelection = false

    /**
     * Draws the engine-matched span. [startX] may be negative when the first
     * matched character is partially scrolled off the left edge, so presence is
     * tracked with [hasSelection] rather than by the sign of [startX].
     */
    fun setSelection(startX: Float, endX: Float) {
        selStartX = startX
        selEndX = endX
        hasSelection = true
        invalidate()
    }

    fun clearSelection() {
        hasSelection = false
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val right = width.toFloat()
        if (right <= 0f) return
        val cy = dp(TRACK_Y_DP)

        // Round stroke caps extend strokeWidth/2 past each endpoint, so a line
        // ending exactly at 0/width was clipped flat at the edges. Inset the
        // endpoints by the cap radius to keep the rounded ends visible.
        val trackInset = trackPaint.strokeWidth / 2f
        canvas.drawLine(
            trackInset, cy,
            (right - trackInset).coerceAtLeast(trackInset), cy,
            trackPaint
        )

        if (hasSelection && selEndX > selStartX) {
            val inset = dp(HANDLE_RADIUS_DP)
            val maxX = (right - inset).coerceAtLeast(inset)
            val s = selStartX.coerceIn(inset, maxX)
            val e = selEndX.coerceIn(inset, maxX)
            if (e > s) {
                canvas.drawLine(s, cy, e, cy, selectionPaint)
                canvas.drawCircle(s, cy, inset, handlePaint)
                canvas.drawCircle(e, cy, inset, handlePaint)
            }
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                onAnchorPick?.invoke(event.x)
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                onAnchorPick?.invoke(event.x)
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                onAnchorPick?.invoke(event.x)
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun dp(value: Float): Float = value * resources.displayMetrics.density

    private companion object {
        const val TRACK_Y_DP = 9f
        const val HANDLE_RADIUS_DP = 3f
    }
}
