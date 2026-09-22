package com.du.mangajisho.dictionary

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * Converts Yomitan glossary entries (plain strings or `structured-content`
 * JSON) into HTML that matches Yomitan's generated DOM, so the dictionary's
 * own `styles.css` (which selects on `data-sc-content` / `data-sc-class`)
 * applies exactly as it does in Yomitan.
 *
 * `mediaLoader` resolves `img` tag media paths (via hoshidicts `getMediaFile`)
 * to bytes so images can be inlined as base64 data URIs.
 */
object GlossaryHtmlRenderer {

    suspend fun renderGlossaryArray(
        dictName: String,
        glossaryJson: String,
        mediaLoader: suspend (dictName: String, path: String) -> ByteArray?
    ): String {
        val sb = StringBuilder()
        try {
            val arr = JSONArray(glossaryJson)
            for (i in 0 until arr.length()) {
                val item = arr.opt(i)
                if (item is String) {
                    sb.append("<div class=\"glossary-item\">").append(escape(item)).append("</div>")
                } else if (item is JSONObject) {
                    sb.append(renderStructured(item, dictName, mediaLoader))
                }
            }
        } catch (e: Exception) {
            sb.append(escape(glossaryJson))
        }
        return sb.toString()
    }

    private suspend fun renderStructured(
        obj: JSONObject,
        dictName: String,
        mediaLoader: suspend (String, String) -> ByteArray?
    ): String {
        val type = obj.optString("type")
        val content = obj.opt("content")
        if (type == "structured-content") {
            return renderContent(content, dictName, mediaLoader)
        }
        return renderContent(content, dictName, mediaLoader)
    }

    private suspend fun renderContent(
        content: Any?,
        dictName: String,
        mediaLoader: suspend (String, String) -> ByteArray?
    ): String {
        return when (content) {
            null -> ""
            is String -> escape(content)
            is JSONArray -> {
                val sb = StringBuilder()
                for (i in 0 until content.length()) {
                    val item = content.opt(i)
                    when (item) {
                        is String -> sb.append(escape(item))
                        is JSONObject -> sb.append(renderNode(item, dictName, mediaLoader))
                    }
                }
                sb.toString()
            }
            is JSONObject -> renderNode(content, dictName, mediaLoader)
            else -> ""
        }
    }

    private suspend fun renderNode(
        node: JSONObject,
        dictName: String,
        mediaLoader: suspend (String, String) -> ByteArray?
    ): String {
        val tag = node.optString("tag").ifEmpty { return "" }
        if (tag == "br") return "<br/>"

        val sb = StringBuilder()
        sb.append("<").append(tag)

        // data -> attributes (content -> data-sc-content, class -> data-sc-class, others -> data-<key>)
        node.optJSONObject("data")?.let { data ->
            data.keys().forEach { key ->
                val value = data.optString(key)
                if (value.isNotEmpty()) {
                    when (key) {
                        "content" -> sb.append(" data-sc-content=\"").append(escape(value)).append("\"")
                        "class" -> sb.append(" data-sc-class=\"").append(escape(value)).append("\"")
                        else -> sb.append(" data-").append(key).append("=\"").append(escape(value)).append("\"")
                    }
                }
            }
        }

        // style object (camelCase CSS props) -> inline style
        node.optJSONObject("style")?.let { style ->
            val css = style.keys().asSequence()
                .filter { !style.optString(it).isNullOrEmpty() }
                .joinToString(";") { key ->
                    "${kebab(key)}:${style.optString(key)}"
                }
            if (css.isNotEmpty()) sb.append(" style=\"").append(css).append("\"")
        }

        // plain attributes
        for (attr in listOf("title", "lang", "href", "alt", "width", "height")) {
            val v = node.optString(attr)
            if (v.isNotEmpty()) sb.append(" ").append(attr).append("=\"").append(escape(v)).append("\"")
        }

        // images: inline base64 via mediaLoader
        if (tag == "img") {
            val path = node.optString("path")
            val bytes = path.ifEmpty { null }?.let { mediaLoader(dictName, it) }
            if (bytes != null) {
                val mime = mimeFor(path)
                val b64 = android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
                sb.append(" src=\"data:").append(mime).append(";base64,").append(b64).append("\"")
            }
            sb.append("/>")
            return sb.toString()
        }

        sb.append(">")
        sb.append(renderContent(node.opt("content"), dictName, mediaLoader))
        sb.append("</").append(tag).append(">")
        return sb.toString()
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

    private fun escape(s: String): String = buildString {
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