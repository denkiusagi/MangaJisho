package com.du.mangajisho.ui.settings.widgets

import android.graphics.Typeface
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.ContextThemeWrapper
import android.view.Gravity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import com.amrdeveloper.codeview.CodeView
import com.du.mangajisho.R
import java.util.regex.Pattern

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
    val string: Int,
    val number: Int,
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
    string = 0xFFCE9178.toInt(),
    number = 0xFFB5CEA8.toInt(),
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
    string = 0xFFA31515.toInt(),
    number = 0xFF098658.toInt(),
)

/**
 * Handlebars/HTML syntax patterns, in rough specificity order. CodeView stores
 * them in a HashMap so paint order between overlapping matches is not
 * guaranteed — the patterns are therefore kept mostly disjoint.
 */
private fun syntaxPatterns(p: CodePalette): Map<Pattern, Int> = mapOf(
    Pattern.compile("<!--[\\s\\S]*?-->") to p.htmlComment,
    Pattern.compile("\\{\\{!--[\\s\\S]*?--\\}\\}") to p.comment,
    Pattern.compile("\\{\\{![\\s\\S]*?\\}\\}") to p.comment,
    Pattern.compile("</?[a-zA-Z][^>]*>") to p.htmlTag,
    Pattern.compile("\\{\\{\\s*[#/^>][\\s\\S]*?\\}\\}") to p.block,
    Pattern.compile("\\{\\{[\\s\\S]*?\\}\\}") to p.mustache,
    Pattern.compile("\"[^\"]*\"|'[^']*'") to p.string,
    Pattern.compile("\\b\\d+\\b") to p.number,
)

/**
 * Full-screen code editor for the Yomitan Handlebars field template, backed by
 * AmrDeveloper's **CodeView** (an `AppCompatMultiAutoCompleteTextView`).
 *
 * CodeView requires an AppCompat theme on its context ([R.style.Theme_MangaJisho_CodeEditor]
 * is applied through a [ContextThemeWrapper]), which is why the widget is not
 * instantiated with the app's own theme. Its syntax highlighting rewrites spans
 * on the Editable in place, so the text is read back with `.toString()`.
 */
@Composable
fun HandlebarsCodeEditor(
    value: String,
    onValueChange: (String) -> Unit,
    isDark: Boolean,
    modifier: Modifier = Modifier,
) {
    val onValueChangeState = rememberUpdatedState(onValueChange)
    AndroidView(
        modifier = modifier,
        factory = { context ->
            val palette = if (isDark) DARK_PALETTE else LIGHT_PALETTE
            CodeView(ContextThemeWrapper(context, R.style.Theme_MangaJisho_CodeEditor)).apply {
                val density = resources.displayMetrics.density
                val pad = (12 * density).toInt()

                setBackgroundColor(palette.background)
                setTextColor(palette.text)
                setTypeface(Typeface.MONOSPACE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setGravity(Gravity.TOP or Gravity.START)
                setPadding(pad, pad, pad, pad)
                setHorizontallyScrolling(false)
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
        },
        update = { view ->
            if (view.text.toString() != value) setEditorText(view, value)
        }
    )
}

/**
 * `setTextHighlighted` refuses empty text, so clearing goes through the plain
 * `setText` path (the highlighter then no-ops on an empty buffer anyway).
 */
private fun setEditorText(view: CodeView, value: String) {
    if (value.isEmpty()) view.setText("") else view.setTextHighlighted(value)
}
