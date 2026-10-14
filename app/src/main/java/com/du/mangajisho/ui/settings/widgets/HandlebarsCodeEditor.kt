package com.du.mangajisho.ui.settings.widgets

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import com.amrdeveloper.codeview.CodeView
import com.amrdeveloper.codeview.Token
import com.du.mangajisho.R
import java.util.regex.Pattern
import kotlin.math.max

/**
 * Syntax colours for the Handlebars/HTML template source. The editor view is a
 * plain Android widget (CodeView), so the palette is passed in rather than
 * resolved from Compose's theme.
 */
private data class CodePalette(
    val background: Int,
    val text: Int,
    val lineNumber: Int,
    val htmlComment: Int,
    val comment: Int,
    val htmlTag: Int,
    val block: Int,
    val mustache: Int,
)

private val DARK_PALETTE = CodePalette(
    background = 0xFF1E1E1E.toInt(),
    text = 0xFFD4D4D4.toInt(),
    lineNumber = 0xFF858585.toInt(),
    htmlComment = 0xFF6A9955.toInt(),
    comment = 0xFF6A9955.toInt(),
    htmlTag = 0xFF569CD6.toInt(),
    block = 0xFFC586C0.toInt(),
    mustache = 0xFFDCDCAA.toInt(),
)

private val LIGHT_PALETTE = CodePalette(
    background = 0xFFFAF9FD.toInt(),
    text = 0xFF1B1B1F.toInt(),
    lineNumber = 0xFF8A8A8E.toInt(),
    htmlComment = 0xFF6A737D.toInt(),
    comment = 0xFF008000.toInt(),
    htmlTag = 0xFF005CC5.toInt(),
    block = 0xFF6F42C1.toInt(),
    mustache = 0xFF795E26.toInt(),
)

/**
 * Handlebars/HTML syntax patterns.
 *
 * These must be **mutually exclusive**. CodeView copies them into a `HashMap`,
 * and when two patterns match the same characters the span applied last wins —
 * which, with HashMap iteration order over `Pattern` keys (identity hash), is
 * effectively random per process. Overlapping patterns therefore make a token's
 * colour change on every app launch. Keeping them disjoint makes paint order
 * irrelevant, so the colours are stable.
 *
 * The mustache pattern deliberately excludes the `!` (comment) and `#/^>` (block)
 * openers, and the HTML-tag pattern is tempered to stop before any `{{`, so a
 * `{{...}}` inside a tag is coloured by the mustache pattern only. String and
 * number literals are not highlighted separately: they only ever occur *inside*
 * mustaches/tags, so colouring them would overlap by definition.
 */
private fun syntaxPatterns(p: CodePalette): Map<Pattern, Int> = mapOf(
    Pattern.compile("<!--[\\s\\S]*?-->") to p.htmlComment,
    Pattern.compile("\\{\\{![\\s\\S]*?\\}\\}") to p.comment,
    Pattern.compile("\\{\\{~?\\s*[#/^>][\\s\\S]*?\\}\\}") to p.block,
    Pattern.compile("\\{\\{(?!!)(?!~?\\s*[#/^>])[\\s\\S]*?\\}\\}") to p.mustache,
    Pattern.compile("</?[a-zA-Z](?:(?!\\{\\{)[^>])*>") to p.htmlTag,
)

/**
 * Full-screen code editor for the Yomitan Handlebars field template, backed by
 * AmrDeveloper's **CodeView** (an `AppCompatMultiAutoCompleteTextView`).
 *
 * CodeView requires an AppCompat theme on its context ([R.style.Theme_MangaJisho_CodeEditor]
 * is applied through a [ContextThemeWrapper]), which is why the widget is not
 * instantiated with the app's own theme. Its syntax highlighting rewrites spans
 * on the Editable in place, so the text is read back with `.toString()`.
 *
 * The editor never soft-wraps: a line stays one line and is reached by
 * scrolling horizontally. It is wrapped in a [CodeEditorHost] with draggable
 * scrollbars on the right and bottom edges (a TextView's own scrollbars are
 * draw-only, so custom views read the scroll metrics and drive the editor with
 * `scrollTo`).
 */
@Composable
fun HandlebarsCodeEditor(
    value: String,
    onValueChange: (String) -> Unit,
    isDark: Boolean,
    modifier: Modifier = Modifier,
    controller: HandlebarsEditorController? = null,
) {
    val onValueChangeState = rememberUpdatedState(onValueChange)
    AndroidView(
        modifier = modifier,
        factory = { context ->
            val palette = if (isDark) DARK_PALETTE else LIGHT_PALETTE
            val themed = ContextThemeWrapper(context, R.style.Theme_MangaJisho_CodeEditor)
            val density = context.resources.displayMetrics.density
            val pad = (12 * density).toInt()
            val vBar = (28 * density).toInt()
            val hBar = (24 * density).toInt()

            val editor = EditorCodeView(themed).apply {
                setBackgroundColor(palette.background)
                setTextColor(palette.text)
                setTypeface(Typeface.MONOSPACE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setGravity(Gravity.TOP or Gravity.START)
                // Right padding keeps the vertical scrollbar gutter free of text
                // (the horizontal bar lives below the editor, not over it).
                setPadding(pad, pad, pad + vBar, pad)
                // No soft wrapping: each line stays one line, reached by scrolling.
                setHorizontallyScrolling(true)
                // No autocomplete/spellcheck: this is source code, not prose.
                inputType = InputType.TYPE_CLASS_TEXT or
                    InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                    InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS

                setEnableLineNumber(true)
                setLineNumberTextColor(palette.lineNumber)
                setLineNumberTextSize(12f * density)
                setLineNumberTypeface(Typeface.MONOSPACE)

                setHighlightWhileTextChanging(false)
                setUpdateDelayTime(150)
                setSyntaxPatternsMap(syntaxPatterns(palette))
                // Find-match highlight (drawn behind the text, so syntax colours
                // stay readable on top of it).
                setMatchingHighlightColor(0x66FFC107.toInt())

                setEditorText(this, value)
                addTextChangedListener(object : TextWatcher {
                    override fun beforeTextChanged(
                        s: CharSequence, start: Int, count: Int, after: Int
                    ) = Unit

                    override fun onTextChanged(
                        s: CharSequence, start: Int, before: Int, count: Int
                    ) {
                        onValueChangeState.value(s.toString())
                    }

                    override fun afterTextChanged(s: Editable) = Unit
                })
            }
            controller?.attach(editor)
            CodeEditorHost(themed, editor, vBar, hBar)
        },
        update = { host ->
            if (host.editor.text.toString() != value) setEditorText(host.editor, value)
        }
    )
}

/**
 * Drives CodeView's built-in find from Compose. [search] compiles a
 * case-insensitive literal pattern, highlights every match and returns how many
 * there are; [next]/[prev] step through them and scroll the current one into
 * view.
 */
class HandlebarsEditorController {
    private var editor: CodeView? = null

    internal fun attach(editor: CodeView) {
        this.editor = editor
    }

    /** Highlights all matches of [query] and focuses the first. Returns the count. */
    fun search(query: String): Int {
        val e = editor ?: return 0
        e.clearMatches()
        if (query.isEmpty()) return 0
        val tokens = e.findMatches("(?i)" + Pattern.quote(query))
        if (tokens.isNotEmpty()) focus(e.findNextMatch())
        return tokens.size
    }

    fun next() {
        focus(editor?.findNextMatch())
    }

    fun prev() {
        focus(editor?.findPrevMatch())
    }

    fun clear() {
        editor?.clearMatches()
    }

    private fun focus(token: Token?) {
        val e = editor ?: return
        val t = token ?: return
        val layout = e.layout ?: return
        val line = layout.getLineForOffset(t.start)
        val y = max(0, layout.getLineTop(line) - e.paddingTop)
        val x = max(0, layout.getPrimaryHorizontal(t.start).toInt() - e.paddingLeft)
        e.scrollTo(x, y)
    }
}

/**
 * Holds the code view plus its draggable scrollbars. The vertical bar overlays
 * the editor's right gutter; the horizontal bar sits in its own row below the
 * editor so it never covers the last line.
 */
private class CodeEditorHost(
    context: Context,
    val editor: EditorCodeView,
    vBarPx: Int,
    hBarPx: Int,
) : LinearLayout(context) {
    init {
        orientation = VERTICAL

        val vBar = EditorScrollbar(context, editor, Orientation.VERTICAL)
        val hBar = EditorScrollbar(context, editor, Orientation.HORIZONTAL)
        // One hook drives both bars from any scroll source (see EditorCodeView).
        editor.onScroll = {
            vBar.invalidate()
            hBar.invalidate()
        }

        val editorFrame = FrameLayout(context).apply {
            addView(
                editor,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
            )
            addView(
                vBar,
                FrameLayout.LayoutParams(vBarPx, FrameLayout.LayoutParams.MATCH_PARENT, Gravity.END)
            )
        }
        addView(
            editorFrame,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        )
        addView(hBar, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, hBarPx))
    }
}

/**
 * `CodeView` with its scroll metrics exposed: `computeVerticalScrollRange/Extent`
 * are `protected` on `TextView`, `computeVerticalScrollOffset` on `View`, and
 * the horizontal range must be measured from the layout (TextView's own
 * `computeHorizontalScrollRange` returns the un-wrapped layout width, which is
 * a sentinel for a horizontally-scrolling view).
 */
private class EditorCodeView(context: Context) : CodeView(context) {

    /**
     * Fired whenever the editor's scroll position changes. A TextView scrolls
     * two ways: `scrollTo` (which fires `onScrollChanged`) and its `Scroller`
     * (which assigns `mScrollX`/`mScrollY` directly inside `computeScroll`), so
     * both are hooked or touch/fling scrolling would leave the bars behind.
     */
    var onScroll: (() -> Unit)? = null

    override fun onScrollChanged(l: Int, t: Int, oldl: Int, oldt: Int) {
        super.onScrollChanged(l, t, oldl, oldt)
        onScroll?.invoke()
    }

    override fun computeScroll() {
        super.computeScroll()
        onScroll?.invoke()
    }

    fun scrollRange(): Int = computeVerticalScrollRange()
    fun scrollExtent(): Int = computeVerticalScrollExtent()
    fun scrollOffset(): Int = computeVerticalScrollOffset()

    /** Width of the widest laid-out line, in layout coordinates. */
    fun widestLine(): Float {
        val layout = layout ?: return 0f
        var widest = 0f
        for (i in 0 until layout.lineCount) {
            widest = max(widest, layout.getLineWidth(i))
        }
        return widest
    }
}

private enum class Orientation { VERTICAL, HORIZONTAL }

/**
 * Draggable scrollbar for [editor] along one axis. It reads the editor's scroll
 * metrics and drives it with `scrollTo`, so the thumb can be grabbed and pulled
 * (a platform TextView scrollbar is draw-only). The touch target spans the whole
 * gutter while the drawn thumb stays thin, so it is easy to grab without looking
 * heavy.
 */
private class EditorScrollbar(
    context: Context,
    private val editor: EditorCodeView,
    private val orientation: Orientation,
) : View(context) {

    private val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x809E9EA4.toInt() }
    private val density = resources.displayMetrics.density
    private val thumbThicknessPx = 6f * density
    private val minThumbPx = 32f * density

    private var dragging = false
    private var grabOffset = 0f

    private class Metrics(
        val thumbLength: Float,
        val maxThumbStart: Float,
        val maxScroll: Float,
        val thumbStart: Float,
    )

    private fun metrics(): Metrics? {
        val horizontal = orientation == Orientation.HORIZONTAL
        val trackLength = (if (horizontal) width else height).toFloat()
        val range: Float
        val extent: Float
        val offset: Float
        if (horizontal) {
            range = editor.widestLine()
            extent = (editor.width - editor.paddingLeft - editor.paddingRight).toFloat()
            offset = editor.scrollX.toFloat()
        } else {
            range = editor.scrollRange().toFloat()
            extent = editor.scrollExtent().toFloat()
            offset = editor.scrollOffset().toFloat()
        }
        if (range <= 0f || extent <= 0f || range <= extent) return null
        val thumbLength = max(minThumbPx, trackLength * extent / range).coerceAtMost(trackLength)
        val maxThumbStart = trackLength - thumbLength
        val maxScroll = range - extent
        val thumbStart = if (maxScroll <= 0f) 0f else maxThumbStart * (offset / maxScroll)
        return Metrics(
            thumbLength, maxThumbStart, maxScroll, thumbStart.coerceIn(0f, maxThumbStart)
        )
    }

    override fun onDraw(canvas: Canvas) {
        val m = metrics() ?: return
        val half = thumbThicknessPx / 2f
        if (orientation == Orientation.HORIZONTAL) {
            val cy = height / 2f
            canvas.drawRoundRect(
                m.thumbStart, cy - half, m.thumbStart + m.thumbLength, cy + half,
                half, half, thumbPaint
            )
        } else {
            val cx = width / 2f
            canvas.drawRoundRect(
                cx - half, m.thumbStart, cx + half, m.thumbStart + m.thumbLength,
                half, half, thumbPaint
            )
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val m = metrics() ?: return false
        val pos = if (orientation == Orientation.HORIZONTAL) event.x else event.y
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                dragging = true
                grabOffset = if (pos in m.thumbStart..(m.thumbStart + m.thumbLength)) {
                    pos - m.thumbStart
                } else {
                    m.thumbLength / 2f
                }
                parent?.requestDisallowInterceptTouchEvent(true)
                dragTo(pos - grabOffset, m)
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (dragging) dragTo(pos - grabOffset, m)
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                dragging = false
                parent?.requestDisallowInterceptTouchEvent(false)
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun dragTo(thumbStart: Float, m: Metrics) {
        val clamped = thumbStart.coerceIn(0f, m.maxThumbStart)
        val scroll = if (m.maxThumbStart <= 0f) 0f else m.maxScroll * (clamped / m.maxThumbStart)
        if (orientation == Orientation.HORIZONTAL) {
            editor.scrollTo(scroll.toInt(), editor.scrollY)
        } else {
            editor.scrollTo(editor.scrollX, scroll.toInt())
        }
        invalidate()
    }
}

/**
 * `setTextHighlighted` refuses empty text, so clearing goes through the plain
 * `setText` path (the highlighter then no-ops on an empty buffer anyway).
 */
private fun setEditorText(view: CodeView, value: String) {
    if (value.isEmpty()) view.setText("") else view.setTextHighlighted(value)
}
