package app.mangajisho.audio

/**
 * Builds the audio debug page: every source's resolved recordings for one
 * expression, each playable. Hosts load it into the dictionary WebView in
 * place of results (back navigation is the host's own history); taps come
 * back through [AudioButtonRenderer.parseAudioDebugAction] with no JS.
 */
object AudioDebugPageBuilder {

    /** Interpolated into an inline stylesheet; validate against it. */
    private val CSS_HEX_COLOR =
        java.util.regex.Pattern.compile("#[0-9a-fA-F]{1,8}")

    /** One source's resolution outcome for the debug page. */
    data class DebugSource(
        val type: AudioSourceType,
        val enabled: Boolean,
        /** Null when resolution itself failed (see [error]). */
        val infos: List<AudioDownloader.AudioInfo>?,
        val error: String? = null,
        /** How long this source took to resolve (diagnostics). */
        val elapsedMs: Long = 0
    )

    fun build(
        term: String,
        reading: String,
        entryIndex: Int,
        sources: List<DebugSource>,
        darkMode: Boolean,
        backgroundColor: String,
        /** Total resolve time across all sources (diagnostics footer). */
        resolvedMs: Long? = null
    ): String {
        val body = StringBuilder()
        body.append("<div class=\"mj-dbg-head\">")
        body.append("<div class=\"mj-dbg-title\">").append(escape(term)).append("</div>")
        if (reading.isNotEmpty() && reading != term) {
            body.append("<div class=\"mj-dbg-reading\">").append(escape(reading)).append("</div>")
        }
        body.append("<div class=\"mj-dbg-sub\">audio responses by source (debug)</div>")
        body.append("</div>")
        sources.forEach { source ->
            body.append("<div class=\"mj-dbg-source\" data-source=\"")
                .append(source.type.id).append("\" data-enabled=\"").append(source.enabled).append("\">")
            body.append("<div class=\"mj-dbg-source-head\">")
            body.append("<span class=\"mj-dbg-source-name\">").append(escape(source.type.displayName)).append("</span>")
            if (!source.enabled) {
                body.append("<span class=\"mj-dbg-tag\">disabled</span>")
            }
            body.append("<span class=\"mj-dbg-count\">").append(countText(source))
            if (source.elapsedMs > 0) {
                body.append(" · ").append(formatMs(source.elapsedMs))
            }
            body.append("</span>")
            body.append("</div>")
            val infos = source.infos
            when {
                infos == null -> {
                    body.append("<div class=\"mj-dbg-error\">")
                        .append(escape(source.error ?: "resolution failed")).append("</div>")
                }
                infos.isEmpty() -> {
                    body.append("<div class=\"mj-dbg-empty\">no recordings</div>")
                }
                else -> {
                    body.append("<ol class=\"mj-dbg-list\">")
                    infos.forEachIndexed { index, info ->
                        body.append("<li class=\"mj-dbg-item\">")
                        body.append(
                            AudioButtonRenderer.renderDebugPlayButton(
                                entryIndex, source.type.id, index
                            )
                        )
                        body.append("<div class=\"mj-dbg-item-body\">")
                        body.append("<div class=\"mj-dbg-item-name\">")
                            .append(escape(info.name ?: fileNameOf(info.url))).append("</div>")
                        body.append("<div class=\"mj-dbg-item-url\">")
                            .append(escape(info.url)).append("</div>")
                        body.append("</div></li>")
                    }
                    body.append("</ol>")
                }
            }
            body.append("</div>")
        }
        if (resolvedMs != null) {
            body.append("<div class=\"mj-dbg-time\">resolved in ")
                .append(formatMs(resolvedMs)).append(" (parallel)</div>")
        }

        // Same rule as ResultPageBuilder: the color is interpolated raw into an
        // inline stylesheet, so non-hex values fall back to the theme default.
        val bg = if (CSS_HEX_COLOR.matcher(backgroundColor).matches())
            backgroundColor else "#ffffff"
        val fg = if (darkMode) "#d4d4d4" else "#1f1f1f"
        val dim = if (darkMode) "#9a9a9a" else "#666666"
        val card = if (darkMode) "#2d2d2d" else "#f1f1f1"
        val accent = if (darkMode) "#4a91ed" else "#1a73e8"
        return """
        <!DOCTYPE html>
        <html lang="ja">
        <head>
        <meta charset="utf-8"/>
        <meta name="viewport" content="width=device-width, initial-scale=1"/>
        <style>
        html, body { margin: 0; padding: 0; background: $bg; }
        body {
            font-family: -apple-system, 'Segoe UI', Roboto, 'Noto Sans JP', sans-serif;
            font-size: 14px; line-height: 1.5; color: $fg;
            padding: 12px;
        }
        .mj-dbg-head { margin-bottom: 12px; }
        .mj-dbg-title { font-size: 22px; }
        .mj-dbg-reading { font-size: 13px; color: $dim; }
        .mj-dbg-sub { font-size: 12px; color: $dim; }
        .mj-dbg-source {
            background: $card; border-radius: 10px;
            padding: 10px 12px; margin-bottom: 8px;
        }
        .mj-dbg-source[data-enabled=false] { opacity: 0.65; }
        .mj-dbg-source-head {
            display: flex; align-items: center; gap: 8px;
            font-weight: bold; margin-bottom: 6px;
        }
        .mj-dbg-source-name { flex: 1 1 auto; }
        .mj-dbg-tag, .mj-dbg-count {
            font-weight: normal; font-size: 12px; color: $dim;
        }
        .mj-dbg-tag {
            border: 1px solid $dim; border-radius: 8px;
            padding: 0 6px;
        }
        .mj-dbg-list { margin: 0; padding: 0; list-style: none; }
        .mj-dbg-item {
            display: flex; align-items: flex-start; gap: 8px;
            padding: 6px 0;
        }
        .mj-dbg-item + .mj-dbg-item { border-top: 1px solid $dim; }
        .mj-audio-debug-play {
            flex: 0 0 auto;
            display: inline-flex; align-items: center; justify-content: center;
            width: 26px; height: 26px; border-radius: 50%;
            background: $accent; color: #ffffff; text-decoration: none;
            margin-top: 1px;
        }
        .mj-audio-debug-play .mj-audio-glyph { width: 14px; height: 14px; }
        .mj-dbg-item-body { flex: 1 1 auto; min-width: 0; }
        .mj-dbg-item-name { overflow-wrap: anywhere; }
        .mj-dbg-item-url {
            font-size: 11px; color: $dim;
            overflow-wrap: anywhere;
        }
        .mj-dbg-empty, .mj-dbg-error { font-size: 13px; color: $dim; }
        .mj-dbg-error { color: #d9534f; }
        .mj-dbg-time { font-size: 12px; color: $dim; margin-top: 4px; }
        </style>
        </head>
        <body>
        $body
        </body>
        </html>
        """.trimIndent()
    }

    private fun countText(source: DebugSource): String {
        val infos = source.infos
        return when {
            infos == null -> "error"
            infos.isEmpty() -> "0 recordings"
            infos.size == 1 -> "1 recording"
            else -> "${infos.size} recordings"
        }
    }

    private fun fileNameOf(url: String): String =
        url.substringBefore('?').substringAfterLast('/').ifBlank { url }

    /** Compact diagnostics duration (`850ms`, `8.4s`). Pure for unit tests. */
    internal fun formatMs(ms: Long): String =
        if (ms < 1000) "${ms}ms" else "${ms / 1000}.${(ms % 1000) / 100}s"

    private fun escape(s: String): String = buildString {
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
