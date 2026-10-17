package app.mangajisho.anki

import java.io.File
import java.util.Base64

/**
 * Self-contained page showing the card a dictionary entry matched as a
 * duplicate: deck, one labelled line per preview field, and the deck's images.
 *
 * Rendered inside the existing dictionary WebView (Search tab and floating
 * popup), so it shares the page theme but carries its own styles.
 *
 * Which fields appear is the user's call, not a guess about the note type:
 * with no configured [AnkiPreviewField]s every field the card has is listed
 * under its own name (the default, and note-type agnostic), and each
 * configured row contributes one line fed by its candidate field names — see
 * [resolveRows].
 *
 * Images are just field content: a `{screenshot}`-backed field stores a bare
 * Anki media filename in its `<img src>`, which cannot resolve against this
 * WebView's `https://mangajisho.local` origin, so [media] supplies those bytes
 * and [inlineImages] rewrites the references. A picture therefore appears
 * exactly when a displayed field references one.
 */
object DuplicateCardPageBuilder {

    /**
     * Reads the card's screenshot into a `data:` URI, or null when there is no
     * image (or it can no longer be read). Pure JVM so it is unit-testable.
     */
    fun imageDataUri(path: String?): String? {
        if (path.isNullOrBlank()) return null
        val file = File(path)
        if (!file.isFile) return null
        val bytes = runCatching { file.readBytes() }.getOrNull() ?: return null
        if (bytes.isEmpty()) return null
        val mime = when (file.extension.lowercase()) {
            "png" -> "image/png"
            "webp" -> "image/webp"
            "gif" -> "image/gif"
            "jpg", "jpeg" -> "image/jpeg"
            else -> "image/jpeg"
        }
        return "data:$mime;base64," + Base64.getEncoder().encodeToString(bytes)
    }

    fun build(
        record: AnkiCardRecord,
        previewFields: List<AnkiPreviewField>,
        media: Map<String, String>,
        dark: Boolean,
        backgroundHex: String,
        textHex: String,
        mutedHex: String
    ): String {
        val sb = StringBuilder()
        sb.append("<div class=\"mj-dup-card\">")
        sb.append("<div class=\"mj-dup-label\">Already in Anki</div>")
        if (record.deck.isNotBlank()) {
            sb.append("<div class=\"mj-dup-deck\">Deck: <span>")
                .append(escape(record.deck)).append("</span></div>")
        }
        resolveRows(record, previewFields).forEach { (label, value) ->
            sb.append("<div class=\"mj-dup-field\">")
            sb.append("<div class=\"mj-dup-field-name\">").append(escape(label)).append("</div>")
            sb.append("<div class=\"mj-dup-field-value\">")
                .append(renderFieldValue(value, media)).append("</div>")
            sb.append("</div>")
        }
        sb.append("</div>")
        val body = sb.toString()

        return """
            <!DOCTYPE html>
            <html>
            <head>
            <meta charset="utf-8">
            <meta name="viewport" content="width=device-width, initial-scale=1, maximum-scale=1">
            <style>
            :root { color-scheme: ${if (dark) "dark" else "light"}; }
            html, body { margin: 0; padding: 0; background: $backgroundHex; }
            body {
                color: $textHex;
                font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto,
                    "Noto Sans JP", sans-serif;
                font-size: 16px;
                line-height: 1.55;
                padding: 14px 16px 20px 16px;
                -webkit-text-size-adjust: 100%;
                overflow-wrap: anywhere;
            }
            .mj-dup-label {
                font-size: 11px;
                letter-spacing: 0.06em;
                text-transform: uppercase;
                color: $mutedHex;
                margin-bottom: 4px;
            }
            .mj-dup-deck {
                font-size: 13px;
                color: $mutedHex;
                margin-bottom: 10px;
            }
            .mj-dup-deck span { color: $textHex; }
            .mj-dup-field {
                padding: 10px 0;
                border-top: 1px solid $mutedHex;
            }
            .mj-dup-field-name {
                font-size: 11px;
                letter-spacing: 0.04em;
                text-transform: uppercase;
                color: $mutedHex;
                margin-bottom: 4px;
            }
            .mj-dup-field-value img { max-width: 100%; height: auto; border-radius: 6px; }
            .mj-dup-field-value table { border-collapse: collapse; }
            .mj-dup-field-value td, .mj-dup-field-value th {
                border: 1px solid $mutedHex;
                padding: 2px 6px;
            }
            .mj-dup-field-value ruby rt { font-size: 0.55em; }
            .mj-dup-field-value img {
                display: block;
                max-width: 100%;
                height: auto;
                border-radius: 6px;
            }
            .mj-dup-missing {
                color: $mutedHex;
                font-size: 13px;
                font-style: italic;
            }
            </style>
            </head>
            <body>$body</body>
            </html>
        """.trimIndent()
    }

    /**
     * The preview's lines as (label, raw value) pairs, in display order.
     *
     * No configured rows → every non-blank field the card has, each labelled
     * with its own field name. That default is what makes the preview work on
     * any note type without configuration.
     *
     * Otherwise one line per configured row, showing the first of its
     * candidate [AnkiPreviewField.fieldNames] the card actually has (exact name
     * first, then case-insensitively). A row whose candidates are all missing
     * is dropped — that is the point of correlating several names to one line,
     * since a single configuration then serves every note type in the deck.
     */
    internal fun resolveRows(
        record: AnkiCardRecord,
        previewFields: List<AnkiPreviewField>
    ): List<Pair<String, String>> {
        val present = record.fields.filterValues { it.isNotBlank() }
        if (previewFields.isEmpty()) {
            return present.map { (name, value) -> name to value }
        }
        return previewFields.mapNotNull { row ->
            row.fieldNames
                .firstNotNullOfOrNull { lookup(present, it) }
                ?.let { (actualName, value) -> (row.label.ifBlank { actualName }) to value }
        }
    }

    /** Exact field-name match, falling back to a case-insensitive one. */
    private fun lookup(present: Map<String, String>, name: String): Pair<String, String>? {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return null
        present[trimmed]?.let { return trimmed to it }
        val entry = present.entries.firstOrNull { it.key.equals(trimmed, ignoreCase = true) }
        return entry?.let { it.key to it.value }
    }

    /**
     * Field values are stored HTML, so anything with a tag is rendered as
     * (sanitized) markup — that is what makes ruby, tables and inline styles
     * survive. A value with no tag at all is plain text and is escaped, so a
     * word containing `<` can't break the page.
     */
    internal fun renderFieldValue(value: String, media: Map<String, String>): String =
        inlineImages(sanitizeFieldValue(value), media)

    /**
     * Sanitises a stored card field for rendering: an HTML value has its active
     * content stripped, a plain-text value is escaped. Shared with
     * [AnkiCardPageBuilder], which hosts the detail preview in a JS-enabled
     * WebView with file access — the same untrusted card HTML reaches both, so
     * both must apply the same rule.
     */
    internal fun sanitizeFieldValue(value: String): String =
        if (!HTML_TAG.containsMatchIn(value)) escape(value) else sanitizeGlossary(value)

    /**
     * Rewrites `<img src="…">` references to inline `data:` URIs.
     *
     * A `{screenshot}`/`{image}` field stores a bare Anki media filename, which
     * is meaningless to this WebView (its base is `https://mangajisho.local`),
     * so [media] carries the bytes keyed by that filename.
     *
     * Only bare filenames are treated as media references — the same
     * qualification [app.mangajisho.anki.imageFileNames] uses. A
     * `data:`/remote URL, a root-relative path or a URL we simply weren't given
     * bytes for is left untouched, so an already-inlined or externally hosted
     * image keeps working and only an unresolvable *Anki* reference degrades —
     * to a muted placeholder rather than the browser's broken-image glyph.
     */
    internal fun inlineImages(html: String, media: Map<String, String>): String =
        IMG_SRC_REGEX.replace(html) { match ->
            val src = (
                match.groupValues[1] + match.groupValues[2] + match.groupValues[3]
                ).trim()
            val resolved = media[src]
            when {
                resolved != null -> match.value.replace(src, resolved)
                isAnkiMediaName(src) -> MISSING_IMAGE
                else -> match.value
            }
        }

    /** A flat filename with no scheme, host or path — i.e. Anki's media name. */
    private fun isAnkiMediaName(src: String): Boolean =
        src.isNotEmpty() && !src.contains("://") && !src.startsWith("/") && !src.contains('/')

    /** `<img …>` with a quoted or unquoted `src`. */
    private val IMG_SRC_REGEX = Regex(
        """<img\b[^>]*?\bsrc\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]+))""",
        RegexOption.IGNORE_CASE
    )

    private const val MISSING_IMAGE =
        "<span class=\"mj-dup-missing\">[image unavailable]</span>"

    /**
     * Strips the active-content vectors from stored card HTML before it is
     * injected into a WebView that runs our own UI scripts: script/iframe/
     * object/embed/style elements, `on*` event handlers and `javascript:`
     * URLs. The app's own rendered cards contain none of these, so legitimate
     * markup is untouched.
     */
    internal fun sanitizeGlossary(html: String): String {
        var out = DANGEROUS_BLOCK.replace(html, "")
        out = DANGEROUS_TAG.replace(out, "")
        out = EVENT_HANDLER.replace(out, "")
        out = JS_URL.replace(out, "$1=\"#\"")
        return out
    }

    private val HTML_TAG = Regex("(?is)<\\s*/?\\s*[a-zA-Z][^>]*>")
    private val DANGEROUS_BLOCK = Regex(
        "(?is)<\\s*(script|iframe|object|embed|style|link|meta)\\b[^>]*>.*?<\\s*/\\s*\\1\\s*>"
    )
    private val DANGEROUS_TAG = Regex(
        "(?is)<\\s*/?\\s*(script|iframe|object|embed|link|meta)\\b[^>]*>"
    )
    private val EVENT_HANDLER = Regex(
        "(?i)\\son[a-z]+\\s*=\\s*(\"[^\"]*\"|'[^']*'|[^\\s>]+)"
    )
    private val JS_URL = Regex(
        "(?i)\\b(href|src)\\s*=\\s*(\"|')?\\s*javascript:[^\"'>]*(\"|')?"
    )

    private fun escape(text: String): String = text
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
}
