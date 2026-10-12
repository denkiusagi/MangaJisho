package com.du.mangajisho.overlay

import android.content.Context
import android.graphics.Typeface
import android.text.Editable
import android.text.SpannableString
import android.text.Spanned
import android.text.TextWatcher
import android.text.style.BackgroundColorSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * Debug-only overlay widgets for the window inspector: a small floating "DBG"
 * button plus a bottom-anchored sheet (header + Ctrl+F search + refresh/close
 * + scrollable monospace dump). Plain framework views — no Compose, no
 * changes to the production overlay views. Only instantiated from the
 * service's debug path.
 */
object DebugInspectorViews {

    fun createFab(context: Context): Button = Button(context).apply {
        text = "DBG"
        contentDescription = "Debug window inspector"
        setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
    }

    /**
     * Bottom sheet with a live Ctrl+F search row on top: typing filters the
     * dump, all matches are highlighted, the current one gets a distinct
     * color and is scrolled into view; prev/next step through instances.
     */
    class Sheet(
        context: Context,
        onRefresh: () -> Unit,
        onDetectSource: () -> Unit,
        onClose: () -> Unit
    ) {
        val root: LinearLayout
        private val scroll: ScrollView
        private val body: TextView
        private val query: EditText
        private val count: TextView

        private var fullText = ""
        private var matchStarts: List<Int> = emptyList()
        private var matchLen = 0
        private var current = -1

        init {
            val density = context.resources.displayMetrics.density
            val pad = (12 * density).toInt()
            root = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(0xFF1E1E1E.toInt())
                setPadding(pad, (8 * density).toInt(), pad, pad)
            }
            val header = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val title = TextView(context).apply {
                text = "Window inspector (debug)"
                setTextColor(0xFFE8E6E3.toInt())
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setTypeface(Typeface.DEFAULT, Typeface.BOLD)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            val detectSource = Button(context).apply {
                text = "Detect source"
                setOnClickListener { onDetectSource() }
            }
            val refresh = Button(context).apply {
                text = "Refresh"
                setOnClickListener { onRefresh() }
            }
            val close = Button(context).apply {
                text = "X"
                setOnClickListener { onClose() }
            }
            header.addView(title)
            header.addView(detectSource)
            header.addView(refresh)
            header.addView(close)

            val searchRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            query = EditText(context).apply {
                hint = "Find…"
                isSingleLine = true
                imeOptions = EditorInfo.IME_ACTION_SEARCH
                setTextColor(0xFFE8E6E3.toInt())
                setHintTextColor(0xFF8A8A8A.toInt())
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                addTextChangedListener(object : TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                    override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                    override fun afterTextChanged(s: Editable?) {
                        runSearch(scrollToFirst = true)
                    }
                })
                setOnEditorActionListener { _, actionId, _ ->
                    if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                        step(1)
                        true
                    } else {
                        false
                    }
                }
            }
            count = TextView(context).apply {
                typeface = Typeface.MONOSPACE
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTextColor(0xFFB0B0B0.toInt())
                val side = (8 * density).toInt()
                setPadding(side, 0, side, 0)
            }
            val prev = Button(context).apply {
                text = "↑"
                setOnClickListener { step(-1) }
            }
            val next = Button(context).apply {
                text = "↓"
                setOnClickListener { step(1) }
            }
            searchRow.addView(query)
            searchRow.addView(count)
            searchRow.addView(prev)
            searchRow.addView(next)

            body = TextView(context).apply {
                typeface = Typeface.MONOSPACE
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setTextColor(0xFFE8E6E3.toInt())
                setTextIsSelectable(true)
            }
            scroll = ScrollView(context).apply {
                addView(
                    body,
                    ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    )
                )
            }
            root.addView(
                header,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )
            root.addView(
                searchRow,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )
            root.addView(
                scroll,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    1f
                )
            )
        }

        /** Replaces the dump text and re-applies the active query. */
        fun setText(t: String) {
            fullText = t
            runSearch(scrollToFirst = false)
            if (current >= 0) scrollTo(current)
        }

        private fun runSearch(scrollToFirst: Boolean) {
            val q = query.text.toString()
            matchStarts = if (q.isEmpty()) emptyList() else findAll(fullText, q)
            matchLen = q.length
            current = if (matchStarts.isEmpty()) {
                -1
            } else if (current in matchStarts.indices) {
                current
            } else {
                0
            }
            paint()
            updateCount()
            if (scrollToFirst && current >= 0) scrollTo(current)
        }

        private fun step(delta: Int) {
            if (matchStarts.isEmpty()) return
            current = (current + delta).mod(matchStarts.size)
            paint()
            updateCount()
            scrollTo(current)
        }

        private fun paint() {
            val spanned = SpannableString(fullText)
            for ((index, start) in matchStarts.withIndex()) {
                val end = (start + matchLen).coerceAtMost(fullText.length)
                val color = if (index == current) CURRENT_MATCH else MATCH
                spanned.setSpan(
                    BackgroundColorSpan(color),
                    start,
                    end,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
            }
            // Preserve visible scroll position across repaints (step() scrolls
            // explicitly afterwards).
            val x = scroll.scrollX
            val y = scroll.scrollY
            body.text = spanned
            scroll.scrollTo(x, y)
        }

        private fun updateCount() {
            count.text = if (query.text.isEmpty()) {
                ""
            } else if (current >= 0) {
                "${current + 1}/${matchStarts.size}"
            } else {
                "0/0"
            }
        }

        private fun scrollTo(index: Int) {
            val start = matchStarts.getOrNull(index) ?: return
            body.post {
                val layout = body.layout ?: return@post
                val line = layout.getLineForOffset(start.coerceAtMost(fullText.length))
                // A couple of lines of context above the hit.
                val lineHeight = layout.getLineBottom(line) - layout.getLineTop(line)
                val y = (layout.getLineTop(line) - 2 * lineHeight).coerceAtLeast(0)
                scroll.smoothScrollTo(0, y)
            }
        }

        companion object {
            private const val MATCH = 0xFF6B5B00.toInt()
            private const val CURRENT_MATCH = 0xFFE65100.toInt()
            private const val MAX_MATCHES = 2000

            private fun findAll(haystack: String, needle: String): List<Int> {
                val out = ArrayList<Int>()
                var from = 0
                while (out.size < MAX_MATCHES) {
                    val i = haystack.indexOf(needle, from, ignoreCase = true)
                    if (i < 0) break
                    out.add(i)
                    from = i + needle.length.coerceAtLeast(1)
                }
                return out
            }
        }
    }

    fun createSheet(
        context: Context,
        onRefresh: () -> Unit,
        onDetectSource: () -> Unit,
        onClose: () -> Unit
    ): Sheet = Sheet(context, onRefresh, onDetectSource, onClose)
}
