package app.mangajisho.anki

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
 * `DictionaryWebViewClient` intercepts them via [parseAnkiAction].
 * All [AddNoteIcon] styles share one plus glyph (inline SVG,
 * `currentColor`); only the container differs. Colors mirror Yomitan's
 * duplicate states: green (add), purple (add-duplicate), orange
 * (overwrite), grayscale (disabled/unknown). [ButtonMode.ADDED] renders a
 * note-card icon that links to `mangajisho-anki://duplicate?...` (intercepted
 * via [parseAnkiDuplicateAction]) so the host can show the matched card, with,
 * when [Button.addAnyway] is set, a dotted connector down to a small add
 * button that runs the normal add flow (honoring duplicate behavior).
 */
object AnkiButtonRenderer {

    const val SCHEME = "mangajisho-anki"
    const val HOST_ADD = "add"

    /** Opens the card that already exists in Anki (the duplicate match). */
    const val HOST_DUPLICATE = "duplicate"

    /** Shared plus glyph: 2.4px rounded strokes on a 16px grid. */
    private const val PLUS_SVG =
        "<svg class=\"mj-anki-glyph\" viewBox=\"0 0 16 16\" aria-hidden=\"true\">" +
            "<path d=\"M8 2.5v11M2.5 8h11\" fill=\"none\" stroke=\"currentColor\"" +
            " stroke-width=\"2.4\" stroke-linecap=\"round\"/></svg>"

    /** Indeterminate spinner (pure CSS animation, no JS needed). */
    private const val SPINNER_SPAN = "<span class=\"mj-spinner\"></span>"

    /** Note-card glyph for the ADDED state: same grid/weight as [PLUS_SVG]. */
    private const val CARD_SVG =
        "<svg class=\"mj-anki-glyph\" viewBox=\"0 0 16 16\" aria-hidden=\"true\">" +
            "<rect x=\"3\" y=\"2.5\" width=\"10\" height=\"11\" rx=\"1.5\" fill=\"none\"" +
            " stroke=\"currentColor\" stroke-width=\"1.8\"/>" +
            "<path d=\"M5.5 6h5M5.5 8.5h5M5.5 11h3\" fill=\"none\" stroke=\"currentColor\"" +
            " stroke-width=\"1.4\" stroke-linecap=\"round\"/></svg>"

    data class Button(
        val formatIndex: Int,
        val state: AnkiButtonState,
        val formatName: String,
        val icon: AddNoteIcon,
        /**
         * Add-anyway mode for the small button under an ADDED icon
         * (ADD_DUPLICATE/OVERWRITE); null = no sub-button.
         */
        val addAnyway: ButtonMode? = null
    )

    /**
     * Builds buttons for one entry: one per configured card format. Without
     * [states] every button renders UNKNOWN (fast first paint); hosts pass
     * the per-format states from the deck probe to re-render with live
     * duplicate states. States match by `formatIndex`, not list position
     * (the states list omits unconfigured/unprobed formats).
     */
    fun buttonsForEntry(
        formats: List<AnkiCardFormat>,
        states: List<AnkiButtonState>? = null
    ): List<Button> =
        formats.mapIndexedNotNull { index, format ->
            if (!format.isConfigured()) return@mapIndexedNotNull null
            // "No button" style: the format exists (it can still be browsed,
            // edited, added to from elsewhere) but shows no button.
            if (format.icon == AddNoteIcon.NONE) return@mapIndexedNotNull null
            val state = states?.firstOrNull { it.formatIndex == index }
                ?: AnkiButtonState(index, ButtonMode.UNKNOWN, disabled = false)
            Button(
                formatIndex = index,
                state = state,
                formatName = format.name,
                icon = format.icon,
                addAnyway = state.addAnyway
            )
        }

    /** Pure URL parsing (JVM-testable, no Android APIs). */
    fun parseAnkiAction(url: String): Pair<Int, Int>? = parseAction(url, HOST_ADD)

    /** Parses `mangajisho-anki://duplicate?entry=N&format=M` (the ADDED icon). */
    fun parseAnkiDuplicateAction(url: String): Pair<Int, Int>? =
        parseAction(url, HOST_DUPLICATE)

    private fun parseAction(url: String, host: String): Pair<Int, Int>? {
        val withoutFragment = url.substringBefore('#')
        val schemePrefix = "$SCHEME://$host"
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
        val entryIndex = entry ?: return null
        val formatIndex = format ?: return null
        return entryIndex to formatIndex
    }

    /** Test surface: the `.actions` wrapper the host skeleton builds around [renderInner]. */
    internal fun renderContainer(entryIndex: Int, buttons: List<Button>): String {
        if (buttons.isEmpty()) return ""
        val sb = StringBuilder()
        sb.append("<div class=\"actions\">")
        sb.append(renderInner(entryIndex, buttons))
        sb.append("</div>")
        return sb.toString()
    }

    /** Just the Anki buttons container (the host may add siblings to `.actions`). */
    fun renderInner(entryIndex: Int, buttons: List<Button>): String {
        if (buttons.isEmpty()) return ""
        val sb = StringBuilder()
        sb.append("<div class=\"note-actions-container\" data-entry=\"")
            .append(entryIndex).append("\">")
        buttons.forEach { button ->
            sb.append("<div class=\"action-button-container\" data-card-format-index=\"")
                .append(button.formatIndex).append("\">")
            sb.append(renderButton(entryIndex, button))
            sb.append("</div>")
        }
        sb.append("</div>")
        return sb.toString()
    }

    /**
     * Inner markup of one `.action-button-container` (link/span/stack). Hosts
     * use this for JS in-place patching (`mjPatchAnki`); identical to what a
     * full rebuild would emit for the same button.
     */
    internal fun renderButton(entryIndex: Int, button: Button): String {
        val modeAttr = when (button.state.mode) {
            ButtonMode.ADD -> "add"
            ButtonMode.ADD_DUPLICATE -> "add-duplicate"
            ButtonMode.OVERWRITE -> "overwrite"
            ButtonMode.DISABLED -> "disabled"
            ButtonMode.UNKNOWN -> "unknown"
            ButtonMode.ADDED -> "added"
            ButtonMode.LOADING -> "loading"
        }
        if (button.state.mode == ButtonMode.ADDED) {
            return renderAdded(entryIndex, button, modeAttr)
        }
        if (button.state.mode == ButtonMode.LOADING) {
            // Throbber while the add flow runs: non-clickable span (taps are
            // swallowed by the client anyway), spinner glyph.
            val attrs = "class=\"mj-anki-button\" data-mode=\"$modeAttr\"" +
                " data-icon=\"${button.icon.name}\" title=\"Adding to Anki…\""
            return "<span $attrs>$SPINNER_SPAN</span>"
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

    /**
     * ADDED stack: note-card icon linking to the matched duplicate card (the
     * host shows it in the dictionary WebView), a dotted connector, and
     * optionally the small add-anyway button running the normal add flow
     * (duplicate behavior applies).
     */
    private fun renderAdded(entryIndex: Int, button: Button, modeAttr: String): String {
        val title = "Already in Anki (${escapeAttr(button.formatName)}) — tap to view"
        val cardHref = "$SCHEME://$HOST_DUPLICATE?entry=$entryIndex&format=${button.formatIndex}"
        val sb = StringBuilder()
        sb.append("<span class=\"mj-anki-stack\">")
        sb.append("<a class=\"mj-anki-button\" data-mode=\"$modeAttr\"")
        sb.append(" data-icon=\"${button.icon.name}\" title=\"$title\"")
        sb.append(" href=\"$cardHref\">$CARD_SVG</a>")
        button.addAnyway?.let { anyway ->
            if (anyway == ButtonMode.LOADING) {
                sb.append("<span class=\"mj-anki-dots\"></span>")
                sb.append("<span class=\"mj-anki-button mj-anki-add-anyway\" data-mode=\"loading\"")
                sb.append(" data-icon=\"${button.icon.name}\"")
                sb.append(" title=\"Adding to Anki…\">")
                sb.append(SPINNER_SPAN).append("</span>")
                return@let
            }
            val anywayAttr = when (anyway) {
                ButtonMode.ADD_DUPLICATE -> "add-duplicate"
                ButtonMode.OVERWRITE -> "overwrite"
                else -> "add"
            }
            val href = "$SCHEME://$HOST_ADD?entry=$entryIndex&format=${button.formatIndex}"
            sb.append("<span class=\"mj-anki-dots\"></span>")
            sb.append("<a class=\"mj-anki-button mj-anki-add-anyway\" data-mode=\"$anywayAttr\"")
            sb.append(" data-icon=\"${button.icon.name}\"")
            sb.append(" title=\"Add to Anki (${escapeAttr(button.formatName)})\"")
            sb.append(" href=\"$href\">$PLUS_SVG</a>")
        }
        sb.append("</span>")
        return sb.toString()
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
