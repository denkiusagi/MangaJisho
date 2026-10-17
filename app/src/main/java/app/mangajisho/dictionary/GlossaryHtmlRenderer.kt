package app.mangajisho.dictionary

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * Converts Yomitan glossary entries (plain strings, `{type:"image"}` or
 * `{type:"structured-content"}` JSON) into HTML that matches Yomitan's
 * `StructuredContentGenerator` DOM 1:1:
 *
 * - every structured element gets class `gloss-sc-<tag>` and its `data` object
 *   is mapped to `data-sc-*` attributes (`content` -> `data-sc-content`,
 *   `class` -> `data-sc-class`, anything else -> `data-sc-<key>`), which is
 *   what dictionary `styles.css` files (e.g. Jitendex) select on;
 * - only Yomitan's style allowlist is applied as inline style;
 * - `table` is wrapped in `div.gloss-sc-table-container`, `th`/`td` honor
 *   `colSpan`/`rowSpan`, `details`/`summary` honor `title`/`open`;
 * - `a` becomes `a.gloss-link > span.gloss-link-text` (+ external-link icon);
 * - `img` becomes Yomitan's `a.gloss-image-link` structure with the media file
 *   inlined as base64 (resolved via [mediaLoader], i.e. hoshidicts
 *   `getMediaFile`), since there is no extension backend to serve blobs.
 *
 * `mediaLoader` resolves `img` tag media paths to bytes or null.
 */
object GlossaryHtmlRenderer {

    /** A single glossary array element: String text or JSONObject entry. */
    fun parseItems(glossaryJson: String): List<Any?> {
        try {
            val arr = JSONArray(glossaryJson)
            return (0 until arr.length()).map { arr.opt(it) }
        } catch (e: Exception) {
            return listOf(glossaryJson)
        }
    }

    /**
     * Renders one glossary array element into the inner HTML of a
     * `.gloss-content` node, mirroring Yomitan's `_createTermDefinitionEntry`.
     * Returns null for entries Yomitan would drop (unknown tags, bad shapes).
     *
     * @param allowScripts keep script-capable hrefs verbatim (only for
     * dictionaries the user explicitly trusted; default strips them).
     */
    suspend fun renderGlossContent(
        dictName: String,
        item: Any?,
        allowScripts: Boolean = false,
        mediaLoader: suspend (dictName: String, path: String) -> ByteArray?
    ): String? {
        return when (item) {
            null -> null
            is String -> renderText(item)
            is JSONObject -> {
                when (item.optString("type")) {
                    "text" -> renderText(item.optString("content", ""))
                    "image" -> renderImageEntry(dictName, item, mediaLoader)
                    "structured-content" -> renderStructuredContent(dictName, item.opt("content"), mediaLoader, allowScripts)
                    else -> {
                        // Bare structured element without a type wrapper.
                        if (item.has("tag")) renderNode(dictName, item, mediaLoader, null, allowScripts) else null
                    }
                }
            }
            else -> null
        }
    }

    /** Legacy helper: renders a whole glossary array into stacked divs. */
    suspend fun renderGlossaryArray(
        dictName: String,
        glossaryJson: String,
        allowScripts: Boolean = false,
        mediaLoader: suspend (dictName: String, path: String) -> ByteArray?
    ): String {
        val sb = StringBuilder()
        for (item in parseItems(glossaryJson)) {
            val html = renderGlossContent(dictName, item, allowScripts, mediaLoader) ?: continue
            sb.append("<div class=\"glossary-item\">").append(html).append("</div>")
        }
        return sb.toString()
    }

    /** Best-effort `lang` for a `.gloss-content` node (Yomitan detects per text). */
    fun detectGlossLanguage(item: Any?): String? {
        val text = firstText(item) ?: return null
        return JapaneseText.detectLanguage(text)
    }

    private fun firstText(item: Any?): String? = when (item) {
        is String -> item.takeIf { it.isNotEmpty() }
        is JSONObject -> {
            val content = if (item.has("tag")) item.opt("content") else item.opt("content")
            firstText(content) ?: item.optString("description").takeIf { it.isNotEmpty() }
        }
        is JSONArray -> {
            var found: String? = null
            for (i in 0 until item.length()) {
                found = firstText(item.opt(i))
                if (found != null) break
            }
            found
        }
        else -> null
    }

    // ---- Text ----

    /** Mirrors `_setMultilineTextContent`: newlines become <br> (copiable). */
    private fun renderText(text: String): String {
        if (text.isEmpty()) return ""
        val sb = StringBuilder()
        val parts = text.split('\n')
        parts.forEachIndexed { index, part ->
            if (index > 0) sb.append("<br>")
            sb.append(escape(part))
        }
        return sb.toString()
    }

    // ---- Images (mirrors createDefinitionImage) ----

    private suspend fun renderImageEntry(
        dictName: String,
        obj: JSONObject,
        mediaLoader: suspend (String, String) -> ByteArray?
    ): String {
        val sb = StringBuilder()
        sb.append(renderDefinitionImage(dictName, obj, mediaLoader))
        val description = obj.optString("description")
        if (description.isNotEmpty()) {
            sb.append(" <span class=\"gloss-image-description\">")
            sb.append(renderText(description))
            sb.append("</span>")
        }
        return sb.toString()
    }

    suspend fun renderDefinitionImage(
        dictName: String,
        data: JSONObject,
        mediaLoader: suspend (String, String) -> ByteArray?
    ): String {
        val path = data.optString("path")
        val width = data.optDouble("width", 100.0)
        val height = data.optDouble("height", 100.0)
        val preferredWidth = if (data.has("preferredWidth")) data.optDouble("preferredWidth") else Double.NaN
        val preferredHeight = if (data.has("preferredHeight")) data.optDouble("preferredHeight") else Double.NaN
        val title = data.optString("title")
        val pixelated = data.optBoolean("pixelated", false)
        val imageRendering = data.optString("imageRendering").ifEmpty {
            if (pixelated) "pixelated" else "auto"
        }
        val appearance = data.optString("appearance", "auto")
        val background = data.opt("background")?.let { it as? Boolean } ?: true
        val collapsed = data.opt("collapsed")?.let { it as? Boolean } ?: false
        val collapsible = data.opt("collapsible")?.let { it as? Boolean } ?: true
        val verticalAlign = data.optString("verticalAlign").ifEmpty { null }
        val border = data.optString("border").ifEmpty { null }
        val borderRadius = data.optString("borderRadius").ifEmpty { null }
        val sizeUnits = data.optString("sizeUnits").ifEmpty { null }

        val hasPreferredWidth = !preferredWidth.isNaN()
        val hasPreferredHeight = !preferredHeight.isNaN()
        val invAspectRatio = if (hasPreferredWidth && hasPreferredHeight) {
            preferredHeight / preferredWidth
        } else {
            height / width
        }
        val usedWidth = if (hasPreferredWidth) {
            preferredWidth
        } else if (hasPreferredHeight) {
            preferredHeight / invAspectRatio
        } else {
            width
        }

        val bytes = path.ifEmpty { null }?.let { mediaLoader(dictName, it) }
        val loaded = bytes != null
        val src = if (loaded) {
            "data:${mimeFor(path)};base64," +
                android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
        } else {
            null
        }

        val sb = StringBuilder()
        sb.append("<a class=\"gloss-image-link\" target=\"_blank\" rel=\"noreferrer noopener\"")
        if (src != null) sb.append(" href=\"").append(src).append("\"")
        sb.append(" data-path=\"").append(escape(path)).append("\"")
        sb.append(" data-dictionary=\"").append(escape(dictName)).append("\"")
        sb.append(" data-image-load-state=\"").append(if (loaded) "loaded" else "load-error").append("\"")
        sb.append(" data-has-aspect-ratio=\"true\"")
        sb.append(" data-image-rendering=\"").append(escape(imageRendering)).append("\"")
        sb.append(" data-appearance=\"").append(escape(appearance)).append("\"")
        sb.append(" data-background=\"").append(background).append("\"")
        sb.append(" data-collapsed=\"").append(collapsed).append("\"")
        sb.append(" data-collapsible=\"").append(collapsible).append("\"")
        if (verticalAlign != null) sb.append(" data-vertical-align=\"").append(escape(verticalAlign)).append("\"")
        if (sizeUnits != null && (hasPreferredWidth || hasPreferredHeight)) {
            sb.append(" data-size-units=\"").append(escape(sizeUnits)).append("\"")
        }
        sb.append(">")
        sb.append("<span class=\"gloss-image-container\" style=\"width:${trimNum(usedWidth)}em")
        if (border != null) sb.append(";border:").append(escape(border))
        if (borderRadius != null) sb.append(";border-radius:").append(escape(borderRadius))
        sb.append("\"")
        if (title.isNotEmpty()) sb.append(" title=\"").append(escape(title)).append("\"")
        sb.append(">")
        sb.append("<span class=\"gloss-image-sizer\" style=\"padding-top:${trimNum(invAspectRatio * 100)}%\"></span>")
        sb.append("<span class=\"gloss-image-background\"></span>")
        sb.append("<span class=\"gloss-image-container-overlay\"></span>")
        if (src != null) {
            sb.append("<img class=\"gloss-image\" src=\"").append(src).append("\"")
            sb.append(" style=\"width:100%;height:100%\"")
            sb.append(" width=\"").append(trimNum(usedWidth)).append("\"")
            sb.append(" height=\"").append(trimNum(usedWidth * invAspectRatio)).append("\"")
            sb.append("/>")
        }
        sb.append("</span>")
        sb.append("<span class=\"gloss-image-link-text\">Image</span>")
        sb.append("</a>")
        return sb.toString()
    }

    // ---- Structured content (mirrors StructuredContentGenerator) ----

    private suspend fun renderStructuredContent(
        dictName: String,
        content: Any?,
        mediaLoader: suspend (String, String) -> ByteArray?,
        allowScripts: Boolean = false
    ): String {
        val sb = StringBuilder()
        sb.append("<span class=\"structured-content\">")
        sb.append(renderContent(content, dictName, mediaLoader, null, allowScripts))
        sb.append("</span>")
        return sb.toString()
    }

    private suspend fun renderContent(
        content: Any?,
        dictName: String,
        mediaLoader: suspend (String, String) -> ByteArray?,
        language: String?,
        allowScripts: Boolean = false
    ): String {
        return when (content) {
            null -> ""
            is String -> if (content.isEmpty()) "" else escape(content)
            is JSONArray -> {
                val sb = StringBuilder()
                for (i in 0 until content.length()) {
                    val item = content.opt(i)
                    when (item) {
                        is String -> sb.append(escape(item))
                        is JSONObject -> renderNode(dictName, item, mediaLoader, language, allowScripts)?.let { sb.append(it) }
                    }
                }
                sb.toString()
            }
            is JSONObject -> renderNode(dictName, content, mediaLoader, language, allowScripts) ?: ""
            else -> ""
        }
    }

    /**
     * Mirrors `_createStructuredContentGenericElement`: unknown tags return
     * null (dropped), exactly like Yomitan.
     */
    private suspend fun renderNode(
        dictName: String,
        node: JSONObject,
        mediaLoader: suspend (String, String) -> ByteArray?,
        language: String?,
        allowScripts: Boolean = false
    ): String? {
        val tag = node.optString("tag").ifEmpty { return null }
        if (tag == "br") return "<br>"
        return when (tag) {
            "ruby", "rt", "rp" ->
                renderSimpleElement(dictName, node, mediaLoader, language, withStyle = false, allowScripts = allowScripts)
            "table" -> {
                val table = renderSimpleElement(dictName, node, mediaLoader, language, withStyle = false, allowScripts = allowScripts)
                    ?: return null
                "<div class=\"gloss-sc-table-container\">$table</div>"
            }
            "thead", "tbody", "tfoot", "tr" ->
                renderSimpleElement(dictName, node, mediaLoader, language, withStyle = false, allowScripts = allowScripts)
            "th", "td" -> renderTableCell(dictName, node, mediaLoader, language, allowScripts)
            "div", "span", "ol", "ul", "li", "details", "summary" ->
                renderSimpleElement(dictName, node, mediaLoader, language, withStyle = true, allowScripts = allowScripts)
            "img" -> renderDefinitionImage(dictName, node, mediaLoader)
            "a" -> renderLinkElement(dictName, node, mediaLoader, language, allowScripts)
            else -> null
        }
    }

    private suspend fun renderSimpleElement(
        dictName: String,
        node: JSONObject,
        mediaLoader: suspend (String, String) -> ByteArray?,
        language: String?,
        withStyle: Boolean,
        allowScripts: Boolean = false
    ): String {
        val tag = node.optString("tag")
        val sb = StringBuilder()
        sb.append("<").append(tag).append(" class=\"gloss-sc-").append(tag).append("\"")
        appendDataset(sb, node.optJSONObject("data"))
        var lang = language
        val nodeLang = node.optString("lang")
        if (nodeLang.isNotEmpty()) {
            sb.append(" lang=\"").append(escape(nodeLang)).append("\"")
            lang = nodeLang
        }
        if (withStyle) {
            node.optJSONObject("style")?.let { style ->
                val css = buildStyle(style)
                if (css.isNotEmpty()) sb.append(" style=\"").append(css).append("\"")
            }
            val title = node.optString("title")
            if (title.isNotEmpty()) sb.append(" title=\"").append(escape(title)).append("\"")
            if (node.optBoolean("open", false)) sb.append(" open=\"\"")
        }
        sb.append(">")
        sb.append(renderContent(node.opt("content"), dictName, mediaLoader, lang, allowScripts))
        sb.append("</").append(tag).append(">")
        return sb.toString()
    }

    private suspend fun renderTableCell(
        dictName: String,
        node: JSONObject,
        mediaLoader: suspend (String, String) -> ByteArray?,
        language: String?,
        allowScripts: Boolean = false
    ): String {
        val tag = node.optString("tag")
        val sb = StringBuilder()
        sb.append("<").append(tag).append(" class=\"gloss-sc-").append(tag).append("\"")
        appendDataset(sb, node.optJSONObject("data"))
        var lang = language
        val nodeLang = node.optString("lang")
        if (nodeLang.isNotEmpty()) {
            sb.append(" lang=\"").append(escape(nodeLang)).append("\"")
            lang = nodeLang
        }
        if (node.has("colSpan")) sb.append(" colspan=\"").append(node.optInt("colSpan")).append("\"")
        if (node.has("rowSpan")) sb.append(" rowspan=\"").append(node.optInt("rowSpan")).append("\"")
        node.optJSONObject("style")?.let { style ->
            val css = buildStyle(style)
            if (css.isNotEmpty()) sb.append(" style=\"").append(css).append("\"")
        }
        val title = node.optString("title")
        if (title.isNotEmpty()) sb.append(" title=\"").append(escape(title)).append("\"")
        if (node.optBoolean("open", false)) sb.append(" open=\"\"")
        sb.append(">")
        sb.append(renderContent(node.opt("content"), dictName, mediaLoader, lang, allowScripts))
        sb.append("</").append(tag).append(">")
        return sb.toString()
    }

    private suspend fun renderLinkElement(
        dictName: String,
        node: JSONObject,
        mediaLoader: suspend (String, String) -> ByteArray?,
        language: String?,
        allowScripts: Boolean = false
    ): String {
        val rawHref = node.optString("href")
        // Script-capable hrefs are only kept for dictionaries the user
        // explicitly trusted (scriptsAllowed); otherwise only internal
        // `?query=` links and http(s) URLs survive. This is the one
        // executable vector the renderer emits (no on* attributes or script
        // elements are ever generated), and it matters now that the result
        // WebViews run JavaScript for our own UI scripts.
        val href: String = if (allowScripts) rawHref else sanitizeHref(rawHref).orEmpty()
        val internal = rawHref.trim { it <= ' ' }.startsWith("?")
        var lang = language
        val nodeLang = node.optString("lang")
        if (nodeLang.isNotEmpty()) lang = nodeLang
        val sb = StringBuilder()
        sb.append("<a class=\"gloss-link\" data-external=\"").append(!internal).append("\"")
        if (href.isNotEmpty()) sb.append(" href=\"").append(escape(href)).append("\"")
        if (nodeLang.isNotEmpty()) sb.append(" lang=\"").append(escape(nodeLang)).append("\"")
        sb.append(">")
        sb.append("<span class=\"gloss-link-text\">")
        sb.append(renderContent(node.opt("content"), dictName, mediaLoader, lang, allowScripts))
        sb.append("</span>")
        if (!internal) {
            sb.append("<span class=\"gloss-link-external-icon icon\" data-icon=\"external-link\"></span>")
        }
        sb.append("</a>")
        return sb.toString()
    }

    /**
     * Allows internal Yomitan `?query=` links and http(s) URLs; drops
     * everything script-capable (`javascript:`, `data:`, `vbscript:`,
     * `file:`, …). Leading whitespace/control characters are stripped first
     * (browsers ignore them when parsing the scheme, a classic obfuscation).
     * Null result means the attribute must be omitted.
     */
    fun sanitizeHref(href: String): String? {
        val trimmed = href.trim { it <= ' ' }
        if (trimmed.isEmpty()) return null
        if (trimmed.startsWith("?")) return trimmed
        val schemeEnd = trimmed.indexOf(':')
        if (schemeEnd < 0) return null
        val scheme = trimmed.substring(0, schemeEnd).lowercase(Locale.ROOT)
        return if (scheme == "http" || scheme == "https") trimmed else null
    }

    /**
     * Neutralises the one sequence that can terminate a `<style>` element.
     *
     * `<style>` is an HTML RAWTEXT element: its content is *only* ended by the
     * literal sequence `</style` (case-insensitive), and no other `<` has any
     * meaning inside it. Yomitan never has to care because
     * `Display.setCustomCss` assigns the CSS with `node.textContent = css`
     * (`references/yomitan/ext/js/display/display.js:544-556`), which is never
     * HTML-parsed. This app builds each result page as one HTML *string*, so
     * the same CSS interpolated into a `<style>` block is parsed as markup —
     * and a dictionary `styles.css` containing `</style><script>…` would close
     * the element and run script in a JS-enabled WebView that also has
     * `mangajisho-anki://` / `mangajisho-audio://` handlers bound.
     *
     * Removing the token restores the invariant Yomitan gets for free. Any
     * `<script>` left behind stays inert, because it is still RAWTEXT.
     *
     * Legitimate stylesheets never contain `</style` (Jitendex's shipped
     * `styles.css` has zero occurrences of `</style`, `url(` and `@import`),
     * so this is a no-op for real dictionaries.
     */
    fun sanitizeDictionaryCss(css: String): String = css.replace(STYLE_CLOSE, "")

    /**
     * A `<style>` element's RAWTEXT end tag. Matched case-insensitively, as the
     * HTML tokenizer does.
     */
    private val STYLE_CLOSE = Regex("</style", RegexOption.IGNORE_CASE)

    /**
     * Mirrors `_setElementDataset`: every `data` key becomes `data-sc-*`
     * (`content` -> `data-sc-content`, `class` -> `data-sc-class`,
     * anything else -> `data-sc-<key>`).
     */
    private fun appendDataset(sb: StringBuilder, data: JSONObject?) {
        if (data == null) return
        // Sorted for deterministic output (attribute order is insignificant).
        data.keys().asSequence().sorted().forEach { key ->
            val value = data.optString(key)
            if (value.isNotEmpty()) {
                val attr = "data-" + kebab("sc" + key.replaceFirstChar { it.uppercaseChar() })
                sb.append(" ").append(attr).append("=\"").append(escape(value)).append("\"")
            }
        }
    }

    /**
     * Mirrors `_setStructuredContentElementStyle`: only Yomitan's allowlisted
     * properties are applied; numeric margins become `em`.
     */
    private fun buildStyle(style: JSONObject): String {
        val out = mutableListOf<String>()
        fun str(key: String, prop: String = kebab(key)) {
            val v = style.optString(key)
            if (v.isNotEmpty()) out.add("$prop:$v")
        }
        fun numOrStr(key: String, prop: String = kebab(key)) {
            if (!style.has(key) || style.isNull(key)) return
            // Numeric values (e.g. marginTop: 1) become em, matching Yomitan.
            val raw = style.opt(key)
            if (raw is Number) {
                out.add("$prop:${trimNum(raw.toDouble())}em")
            } else {
                val v = style.optString(key)
                if (v.isNotEmpty()) out.add("$prop:$v")
            }
        }
        str("fontStyle"); str("fontWeight"); str("fontSize"); str("color")
        str("background"); str("backgroundColor"); str("verticalAlign"); str("textAlign")
        str("textEmphasis"); str("textShadow")
        if (style.has("textDecorationLine") && !style.isNull("textDecorationLine")) {
            val v = style.opt("textDecorationLine")
            val text = if (v is JSONArray) {
                (0 until v.length()).map { v.optString(it) }.joinToString(" ")
            } else {
                v.toString()
            }
            if (text.isNotEmpty()) out.add("text-decoration:$text")
        }
        str("textDecorationStyle"); str("textDecorationColor")
        str("borderColor"); str("borderStyle"); str("borderRadius"); str("borderWidth")
        str("clipPath")
        str("margin")
        numOrStr("marginTop"); numOrStr("marginLeft"); numOrStr("marginRight"); numOrStr("marginBottom")
        str("padding"); str("paddingTop"); str("paddingLeft"); str("paddingRight"); str("paddingBottom")
        str("wordBreak"); str("whiteSpace"); str("cursor"); str("listStyleType")
        return out.joinToString(";")
    }

    private fun trimNum(value: Double): String {
        return if (value == kotlin.math.floor(value) && !value.isInfinite()) {
            value.toLong().toString()
        } else {
            value.toString()
        }
    }

    private fun kebab(camel: String): String {
        val sb = StringBuilder()
        for (c in camel) {
            if (c.isUpperCase()) {
                sb.append('-').append(c.lowercaseChar())
            } else {
                sb.append(c)
            }
        }
        return sb.toString()
    }

    private fun mimeFor(path: String): String {
        val ext = path.substringAfterLast('.', "").lowercase(Locale.ROOT)
        return when (ext) {
            "png" -> "image/png"
            "jpg", "jpeg" -> "image/jpeg"
            "gif" -> "image/gif"
            "webp" -> "image/webp"
            "svg" -> "image/svg+xml"
            "avif" -> "image/avif"
            else -> "application/octet-stream"
        }
    }

    fun escape(s: String): String = buildString {
        for (c in s) {
            when (c) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&#39;")
                else -> append(c)
            }
        }
    }
}
