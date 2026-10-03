package com.du.mangajisho.audio

/**
 * Emits the per-entry "play audio" button, rendered to the right of the Anki
 * add buttons in the entry header (same `.actions` row, Yomitan's
 * `data-action="play-audio"` position).
 *
 * Like the Anki buttons this is a plain
 * `<a href="mangajisho-audio://play?...">` link (no JS):
 * [DictionaryWebViewClient] intercepts it via [parseAudioAction] and the host
 * plays the entry's audio through [AudioManager].
 */
object AudioButtonRenderer {

    const val SCHEME = "mangajisho-audio"
    const val HOST_PLAY = "play"

    /** Per-entry playback state for the play-audio button. */
    enum class AudioPlayState { IDLE, LOADING, ERROR }

    /** Speaker glyph on the same 16px grid as the Anki plus glyph. */
    private const val SPEAKER_SVG =
        "<svg class=\"mj-audio-glyph\" viewBox=\"0 0 16 16\" aria-hidden=\"true\">" +
            "<path d=\"M2.5 6v4h2.6L9 13.2V2.8L5.1 6H2.5z\" fill=\"currentColor\"/>" +
            "<path d=\"M10.8 5.4a3.6 3.6 0 0 1 0 5.2M12.6 3.6a6 6 0 0 1 0 8.8\" fill=\"none\"" +
            " stroke=\"currentColor\" stroke-width=\"1.6\" stroke-linecap=\"round\"/></svg>"

    /** Pure URL parsing (JVM-testable, no Android APIs). */
    fun parseAudioAction(url: String): Int? {
        val withoutFragment = url.substringBefore('#')
        val schemePrefix = "$SCHEME://$HOST_PLAY"
        val qIndex = withoutFragment.indexOf('?')
        val head = if (qIndex < 0) withoutFragment else withoutFragment.substring(0, qIndex)
        if (!head.equals(schemePrefix, ignoreCase = true)) return null
        if (qIndex < 0) return null
        var entry: Int? = null
        withoutFragment.substring(qIndex + 1).split('&').forEach { param ->
            val key = param.substringBefore('=')
            val value = param.substringAfter('=', "")
            if (key == "entry") entry = value.toIntOrNull()
        }
        return entry
    }

    fun renderButton(entryIndex: Int, state: AudioPlayState = AudioPlayState.IDLE): String {
        val href = "$SCHEME://$HOST_PLAY?entry=$entryIndex"
        val modeAttr = when (state) {
            AudioPlayState.IDLE -> "idle"
            AudioPlayState.LOADING -> "loading"
            AudioPlayState.ERROR -> "error"
        }
        // LOADING swaps the speaker for a CSS throbber; ERROR keeps the
        // speaker with a cross over it (CSS ::after). Taps are always
        // intercepted by the host (state transitions re-render the page).
        val inner = if (state == AudioPlayState.LOADING) {
            "<span class=\"mj-spinner\"></span>"
        } else {
            SPEAKER_SVG
        }
        return "<a class=\"mj-audio-button\" data-mode=\"$modeAttr\" data-icon=\"TONAL\"" +
            " title=\"Play audio\" href=\"$href\">$inner</a>"
    }

    // ---- Debug view (all sources, playable) ----

    const val DEBUG_SCHEME = "mangajisho-audio-debug"
    const val DEBUG_HOST_OPEN = "open"
    const val DEBUG_HOST_PLAY = "play"

    /** List/bug glyph for the debug button (same 16px grid). */
    private const val DEBUG_SVG =
        "<svg class=\"mj-audio-debug-glyph\" viewBox=\"0 0 16 16\" aria-hidden=\"true\">" +
            "<path d=\"M2.5 4h11M2.5 8h11M2.5 12h7\" fill=\"none\" stroke=\"currentColor\"" +
            " stroke-width=\"1.8\" stroke-linecap=\"round\"/>" +
            "<circle cx=\"12.5\" cy=\"12\" r=\"1.6\" fill=\"currentColor\"/></svg>"

    sealed interface DebugAction {
        data class Open(val entry: Int) : DebugAction
        data class Play(val entry: Int, val sourceId: String, val index: Int) : DebugAction
    }

    fun renderDebugButton(entryIndex: Int, loading: Boolean = false): String {
        val href = "$DEBUG_SCHEME://$DEBUG_HOST_OPEN?entry=$entryIndex"
        val modeAttr = if (loading) "loading" else "idle"
        // LOADING swaps the list glyph for the same CSS throbber the
        // play-audio button uses (shown while the debug page resolves).
        val inner = if (loading) "<span class=\"mj-spinner\"></span>" else DEBUG_SVG
        return "<a class=\"mj-audio-debug-button\" data-mode=\"$modeAttr\" data-icon=\"TONAL\"" +
            " title=\"Audio sources (debug)\" href=\"$href\">$inner</a>"
    }

    /** Pure URL parsing (JVM-testable, no Android APIs). */
    fun parseAudioDebugAction(url: String): DebugAction? {
        val withoutFragment = url.substringBefore('#')
        val qIndex = withoutFragment.indexOf('?')
        val head = if (qIndex < 0) withoutFragment else withoutFragment.substring(0, qIndex)
        val entry: Int?
        val params: Map<String, String>
        if (qIndex < 0) return null
        params = withoutFragment.substring(qIndex + 1).split('&').mapNotNull { param ->
            val key = param.substringBefore('=')
            val value = param.substringAfter('=', "")
            if (key.isNotEmpty()) key to value else null
        }.toMap()
        entry = params["entry"]?.toIntOrNull() ?: return null
        return when {
            head.equals("$DEBUG_SCHEME://$DEBUG_HOST_OPEN", ignoreCase = true) ->
                DebugAction.Open(entry)
            head.equals("$DEBUG_SCHEME://$DEBUG_HOST_PLAY", ignoreCase = true) -> {
                val sourceId = params["source"]?.takeIf { it.isNotBlank() } ?: return null
                val index = params["index"]?.toIntOrNull() ?: return null
                DebugAction.Play(entry, sourceId, index)
            }
            else -> null
        }
    }

    fun renderDebugPlayButton(entryIndex: Int, sourceId: String, index: Int): String {
        val href = "$DEBUG_SCHEME://$DEBUG_HOST_PLAY?entry=$entryIndex&source=$sourceId&index=$index"
        return "<a class=\"mj-audio-debug-play\" href=\"$href\">$SPEAKER_SVG</a>"
    }
}
