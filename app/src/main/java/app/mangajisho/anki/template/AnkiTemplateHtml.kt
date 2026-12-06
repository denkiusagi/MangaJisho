package app.mangajisho.anki.template

import app.mangajisho.dictionary.GlossaryHtmlRenderer
import app.mangajisho.dictionary.JapaneseText
import java.util.Locale

/**
 * Synchronous HTML builders for template helpers — ports of Yomitan's
 * `StructuredContentGenerator` element shapes, `PronunciationGenerator`
 * representations and the `_getText` tag rules, operating on the plain
 * Map/List template model (see [toTemplateValue]).
 *
 * Escaping mirrors DOM serialization: text escapes `&<>`, attribute values
 * escape `&<>"'`.
 */
internal object AnkiTemplateHtml {

    /**
     * Base64 encoder, injectable so JVM unit tests can substitute
     * `java.util.Base64` (android.jar stubs throw at runtime).
     */
    internal var base64Encode: (ByteArray) -> String = { bytes ->
        android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
    }

    // ------------------------------------------------------------------
    // Text / attribute escaping
    // ------------------------------------------------------------------

    fun escapeText(s: String): String = buildString {
        for (c in s) {
            when (c) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                else -> append(c)
            }
        }
    }

    fun escapeAttr(s: String): String = buildString {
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

    fun multiline(s: String): String = s.split('\n').joinToString("<br>") { escapeText(it) }

    // ------------------------------------------------------------------
    // Glossary items (mirrors _formatGlossary for one content element)
    // ------------------------------------------------------------------

    /**
     * Renders one raw glossary item to HTML, or null when Yomitan would drop
     * it. [mediaBytes] resolves `(dictName, path)` image bytes (pre-resolved).
     */
    fun renderGlossItem(
        dictName: String,
        item: Any?,
        mediaBytes: (dictName: String, path: String) -> ByteArray?
    ): String? {
        if (item == null) return null
        if (item is String) return multiline(item)
        if (item !is Map<*, *>) return null
        return when (item["type"] as? String) {
            "text" -> multiline(item["content"] as? String ?: item["text"] as? String ?: "")
            "image" -> renderImage(dictName, item, mediaBytes)
            "structured-content" -> run {
                val sb = StringBuilder()
                sb.append("<span class=\"structured-content\">")
                sb.append(renderContent(item["content"], dictName, mediaBytes, null))
                sb.append("</span>")
                sb.toString()
            }
            else -> if (item.containsKey("tag")) {
                renderNode(dictName, item, mediaBytes, null)
            } else {
                null
            }
        }
    }

    private fun renderContent(
        content: Any?,
        dictName: String,
        mediaBytes: (String, String) -> ByteArray?,
        language: String?
    ): String = when (content) {
        null -> ""
        is String -> if (content.isEmpty()) "" else escapeText(content)
        is List<*> -> buildString {
            content.forEach { item ->
                when (item) {
                    is String -> append(escapeText(item))
                    is Map<*, *> -> renderNode(dictName, item, mediaBytes, language)?.let { append(it) }
                }
            }
        }
        is Map<*, *> -> renderNode(dictName, content, mediaBytes, language) ?: ""
        else -> ""
    }

    private fun renderNode(
        dictName: String,
        node: Map<*, *>,
        mediaBytes: (String, String) -> ByteArray?,
        language: String?
    ): String? {
        val tag = node["tag"] as? String ?: return null
        if (tag == "br") return "<br>"
        return when (tag) {
            "ruby", "rt", "rp" ->
                renderSimple(dictName, node, mediaBytes, language, withStyle = false)
            "table" -> {
                val table = renderSimple(dictName, node, mediaBytes, language, withStyle = false)
                    ?: return null
                "<div class=\"gloss-sc-table-container\">$table</div>"
            }
            "thead", "tbody", "tfoot", "tr" ->
                renderSimple(dictName, node, mediaBytes, language, withStyle = false)
            "th", "td" -> renderTableCell(dictName, node, mediaBytes, language)
            "div", "span", "ol", "ul", "li", "details", "summary" ->
                renderSimple(dictName, node, mediaBytes, language, withStyle = true)
            "img" -> renderImage(dictName, node, mediaBytes)
            "a" -> renderLink(dictName, node, mediaBytes, language)
            else -> null
        }
    }

    private fun renderSimple(
        dictName: String,
        node: Map<*, *>,
        mediaBytes: (String, String) -> ByteArray?,
        language: String?,
        withStyle: Boolean
    ): String {
        val tag = node["tag"] as? String ?: return ""
        val sb = StringBuilder()
        sb.append("<").append(tag).append(" class=\"gloss-sc-").append(tag).append("\"")
        appendDataset(sb, node["data"] as? Map<*, *>)
        var lang = language
        val nodeLang = node["lang"] as? String ?: ""
        if (nodeLang.isNotEmpty()) {
            sb.append(" lang=\"").append(escapeAttr(nodeLang)).append("\"")
            lang = nodeLang
        }
        if (withStyle) {
            val css = buildStyle(node["style"] as? Map<*, *>)
            if (css.isNotEmpty()) sb.append(" style=\"").append(css).append("\"")
            appendTitleOpen(sb, node)
        }
        sb.append(">")
        sb.append(renderContent(node["content"], dictName, mediaBytes, lang))
        sb.append("</").append(tag).append(">")
        return sb.toString()
    }

    private fun renderTableCell(
        dictName: String,
        node: Map<*, *>,
        mediaBytes: (String, String) -> ByteArray?,
        language: String?
    ): String {
        val tag = node["tag"] as? String ?: return ""
        val sb = StringBuilder()
        sb.append("<").append(tag).append(" class=\"gloss-sc-").append(tag).append("\"")
        appendDataset(sb, node["data"] as? Map<*, *>)
        var lang = language
        val nodeLang = node["lang"] as? String ?: ""
        if (nodeLang.isNotEmpty()) {
            sb.append(" lang=\"").append(escapeAttr(nodeLang)).append("\"")
            lang = nodeLang
        }
        (node["colSpan"] as? Number)?.let { sb.append(" colspan=\"").append(it.toInt()).append("\"") }
        (node["rowSpan"] as? Number)?.let { sb.append(" rowspan=\"").append(it.toInt()).append("\"") }
        val css = buildStyle(node["style"] as? Map<*, *>)
        if (css.isNotEmpty()) sb.append(" style=\"").append(css).append("\"")
        appendTitleOpen(sb, node)
        sb.append(">")
        sb.append(renderContent(node["content"], dictName, mediaBytes, lang))
        sb.append("</").append(tag).append(">")
        return sb.toString()
    }

    private fun renderLink(
        dictName: String,
        node: Map<*, *>,
        mediaBytes: (String, String) -> ByteArray?,
        language: String?
    ): String {
        val rawHref = node["href"] as? String ?: ""
        // Anki cards never opt into dictionary scripts: script-capable hrefs
        // are always stripped here (see GlossaryHtmlRenderer.sanitizeHref).
        val href = GlossaryHtmlRenderer.sanitizeHref(rawHref).orEmpty()
        val internal = rawHref.trim { it <= ' ' }.startsWith("?")
        var lang = language
        val nodeLang = node["lang"] as? String ?: ""
        if (nodeLang.isNotEmpty()) lang = nodeLang
        val sb = StringBuilder()
        sb.append("<a class=\"gloss-link\" data-external=\"").append(!internal).append("\"")
        if (href.isNotEmpty()) sb.append(" href=\"").append(escapeAttr(href)).append("\"")
        if (nodeLang.isNotEmpty()) sb.append(" lang=\"").append(escapeAttr(nodeLang)).append("\"")
        sb.append(">")
        sb.append("<span class=\"gloss-link-text\">")
        sb.append(renderContent(node["content"], dictName, mediaBytes, lang))
        sb.append("</span>")
        if (!internal) {
            sb.append("<span class=\"gloss-link-external-icon icon\" data-icon=\"external-link\"></span>")
        }
        sb.append("</a>")
        return sb.toString()
    }

    private fun renderImage(
        dictName: String,
        data: Map<*, *>,
        mediaBytes: (String, String) -> ByteArray?
    ): String {
        val path = data["path"] as? String ?: ""
        val width = (data["width"] as? Number)?.toDouble() ?: 100.0
        val height = (data["height"] as? Number)?.toDouble() ?: 100.0
        val preferredWidth = (data["preferredWidth"] as? Number)?.toDouble()
        val preferredHeight = (data["preferredHeight"] as? Number)?.toDouble()
        val title = data["title"] as? String ?: ""
        val pixelated = data["pixelated"] as? Boolean ?: false
        val imageRendering = (data["imageRendering"] as? String)?.ifEmpty { null }
            ?: if (pixelated) "pixelated" else "auto"
        val appearance = (data["appearance"] as? String)?.ifEmpty { null } ?: "auto"
        val background = data["background"] as? Boolean ?: true
        val collapsed = data["collapsed"] as? Boolean ?: false
        val collapsible = data["collapsible"] as? Boolean ?: true
        val verticalAlign = (data["verticalAlign"] as? String)?.ifEmpty { null }
        val sizeUnits = (data["sizeUnits"] as? String)?.ifEmpty { null }

        val hasPreferredWidth = preferredWidth != null
        val hasPreferredHeight = preferredHeight != null
        val invAspectRatio = if (hasPreferredWidth && hasPreferredHeight) {
            preferredHeight!! / preferredWidth!!
        } else {
            height / width
        }
        val usedWidth = if (hasPreferredWidth) {
            preferredWidth!!
        } else if (hasPreferredHeight) {
            preferredHeight!! / invAspectRatio
        } else {
            width
        }

        val bytes = path.ifEmpty { null }?.let { mediaBytes(dictName, it) }
        val src = bytes?.let { "data:${mimeFor(path)};base64,${base64Encode(it)}" }

        val sb = StringBuilder()
        sb.append("<a class=\"gloss-image-link\" target=\"_blank\" rel=\"noreferrer noopener\"")
        if (src != null) sb.append(" href=\"").append(src).append("\"")
        sb.append(" data-path=\"").append(escapeAttr(path)).append("\"")
        sb.append(" data-dictionary=\"").append(escapeAttr(dictName)).append("\"")
        sb.append(" data-image-load-state=\"").append(if (bytes != null) "loaded" else "load-error").append("\"")
        sb.append(" data-has-aspect-ratio=\"true\"")
        sb.append(" data-image-rendering=\"").append(escapeAttr(imageRendering)).append("\"")
        sb.append(" data-appearance=\"").append(escapeAttr(appearance)).append("\"")
        sb.append(" data-background=\"").append(background).append("\"")
        sb.append(" data-collapsed=\"").append(collapsed).append("\"")
        sb.append(" data-collapsible=\"").append(collapsible).append("\"")
        if (verticalAlign != null) sb.append(" data-vertical-align=\"").append(escapeAttr(verticalAlign)).append("\"")
        if (sizeUnits != null && (hasPreferredWidth || hasPreferredHeight)) {
            sb.append(" data-size-units=\"").append(escapeAttr(sizeUnits)).append("\"")
        }
        sb.append(">")
        sb.append("<span class=\"gloss-image-container\" style=\"width:${trimNum(usedWidth)}em\"")
        if (title.isNotEmpty()) sb.append(" title=\"").append(escapeAttr(title)).append("\"")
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

    private fun appendDataset(sb: StringBuilder, data: Map<*, *>?) {
        if (data == null) return
        data.keys.mapNotNull { it as? String }.sorted().forEach { key ->
            val value = data[key] as? String ?: return@forEach
            if (value.isNotEmpty()) {
                val attr = "data-" + kebab("sc" + key.replaceFirstChar { it.uppercaseChar() })
                sb.append(" ").append(attr).append("=\"").append(escapeAttr(value)).append("\"")
            }
        }
    }

    private fun appendTitleOpen(sb: StringBuilder, node: Map<*, *>) {
        val title = node["title"] as? String ?: ""
        if (title.isNotEmpty()) sb.append(" title=\"").append(escapeAttr(title)).append("\"")
        if (node["open"] as? Boolean == true) sb.append(" open=\"\"")
    }

    /**
     * Style allowlist port (mirrors `_setStructuredContentElementStyle`;
     * numeric margins become `em`).
     */
    internal fun buildStyle(style: Map<*, *>?): String {
        if (style == null) return ""
        val out = mutableListOf<String>()
        fun str(key: String, prop: String = kebab(key)) {
            val v = style[key] as? String
            if (!v.isNullOrEmpty()) out.add("$prop:$v")
        }
        fun numOrStr(key: String, prop: String = kebab(key)) {
            if (!style.containsKey(key)) return
            when (val raw = style[key]) {
                is Number -> out.add("$prop:${trimNum(raw.toDouble())}em")
                is String -> if (raw.isNotEmpty()) out.add("$prop:$raw")
            }
        }
        str("fontStyle"); str("fontWeight"); str("fontSize"); str("color")
        str("background"); str("backgroundColor"); str("verticalAlign"); str("textAlign")
        str("textEmphasis"); str("textShadow")
        if (style.containsKey("textDecorationLine")) {
            when (val v = style["textDecorationLine"]) {
                is List<*> -> v.mapNotNull { it as? String }.joinToString(" ")
                    .takeIf { it.isNotEmpty() }?.let { out.add("text-decoration:$it") }
                is String -> if (v.isNotEmpty()) out.add("text-decoration:$v")
            }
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

    private fun trimNum(value: Double): String =
        if (value == kotlin.math.floor(value) && !value.isInfinite()) {
            value.toLong().toString()
        } else {
            value.toString()
        }

    private fun kebab(camel: String): String {
        val sb = StringBuilder()
        for (c in camel) {
            if (c.isUpperCase()) sb.append('-').append(c.lowercaseChar()) else sb.append(c)
        }
        return sb.toString()
    }

    // ------------------------------------------------------------------
    // Plain-text extraction (mirrors _extractGlossaryData + _getText rules)
    // ------------------------------------------------------------------

    /** Collects `data.content == 'glossary'` node texts, like Yomitan. */
    fun extractGlossaryStrings(content: Any?): List<String> {
        val queue = extractGlossaryNodes(content)
        val out = mutableListOf<String>()
        queue.forEach { node -> out.addAll(convertGlossaryNode(node)) }
        return out
    }

    private fun extractGlossaryNodes(content: Any?): List<Any?> {
        val out = mutableListOf<Any?>()
        when (content) {
            is List<*> -> content.forEach { out.addAll(extractGlossaryNodes(it)) }
            is Map<*, *> -> {
                val data = content["data"] as? Map<*, *>
                if (data?.get("content") == "glossary") {
                    out.add(content)
                } else if (content.containsKey("content")) {
                    out.addAll(extractGlossaryNodes(listOf(content["content"])))
                }
            }
        }
        return out
    }

    private fun convertGlossaryNode(node: Any?): List<String> {
        val out = mutableListOf<String>()
        when (node) {
            is String -> out.add(node)
            is List<*> -> node.forEach { out.addAll(convertGlossaryNode(it)) }
            is Map<*, *> -> {
                val inner = node["content"]
                if (node["tag"] == "ruby") {
                    out.add(textify(renderContent(inner, "", { _, _ -> null }, null)))
                } else if (inner != null) {
                    out.addAll(convertGlossaryNode(listOf(inner)))
                }
            }
        }
        return out
    }

    /**
     * Tag-to-whitespace rules ported from `_getText`: block tags become
     * newlines, inline tags spaces, furigana becomes `text[reading]`, all other
     * tags are stripped, `<`/`>` escaped, newlines condensed to `<br>`.
     */
    private val BLOCK_TAG = Regex("<(div|li|ol|ul|br|details|summary|hr)(\\s.*?>|>)")
    private val INLINE_TAG = Regex("<(span|a|ruby)(\\s.*?>|>)")
    private val RT_OPEN = Regex("<rt(\\s.*?>|>)")
    private val ANY_TAG = Regex("<.*?>", RegexOption.DOT_MATCHES_ALL)
    private val NEWLINE_RUN = Regex("\n+")
    private val LEADING_BREAK = Regex("^(\\s*<br>\\s*|\\s*)")

    fun textify(html: String): String {
        var s = html
        s = s.replace(BLOCK_TAG, "\n")
        s = s.replace(INLINE_TAG, " ")
        s = s.replace(RT_OPEN, "[")
        s = s.replace("</rt>", "]")
        s = s.replace(ANY_TAG, "")
        s = s.replace("<", "&lt;")
        s = s.replace(">", "&gt;")
        s = s.replace(NEWLINE_RUN, "<br>")
        s = s.replace(LEADING_BREAK, "")
        s = s.replace("<br>", "<br>\n")
        return s
    }

    // ------------------------------------------------------------------
    // Pronunciation representations (mirrors PronunciationGenerator)
    // ------------------------------------------------------------------

    fun pronunciationText(morae: List<String>, position: Int): String {
        val sb = StringBuilder()
        sb.append("<span class=\"pronunciation-text\">")
        morae.forEachIndexed { i, mora ->
            val high = JapaneseText.isMoraPitchHigh(i, position)
            val highNext = JapaneseText.isMoraPitchHigh(i + 1, position)
            sb.append("<span class=\"pronunciation-mora\" data-position=\"").append(i).append("\"")
            sb.append(" data-pitch=\"").append(if (high) "high" else "low").append("\"")
            sb.append(" data-pitch-next=\"").append(if (highNext) "high" else "low").append("\">")
            for (ch in mora) {
                sb.append("<span class=\"pronunciation-character\">")
                    .append(escapeText(ch.toString())).append("</span>")
            }
            sb.append("</span>")
        }
        sb.append("</span>")
        return sb.toString()
    }

    fun downstepNotation(position: Int): String =
        "<span class=\"pronunciation-downstep-notation\" data-downstep-position=\"$position\">" +
            "<span class=\"pronunciation-downstep-notation-prefix\">[</span>" +
            "<span class=\"pronunciation-downstep-notation-number\">$position</span>" +
            "<span class=\"pronunciation-downstep-notation-suffix\">]</span></span>"

    fun pronunciationGraph(morae: List<String>, position: Int): String {
        val count = morae.size
        val points = morae.mapIndexed { i, _ ->
            val high = JapaneseText.isMoraPitchHigh(i, position)
            "${i * 50 + 25} ${if (high) 25 else 75}"
        }
        // Document order mirrors the generator: line path, tail path, dots,
        // then the end triangle.
        val result = StringBuilder()
        result.append("<svg xmlns=\"http://www.w3.org/2000/svg\" class=\"pronunciation-graph\"")
        result.append(" focusable=\"false\" viewBox=\"0 0 ${50 * (count + 1)} 100\">")
        if (count > 0) {
            result.append("<path class=\"pronunciation-graph-line\" d=\"M${points.joinToString(" L")}\"/>")
            val highTail = JapaneseText.isMoraPitchHigh(count, position)
            val tx = count * 50 + 25
            val ty = if (highTail) 25 else 75
            val tailPoints = points.drop(points.size - 1) + "$tx $ty"
            result.append("<path class=\"pronunciation-graph-line-tail\" d=\"M${tailPoints.joinToString(" L")}\"/>")
            morae.forEachIndexed { i, _ ->
                val high = JapaneseText.isMoraPitchHigh(i, position)
                val highNext = JapaneseText.isMoraPitchHigh(i + 1, position)
                val x = i * 50 + 25
                val y = if (high) 25 else 75
                if (high && !highNext) {
                    result.append("<circle class=\"pronunciation-graph-dot-downstep1\" cx=\"$x\" cy=\"$y\" r=\"15\"/>")
                    result.append("<circle class=\"pronunciation-graph-dot-downstep2\" cx=\"$x\" cy=\"$y\" r=\"5\"/>")
                } else {
                    result.append("<circle class=\"pronunciation-graph-dot\" cx=\"$x\" cy=\"$y\" r=\"15\"/>")
                }
            }
            result.append("<path class=\"pronunciation-graph-triangle\" d=\"M0 13 L15 -13 L-15 -13 Z\"")
            result.append(" transform=\"translate($tx,$ty)\"/>")
        }
        result.append("</svg>")
        return result.toString()
    }

    fun pronunciationGraphJJ(morae: List<String>, position: Int): String {
        val patt = pitchValueToPattJJ(morae.size, position)
        val positions = maxOf(morae.size, patt.length)
        val stepWidth = 35
        val marginLr = 16
        val svgWidth = maxOf(0, ((positions - 1) * stepWidth) + (marginLr * 2))
        val sb = StringBuilder()
        sb.append("<svg xmlns=\"http://www.w3.org/2000/svg\"")
        sb.append(" width=\"${svgWidth * (3.0 / 5)}px\" height=\"45px\" viewBox=\"0 0 $svgWidth 75\">")
        if (morae.isEmpty()) {
            sb.append("</svg>")
            return sb.toString()
        }
        morae.forEachIndexed { i, mora ->
            textJJ(sb, marginLr + (i * stepWidth) - 11, mora)
        }
        val paths = StringBuilder()
        val circles = StringBuilder()
        var prevX = -1
        var prevY = -1
        patt.forEachIndexed { i, accent ->
            val x = marginLr + (i * stepWidth)
            val y = if (accent == 'H') 5 else 30
            if (i >= morae.size) {
                circles.append("<circle r=\"4\" cx=\"${x + 4}\" cy=\"$y\" stroke=\"currentColor\" stroke-width=\"2\" fill=\"none\"/>")
            } else {
                circles.append("<circle r=\"5\" cx=\"$x\" cy=\"$y\" style=\"opacity:1;fill:currentColor;\"/>")
            }
            if (i > 0) {
                val type = when {
                    prevY == y -> "s"
                    prevY < y -> "d"
                    else -> "u"
                }
                val delta = when (type) {
                    "s" -> "$stepWidth,0"
                    "u" -> "$stepWidth,-25"
                    else -> "$stepWidth,25"
                }
                paths.append("<path d=\"m $prevX,$prevY $delta\" style=\"fill:none;stroke:currentColor;stroke-width:1.5;\"/>")
            }
            prevX = x
            prevY = y
        }
        sb.append(paths).append(circles).append("</svg>")
        return sb.toString()
    }

    private fun pitchValueToPattJJ(numberOfMora: Int, pitchValue: Int): String {
        if (numberOfMora < 1) return ""
        return when {
            pitchValue == 0 -> "L" + "H".repeat(numberOfMora)
            pitchValue == 1 -> "H" + "L".repeat(numberOfMora)
            pitchValue >= 2 -> {
                val stepdown = pitchValue - 2
                "LH" + "H".repeat(stepdown) + "L".repeat(numberOfMora - pitchValue + 1)
            }
            else -> ""
        }
    }

    private fun textJJ(sb: StringBuilder, x: Int, mora: String) {
        val style20 = "font-size:20px;font-family:sans-serif;fill:currentColor;"
        if (mora.length == 1) {
            sb.append("<text x=\"$x\" y=\"67.5\" style=\"$style20\">")
                .append(escapeText(mora)).append("</text>")
        } else {
            sb.append("<text x=\"${x - 5}\" y=\"67.5\" style=\"$style20\">")
                .append(escapeText(mora[0].toString())).append("</text>")
            sb.append("<text x=\"${x + 12}\" y=\"67.5\" style=\"font-size:14px;font-family:sans-serif;fill:currentColor;\">")
                .append(escapeText(mora[1].toString())).append("</text>")
        }
    }
}
