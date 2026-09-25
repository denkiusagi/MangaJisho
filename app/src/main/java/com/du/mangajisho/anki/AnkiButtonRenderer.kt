package com.du.mangajisho.anki

/**
 * Emits Yomitan's `action-button-container` HTML for one dictionary entry:
 * one add button per enabled card format. Rendered only when the host passes
 * an [AnkiRenderContext] into `ResultPageBuilder.build` — when null, the page
 * HTML is byte-identical to before (non-destructive integration).
 *
 * Buttons are plain `<a href="mangajisho-anki://add?...">` links (no JS):
 * [DictionaryWebViewClient] intercepts them via [parseAnkiAction].
 * Colors mirror Yomitan's duplicate states: green (add), purple
 * (add-duplicate), orange (overwrite), grayscale (disabled/unknown).
 */
object AnkiButtonRenderer {

    const val SCHEME = "mangajisho-anki"
    const val HOST_ADD = "add"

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
        sb.append("<span class=\"mj-anki-actions\" data-entry=\"").append(entryIndex).append("\">")
        buttons.forEach { button ->
            sb.append(renderButton(entryIndex, button))
        }
        sb.append("</span>")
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
        val glyph = when (button.icon) {
            AddNoteIcon.BIG_CIRCLE -> "&#x2B24;"
            AddNoteIcon.SMALL_CIRCLE -> "&#x2022;"
            AddNoteIcon.BIG_SQUARE -> "&#x25A0;"
            AddNoteIcon.BIG_DIAMOND -> "&#x25C6;"
        }
        val title = "Add to Anki (${escapeAttr(button.formatName)})"
        return if (button.state.disabled || button.state.mode == ButtonMode.DISABLED) {
            "<span class=\"mj-anki-button\" data-mode=\"$modeAttr\" data-icon=\"${button.icon.name}\" title=\"$title\">$glyph</span>"
        } else {
            val href = "$SCHEME://$HOST_ADD?entry=$entryIndex&format=${button.formatIndex}"
            "<a class=\"mj-anki-button\" data-mode=\"$modeAttr\" data-icon=\"${button.icon.name}\" title=\"$title\" href=\"$href\">$glyph</a>"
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
