package com.du.mangajisho.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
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
import com.du.mangajisho.R

/**
 * Interactive OCR text field for the dictionary popup, modelled on how Yomitan
 * picks a word: the **user chooses where the word starts** (tap a character, or
 * drag the underline bar under the text) and the dictionary engine decides
 * where it ends (the longest prefix of the text from that point that resolves
 * to an entry after deinflection). This view only renders that span; the host
 * runs the lookup and calls [showWord] with the engine's matched length.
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
class OcrSelectionView(context: Context) : FrameLayout(context) {

    /**
     * Fired when the user picks a new word start. [anchorIndex] is the character
     * index in the full string; [remainder] is the string from there (what the
     * host should look up).
     */
    var onAnchorChanged: ((anchorIndex: Int, remainder: String) -> Unit)? = null

    /** Fired when the user saves an edit; the host re-anchors and re-looks-up. */
    var onTextEdited: ((text: String) -> Unit)? = null

    private val box: LinearLayout
    private val scrollView: HorizontalScrollView
    private val textView: TextView
    private val bar: TextSelectionBar
    private lateinit var editContainer: LinearLayout
    private lateinit var editText: EditText

    private var fullText: String = ""
    private var anchorIndex = -1
    private var matchLength = 0
    private var editing = false

    private var displaySpannable: Spannable? = null
    private var highlight: BackgroundColorSpan? = null

    init {
        setBackgroundColor(WINDOW_BG_COLOR)

        textView = TextView(context).apply {
            setTextColor(TEXT_COLOR)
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
        bar = TextSelectionBar(context).apply {
            onAnchorPick = { x -> pickAnchor(x + scrollView.scrollX) }
        }

        box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = boxBackground()
            setPadding(dp(BOX_PAD_H), 0, dp(BOX_PAD_H), 0)
        }
        box.addView(
            scrollView,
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

    /** Shows or hides the underline picker bar under the text. */
    fun setSelectionBarVisible(visible: Boolean) {
        bar.visibility = if (visible) View.VISIBLE else View.GONE
    }

    /** Replaces the displayed text, clears the highlight and scrolls to start. */
    fun setText(text: String) {
        cancelEdit()
        fullText = text
        anchorIndex = -1
        matchLength = 0
        renderText()
        bar.clearSelection()
        scrollView.post {
            scrollView.scrollTo(0, 0)
            updateBarSelection()
        }
    }

    /**
     * Sets the word span from the engine result. [anchor] must match the anchor
     * the user picked (stale results are ignored). [length] is the matched
     * length in characters; 0 keeps the provisional single-character highlight.
     */
    fun showWord(anchor: Int, length: Int) {
        if (fullText.isEmpty()) return
        // No anchor yet (initial lookup / after an edit): adopt the host's.
        if (anchorIndex < 0) anchorIndex = anchor.coerceIn(0, fullText.length - 1)
        if (anchor != anchorIndex) return
        matchLength = length.coerceAtLeast(0)
        updateHighlight()
        updateBarSelection()
    }

    /**
     * [contentX] is in the text's own coordinate space (i.e. already includes the
     * horizontal scroll), which is what MotionEvent x is for the TextView but not
     * for the fixed bar.
     */
    private fun pickAnchor(contentX: Float) {
        if (fullText.isEmpty()) return
        val index = charIndexAtContentX(contentX).coerceIn(0, fullText.length - 1)
        if (index == anchorIndex) return
        anchorIndex = index
        matchLength = 0
        updateHighlight()
        updateBarSelection()
        onAnchorChanged?.invoke(index, fullText.substring(index))
    }

    private fun renderText() {
        val sp = SpannableString(fullText)
        displaySpannable = sp
        highlight = null
        textView.setText(sp, TextView.BufferType.SPANNABLE)
        updateHighlight()
        textView.post { updateBarSelection() }
    }

    /** Provisional highlight is a single character until the engine replies. */
    private fun highlightEnd(): Int {
        if (anchorIndex < 0) return anchorIndex
        val length = if (matchLength > 0) matchLength else 1
        return (anchorIndex + length).coerceAtMost(fullText.length)
    }

    private fun updateHighlight() {
        val sp = displaySpannable ?: return
        highlight?.let { runCatching { sp.removeSpan(it) } }
        highlight = null
        val end = highlightEnd()
        if (anchorIndex in 0 until fullText.length && end > anchorIndex) {
            BackgroundColorSpan(HIGHLIGHT_COLOR).also {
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
            setTextColor(TEXT_COLOR)
            setHintTextColor(HINT_COLOR)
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
                ICON_TINT,
                "Clear text"
            ) { editText.setText("") },
            actionButtonParams()
        )
        actions.addView(
            iconActionButton(
                R.drawable.ic_content_copy_24,
                ICON_TINT,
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
                ICON_TINT,
                "Cancel edit"
            ) { cancelEdit() },
            actionButtonParams()
        )
        actions.addView(
            iconActionButton(
                R.drawable.ic_check_24,
                CONFIRM_TINT,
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
            setColor(ACTION_BG_COLOR)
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
        manager.setPrimaryClip(
            android.content.ClipData.newPlainText("ocr", text)
        )
        android.widget.Toast.makeText(context, "Copied", android.widget.Toast.LENGTH_SHORT).show()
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
    }

    private fun commitEdit() {
        if (!editing) return
        val newText = editText.text.toString()
        exitEditMode()
        if (newText.isBlank()) return
        fullText = newText
        anchorIndex = -1
        matchLength = 0
        renderText()
        bar.clearSelection()
        scrollView.post {
            scrollView.scrollTo(0, 0)
            updateBarSelection()
        }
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
        setColor(BOX_FILL_COLOR)
        setStroke(dp(BOX_STROKE_DP), BOX_STROKE_COLOR)
    }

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

        private const val WINDOW_BG_COLOR = 0xFF1E1E1E.toInt()
        private const val BOX_FILL_COLOR = 0xFF262626.toInt()
        private const val BOX_STROKE_COLOR = 0xFF3A3A3A.toInt()
        private const val TEXT_COLOR = 0xFFEAEAEA.toInt()
        private const val HINT_COLOR = 0xFF888888.toInt()
        private const val ACCENT_COLOR = 0xFF60A5FA.toInt()
        private const val HIGHLIGHT_COLOR = 0x883B82F6.toInt()
        private const val TRACK_COLOR = 0xFF3A3A3A.toInt()
        private const val SELECT_COLOR = 0xFF60A5FA.toInt()
        private const val ACTION_BG_COLOR = 0xFF333333.toInt()
        private const val ICON_TINT = 0xFFEAEAEA.toInt()
        private const val CONFIRM_TINT = 0xFF4CAF50.toInt()
    }
}

/**
 * The full-width word-start picker. It is fixed (does not scroll with the text);
 * [OcrSelectionView] converts its x positions to character indices using the
 * current horizontal scroll offset, so the drawn word span always lines up with
 * the characters shown above it.
 */
private class TextSelectionBar(context: Context) : View(context) {

    /** Called with the touch x (in bar space) whenever the user picks a start. */
    var onAnchorPick: ((x: Float) -> Unit)? = null

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = TRACK_COLOR
        strokeCap = Paint.Cap.ROUND
        strokeWidth = dp(3f)
    }
    private val selectionPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = SELECT_COLOR
        strokeCap = Paint.Cap.ROUND
        strokeWidth = dp(6f)
    }
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = SELECT_COLOR }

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
        const val TRACK_COLOR = 0xFF3A3A3A.toInt()
        const val SELECT_COLOR = 0xFF60A5FA.toInt()
    }
}
