package com.du.mangajisho.anki

/**
 * Emits Yomitan-positioned `actions` HTML for one dictionary entry: one
 * small Material-3 "+" button per enabled card format, floated top-right of
 * the entry header exactly where Yomitan puts its
 * `.actions > .note-actions-container > .action-button-container` buttons
 * (see `references/yomitan/ext/templates-display.html`).
 *
 * Rendered only when the host passes an [AnkiRenderContext] into
 * `ResultPageBuilder.build` — when null, the page HTML is byte-identical to
 * before (non-destructive integration).
 *
 * Buttons are plain `<a href="mangajisho-anki://add?...">` links (no JS):
 * [DictionaryWebViewClient] intercepts them via [parseAnkiAction].
 * All seven [AddNoteIcon] styles share one plus glyph (inline SVG,
 * `currentColor`); only the container differs. Colors mirror Yomitan's
 * duplicate states: green (add), purple (add-duplicate), orange
 * (overwrite), grayscale (disabled/unknown).
 */
object AnkiButtonRenderer {

    const val SCHEME = "mangajisho-anki"
    const val HOST_ADD = "add"

    /** Shared plus glyph: 2.4px rounded strokes on a 16px grid. */
    private const val PLUS_SVG =
        "<svg class=\"mj-anki-plus\" viewBox=\"0 0 16 16\" aria-hidden=\"true\">" +
            "<path d=\"M8 2.5v11M2.5 8h11\" fill=\"none\" stroke=\"currentColor\"" +
            " stroke-width=\"2.4\" stroke-linecap=\"round\"/></svg>"

    data class Button(
        val formatIndex: Int,
        val state: AnkiButtonState,
        val formatName: String,
        val icon: AddNoteIcon
    )

    /** Pure URL parsing (JVM-testable, no Android APIs). */
    fun parseAnkiAction(url: String): Pair<Int, Int>? {
        val withoutFragment = url.substringBefore('#')
        val schemePrefix = "$SCHEME://$HOST_ADD"
        val qIndex = withoutFragment.indexOf('?')
        val head = if (qIndex < 0) withoutFragment else withoutFragment.substring(0, qIndex)
        if (!head.equals(schemePrefix, ignoreCase = true)) return null
        if (qIndex < 0) return null
        var entry: Int? = null
        var format: Int? = null
        withoutFragment.substring(qIndex + 1).split('&').forEach { param ->
            val key = param.substringBefore('=')
            val value = param.substringAfter('=', "")
            when (key) {
                "entry" -> entry = value.toIntOrNull()
                "format" -> format = value.toIntOrNull()
            }
        }
        return if (entry != null && format != null) entry!! to format!! else null
    }

    fun renderContainer(entryIndex: Int, buttons: List<Button>): String {
        if (buttons.isEmpty()) return ""
        val sb = StringBuilder()
        sb.append("<div class=\"actions\"><div class=\"note-actions-container\" data-entry=\"")
            .append(entryIndex).append("\">")
        buttons.forEach { button ->
            sb.append("<div class=\"action-button-container\" data-card-format-index=\"")
                .append(button.formatIndex).append("\">")
            sb.append(renderButton(entryIndex, button))
            sb.append("</div>")
        }
        sb.append("</div></div>")
        return sb.toString()
    }

    private fun renderButton(entryIndex: Int, button: Button): String {
        val modeAttr = when (button.state.mode) {
            ButtonMode.ADD -> "add"
            ButtonMode.ADD_DUPLICATE -> "add-duplicate"
            ButtonMode.OVERWRITE -> "overwrite"
            ButtonMode.DISABLED -> "disabled"
            ButtonMode.UNKNOWN -> "unknown"
        }
        val title = "Add to Anki (${escapeAttr(button.formatName)})"
        val attrs = "class=\"mj-anki-button\" data-mode=\"$modeAttr\"" +
            " data-icon=\"${button.icon.name}\" title=\"$title\""
        return if (button.state.disabled || button.state.mode == ButtonMode.DISABLED) {
            "<span $attrs>$PLUS_SVG</span>"
        } else {
            val href = "$SCHEME://$HOST_ADD?entry=$entryIndex&format=${button.formatIndex}"
            "<a $attrs href=\"$href\">$PLUS_SVG</a>"
        }
    }

    private fun escapeAttr(s: String): String = buildString {
        for (c in s) {
            when (c) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                else -> append(c)
            }
        }
    }
}

/**
 * What the hosts (Search tab / popup) pass into the page builder. Null (or
 * [enabled] false / empty [buttonsForEntry]) means no Anki HTML is emitted.
 */
data class AnkiRenderContext(
    val enabled: Boolean = false,
    val buttonsForEntry: (entryIndex: Int) -> List<AnkiButtonRenderer.Button> = { emptyList() }
) {
    companion object {
        fun disabled() = AnkiRenderContext(enabled = false)
    }
}
