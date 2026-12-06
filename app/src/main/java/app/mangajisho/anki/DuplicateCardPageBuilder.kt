package app.mangajisho.anki

import java.io.File
import java.net.URI
import java.util.Base64
import java.util.Locale
import org.jsoup.Jsoup
import org.jsoup.safety.Cleaner
import org.jsoup.safety.Safelist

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
     * (sanitized) markup — that is what makes furigana, tables and inline styles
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
     * Safe raster `data:` URLs and flat Anki media filenames survive
     * [sanitizeFieldValue]. A missing local Anki media file degrades to a muted
     * placeholder rather than the browser's broken-image glyph; remote URLs and
     * paths are removed before they can trigger requests or escape the media dir.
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
        isSafeCardImageSource(src) && !src.startsWith("data:", ignoreCase = true)

    /** `<img …>` with a quoted or unquoted `src`. */
    private val IMG_SRC_REGEX = Regex(
        """<img\b[^>]*?\bsrc\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]+))""",
        RegexOption.IGNORE_CASE
    )

    private const val MISSING_IMAGE =
        "<span class=\"mj-dup-missing\">[image unavailable]</span>"

    /**
     * Sanitizes stored Anki field HTML before it enters either JavaScript-enabled
     * result WebView or the file-based detail-preview WebView. Parse HTML first
     * so entity-encoded schemes and malformed attribute boundaries are handled
     * using browser-like HTML parsing, then emit only the explicit allowlist.
     *
     * Styling from imported fields is intentionally removed. The app's preview
     * stylesheet supplies its own layout, and accepting arbitrary inline CSS
     * would reintroduce network loads (`url()`), legacy execution hooks, and
     * browser-specific CSS parsing differences. Local Anki image filenames and
     * raster data images are retained; paths, remote image URLs, SVG data and
     * active-content elements are not.
     */
    internal fun sanitizeGlossary(html: String): String {
        val document = Jsoup.parseBodyFragment(html)
        document.outputSettings().prettyPrint(false)

        // Remove complete subtrees instead of unwrapping their payload text or
        // nested content into the card preview.
        document.select(
            "script, style, iframe, frame, frameset, object, embed, applet, svg, math, " +
                "template, form, input, button, textarea, select, option, video, audio, " +
                "source, track, link, meta, base, canvas"
        ).remove()

        document.select("a[href]").forEach { link ->
            if (!isSafeCardHref(link.attr("href"))) link.removeAttr("href")
        }
        document.select("img").forEach { image ->
            if (!isSafeCardImageSource(image.attr("src"))) image.remove()
        }

        val cleaned = Cleaner(CARD_FIELD_SAFELIST).clean(document)
        cleaned.outputSettings().prettyPrint(false)
        return cleaned.body().html()
    }

    private fun isSafeCardHref(raw: String): Boolean {
        val value = raw.trim()
        if (value.isEmpty()) return false
        // Yomitan's in-app "see also" links are query-relative. Other relative
        // targets could resolve against the file-backed detail-preview origin.
        if (value.startsWith("?")) return true
        val scheme = runCatching { URI(value).scheme?.lowercase(Locale.ROOT) }.getOrNull()
        return scheme == "http" || scheme == "https"
    }

    private fun isSafeCardImageSource(raw: String): Boolean {
        val value = raw.trim()
        if (value.isEmpty()) return false
        if (SAFE_RASTER_DATA_IMAGE.matches(value)) return true
        // Anki media references are single filenames relative to collection.media.
        // Reject URL syntax, path separators, encoded separators and traversal.
        return value.length <= MAX_MEDIA_NAME_LENGTH &&
            value != "." && value != ".." &&
            !value.contains("..") &&
            value.none {
                it == '/' || it == '\\' || it == ':' || it == '%' || it == '?' || it == '#' || it.isISOControl()
            }
    }

    private val HTML_TAG = Regex("(?is)<\\s*/?\\s*[a-zA-Z][^>]*>")
    private val SAFE_RASTER_DATA_IMAGE = Regex(
        "^data:image/(?:png|jpeg|gif|webp);base64,[a-z0-9+/]*={0,2}$",
        RegexOption.IGNORE_CASE
    )
    private const val MAX_MEDIA_NAME_LENGTH = 255

    /** Safe presentation subset used by Yomitan templates and ordinary notes. */
    private val CARD_FIELD_SAFELIST = Safelist.none()
        .addTags(
            "a", "b", "strong", "i", "em", "u", "s", "del", "ins", "small", "sub", "sup",
            "ruby", "rt", "rp", "div", "span", "p", "br", "hr", "ul", "ol", "li", "dl", "dt", "dd",
            "table", "caption", "colgroup", "col", "thead", "tbody", "tfoot", "tr", "td", "th", "img",
            "details", "summary", "figure", "figcaption", "wbr"
        )
        .addAttributes(":all", "class", "lang", "title")
        .addAttributes("a", "href")
        .addAttributes("img", "src", "alt", "width", "height")
        .addAttributes("td", "colspan", "rowspan")
        .addAttributes("th", "colspan", "rowspan")
        .addAttributes("col", "span", "width")
        .addAttributes("colgroup", "span", "width")
        .addAttributes("ol", "start", "type")
        .addAttributes("li", "value")
        .addAttributes("details", "open")

    private fun escape(text: String): String = text
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
}
