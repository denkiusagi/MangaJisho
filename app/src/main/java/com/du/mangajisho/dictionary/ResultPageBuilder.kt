package com.du.mangajisho.dictionary

import de.manhhao.hoshi.LookupResult

/**
 * Assembles the full HTML page for search results, styled the way Yomitan
 * renders them: dictionary CSS is injected and each result is laid out as a
 * headword (expression + reading + frequency tags) followed by glossaries
 * grouped per dictionary.
 */
object ResultPageBuilder {

    suspend fun build(
        results: List<LookupResult>,
        dictionaryCss: Map<String, String>,
        darkMode: Boolean,
        mediaLoader: suspend (dictName: String, path: String) -> ByteArray?
    ): String {
        val css = dictionaryCss.values.joinToString("\n")

        val body = StringBuilder()
        results.forEachIndexed { index, result ->
            body.append(buildResult(result, index, mediaLoader))
        }

        val vars = if (darkMode) {
            """
            --fg: #e8e6e3;
            --text-color: #e8e6e3;
            --bg: #1c1b1f;
            --mj-reading: #b0b0b0;
            --mj-freq-bg: #3a3a3a;
            --mj-freq-fg: #cccccc;
            --mj-dict: #9a9a9a;
            --mj-divider: #3a3a3a;
            --mj-link: #8ab4f8;
            """.trimIndent()
        } else {
            """
            --fg: #1f1f1f;
            --text-color: #1f1f1f;
            --bg: #ffffff;
            --mj-reading: #666666;
            --mj-freq-bg: #e0e0e0;
            --mj-freq-fg: #444444;
            --mj-dict: #888888;
            --mj-divider: #dddddd;
            --mj-link: #1a73e8;
            """.trimIndent()
        }

        return """
        <!DOCTYPE html>
        <html>
        <head>
        <meta charset="utf-8"/>
        <meta name="viewport" content="width=device-width, initial-scale=1"/>
        <style>
        :root {
            ${vars}
            --font-size-no-units: 14;
        }
        @media (prefers-color-scheme: dark) {
            :root {
                --fg: #e8e6e3;
                --text-color: #e8e6e3;
                --bg: #1c1b1f;
                --mj-reading: #b0b0b0;
                --mj-freq-bg: #3a3a3a;
                --mj-freq-fg: #cccccc;
                --mj-dict: #9a9a9a;
                --mj-divider: #3a3a3a;
                --mj-link: #8ab4f8;
            }
        }
        * {
            box-sizing: border-box;
        }
        html, body {
            margin: 0;
            padding: 0;
            background: var(--bg);
        }
        body {
            font-family: -apple-system, 'Segoe UI', Roboto, 'Noto Sans JP', sans-serif;
            font-size: 14px;
            color: var(--fg);
            padding: 12px;
        }
        .mj-result {
            margin-bottom: 0;
            padding: 14px 0;
        }
        .mj-result + .mj-result {
            border-top: 1px solid var(--mj-divider);
        }
        .mj-headword {
            font-size: 22px;
            font-weight: 600;
            display: flex;
            align-items: baseline;
            flex-wrap: wrap;
            gap: 8px;
        }
        .mj-reading {
            font-size: 16px;
            color: var(--mj-reading);
        }
        .mj-freq {
            font-size: 11px;
            background: var(--mj-freq-bg);
            border-radius: 4px;
            padding: 1px 6px;
            color: var(--mj-freq-fg);
        }
        .mj-dict-name {
            font-size: 11px;
            color: var(--mj-dict);
            margin: 8px 0 2px 0;
            text-transform: none;
        }
        .glossary-item {
            margin-bottom: 4px;
        }
        a {
            color: var(--mj-link);
        }
        /* Generic base table styling (mirrors Yomitan's display.css). Many
           dictionaries' styles.css only set border-width and rely on a base
           stylesheet for border-style/color/collapse — provide it here so any
           dictionary's tables render correctly. */
        table {
            border-collapse: collapse;
            margin-top: 0.25em;
        }
        th,
        td {
            border: 1px solid var(--text-color);
            padding: 0.15em 0.5em;
            vertical-align: middle;
        }
        th {
            font-weight: 600;
        }
        ${css}
        /* Remove browser-default list indentation so definitions line up with
           the headword instead of being pushed to the right. Placed after the
           dictionary CSS so it wins the cascade for list padding/margins. */
        .mj-result ul,
        .mj-result ol {
            margin: 0;
            padding-inline-start: 1.1em;
        }
        .mj-result li {
            margin: 0;
        }
        .mj-result p {
            margin: 0;
        }
        </style>
        </head>
        <body>
        ${body}
        </body>
        </html>
        """.trimIndent()
    }

    private suspend fun buildResult(
        result: LookupResult,
        index: Int,
        mediaLoader: suspend (String, String) -> ByteArray?
    ): String {
        val sb = StringBuilder()
        sb.append("<div class=\"mj-result\" id=\"result-$index\">")
        sb.append("<div class=\"mj-headword\">")

        // Expression with furigana-like reading
        sb.append("<span class=\"mj-expression\">").append(escape(result.matched)).append("</span>")
        if (result.term.reading.isNotEmpty() && result.term.reading != result.matched) {
            sb.append("<span class=\"mj-reading\">【").append(escape(result.term.reading)).append("】</span>")
        }
        if (result.deinflected.isNotEmpty() && result.deinflected != result.matched) {
            sb.append("<span class=\"mj-reading\">← ").append(escape(result.deinflected)).append("</span>")
        }

        // Frequency tags
        result.term.frequencies.forEach { freqEntry ->
            freqEntry.frequencies.firstOrNull()?.displayValue?.let { value ->
                sb.append("<span class=\"mj-freq\">").append(escape(value)).append("</span>")
            }
        }

        sb.append("</div>")

        // Glossaries grouped by dictionary
        result.term.glossaries
            .groupBy { it.dictName }
            .forEach { (dictName, entries) ->
                if (dictName.isNotEmpty()) {
                    sb.append("<div class=\"mj-dict-name\">").append(escape(dictName)).append("</div>")
                }
                entries.forEach { entry ->
                    sb.append(GlossaryHtmlRenderer.renderGlossaryArray(dictName, entry.glossary, mediaLoader))
                }
            }

        sb.append("</div>")
        return sb.toString()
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