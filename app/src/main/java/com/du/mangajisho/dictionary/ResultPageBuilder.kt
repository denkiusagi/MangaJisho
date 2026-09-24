package com.du.mangajisho.dictionary

import de.manhhao.hoshi.LookupResult

/**
 * Assembles the full HTML page for search results, styled the way Yomitan
 * renders them: dictionary CSS is injected and each result is laid out as a
 * headword (expression + reading + frequency tags + pitch accents) followed by
 * glossaries grouped per dictionary.
 *
 * Frequency and pitch accents are rendered with Yomitan's real class names
 * (`.frequency-group-item`, `.pronunciation`, `.pronunciation-mora`,
 * `.pronunciation-graph`, ...) so any dictionary-provided styles.css that
 * targets Yomitan's markup applies to them.
 */
object ResultPageBuilder {

    suspend fun build(
        results: List<LookupResult>,
        dictionaryCss: Map<String, String>,
        darkMode: Boolean,
        backgroundColor: String,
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
            --text-color: #d4d4d4;
            --bg: ${backgroundColor};
            --mj-reading: #b0b0b0;
            --mj-dict: #9a9a9a;
            --mj-divider: #2f2f2f;
            --mj-link: #4a91ed;
            --pronunciation-annotation-color: #ffffff;
            --tag-text-color: #f1f1f1;
            --tag-border-color: transparent;
            --tag-default-background-color: #69696e;
            --tag-dictionary-background-color: #9057ad;
            --tag-frequency-background-color: #489148;
            --tag-pronunciation-dictionary-background-color: #6640be;
            --tag-part-of-speech-background-color: #565656;
            --tag-height-no-units: 20;
            --tag-font-size-no-units: 11;
            --tag-font-weight: bold;
            --tag-border-radius: 0.25em;
            --text-color-light3: #9a9a9a;
            """.trimIndent()
        } else {
            """
            --fg: #1f1f1f;
            --text-color: #1f1f1f;
            --bg: ${backgroundColor};
            --mj-reading: #666666;
            --mj-dict: #888888;
            --mj-divider: #dddddd;
            --mj-link: #1a73e8;
            --pronunciation-annotation-color: #000000;
            --tag-text-color: #ffffff;
            --tag-border-color: transparent;
            --tag-default-background-color: #8a8a91;
            --tag-dictionary-background-color: #aa66cc;
            --tag-frequency-background-color: #5cb85c;
            --tag-pronunciation-dictionary-background-color: #6640be;
            --tag-part-of-speech-background-color: #565656;
            --tag-height-no-units: 20;
            --tag-font-size-no-units: 11;
            --tag-font-weight: bold;
            --tag-border-radius: 0.25em;
            --text-color-light3: #888888;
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
            --tag-height: calc(1em * var(--tag-height-no-units) / var(--font-size-no-units));
            --tag-font-size: calc(1em * var(--tag-font-size-no-units) / var(--font-size-no-units));
        }
        @media (prefers-color-scheme: dark) {
            :root {
                --fg: #e8e6e3;
                --text-color: #d4d4d4;
                --bg: ${backgroundColor};
                --mj-reading: #b0b0b0;
                --mj-dict: #9a9a9a;
                --mj-divider: #2f2f2f;
                --mj-link: #4a91ed;
                --pronunciation-annotation-color: #ffffff;
                --tag-text-color: #f1f1f1;
                --tag-border-color: transparent;
                --tag-default-background-color: #69696e;
                --tag-dictionary-background-color: #9057ad;
                --tag-frequency-background-color: #489148;
                --tag-pronunciation-dictionary-background-color: #6640be;
                --tag-part-of-speech-background-color: #565656;
                --text-color-light3: #9a9a9a;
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
        /* ---- Yomitan entry layout ---- */
        .entry {
            padding: 10px 0;
            position: relative;
        }
        .entry + .entry {
            border-top: 1px solid var(--mj-divider);
        }
        .entry-header {
            clear: both;
        }
        .headword-list {
            display: inline;
            margin-right: 0.5em;
        }
        .headword {
            display: inline-block;
        }
        .headword-text-container {
            display: inline-block;
            font-size: 2em;
            font-weight: normal;
        }
        .headword-term {
            color: var(--fg);
        }
        .headword-reading {
            color: var(--mj-reading);
            font-size: 0.75em;
            margin-left: 0.5em;
            font-weight: normal;
        }
        .headword-reading-deinflected {
            margin-left: 0.25em;
            color: var(--mj-dict);
        }
        .entry-body {
            clear: both;
        }
        .entry-body-section {
            margin: 0.25em 0;
        }
        .entry-body-section-content {
            margin: 0;
            padding: 0;
        }
        .definition-list {
            list-style-type: none;
            padding-left: 0;
        }
        .definition-item {
            margin: 0;
        }
        .definition-item + .definition-item {
            margin-top: 6px;
        }
        .gloss-list {
            margin: 0;
            padding-inline-start: 1.1em;
        }
        .gloss-item {
            margin: 0;
        }
        .glossary-item {
            margin-bottom: 4px;
        }
        .tag-list {
            display: inline;
        }
        a {
            color: var(--mj-link);
        }

        /* ---- Yomitan tag (frequency) styling ---- */
        .frequency-group-list {
            display: inline;
        }
        .frequency-group-item {
            display: inline;
        }
        .frequency-item {
            display: inline;
        }
        .frequency-value-list {
            display: inline;
        }
        .frequency-value {
            display: inline;
            font-weight: var(--tag-font-weight);
        }
        .tag {
            --tag-color: var(--tag-default-background-color);
            display: inline-flex;
            flex-flow: row nowrap;
            align-items: stretch;
            border: none;
            font-size: 1em;
            min-height: var(--tag-height);
            margin: calc(1em / var(--font-size-no-units)) 0.375em calc(1em / var(--font-size-no-units)) 0;
        }
        .tag-label {
            display: flex;
            flex-flow: row nowrap;
            align-items: center;
            background-color: var(--tag-color);
            border-radius: var(--tag-border-radius);
            padding: calc(2.5em / var(--font-size-no-units)) 0.375em calc(2.5em / var(--font-size-no-units)) 0.375em;
            color: var(--tag-text-color);
        }
        .tag-label-content {
            display: block;
            font-size: var(--tag-font-size);
            font-weight: var(--tag-font-weight);
        }
        .tag-body {
            display: flex;
            flex-flow: row nowrap;
            align-items: center;
            position: relative;
            padding: 0 0.375em 0 0.375em;
            border-radius: var(--tag-border-radius);
            border-top-left-radius: 0;
            border-bottom-left-radius: 0;
        }
        .tag-body-content {
            display: block;
            position: relative;
        }
        .tag.tag-has-body>.tag-label {
            border-top-right-radius: 0;
            border-bottom-right-radius: 0;
        }
        .tag[data-category=frequency] {
            --tag-color: var(--tag-frequency-background-color);
        }
        .tag[data-category=pronunciation-dictionary] {
            --tag-color: var(--tag-pronunciation-dictionary-background-color);
        }
        .tag[data-category=dictionary] {
            --tag-color: var(--tag-dictionary-background-color);
        }
        .tag[data-category=partOfSpeech] {
            --tag-color: var(--tag-part-of-speech-background-color);
        }

        /* ---- Yomitan pitch accent styling ---- */
        .pronunciation-group-list {
            margin: 0;
            padding: 0;
            list-style-type: none;
            display: flex;
            flex-flow: row wrap;
            gap: 0.25em 0;
        }
        .pronunciation-group-tag-list {
            margin-right: 0.375em;
        }
        .pronunciation-group-tag-list:not([data-count='0']) {
            margin-right: 0.375em;
        }
        .pronunciation {
            display: inline;
            line-height: 1.5;
            margin-right: 0.5em;
        }
        .pronunciation-downstep-notation-container {
            margin-left: 0.25em;
        }
        .pronunciation-graph-container {
            margin-left: 0.25em;
        }
        .pronunciation-text {
            display: inline;
        }
        .pronunciation-mora {
            display: inline-block;
            position: relative;
        }
        .pronunciation-mora-line {
            border-color: var(--pronunciation-annotation-color);
        }
        .pronunciation-mora[data-pitch=high]>.pronunciation-mora-line {
            display: block;
            user-select: none;
            pointer-events: none;
            position: absolute;
            top: 0.1em;
            left: 0;
            right: 0;
            height: 0;
            border-top-width: 0.1em;
            border-top-style: solid;
        }
        .pronunciation-mora[data-pitch=high][data-pitch-next=low]>.pronunciation-mora-line {
            right: -0.1em;
            height: 0.4em;
            border-right-width: 0.1em;
            border-right-style: solid;
        }
        .pronunciation-mora[data-pitch=high][data-pitch-next=low] {
            padding-right: 0.1em;
            margin-right: 0.1em;
        }
        .pronunciation-character {
            display: inline;
        }
        .pronunciation-graph {
            display: inline-block;
            vertical-align: middle;
            height: 1.5em;
        }
        .pronunciation-graph-line,
        .pronunciation-graph-line-tail {
            fill: none;
            stroke: var(--pronunciation-annotation-color);
            stroke-width: 5;
        }
        .pronunciation-graph-line-tail {
            stroke-dasharray: 5 5;
        }
        .pronunciation-graph-dot {
            fill: var(--pronunciation-annotation-color);
            stroke: var(--pronunciation-annotation-color);
            stroke-width: 5;
        }
        .pronunciation-graph-dot-downstep1 {
            fill: none;
            stroke: var(--pronunciation-annotation-color);
            stroke-width: 5;
        }
        .pronunciation-graph-dot-downstep2 {
            fill: var(--pronunciation-annotation-color);
        }
        .pronunciation-graph-triangle {
            fill: none;
            stroke: var(--pronunciation-annotation-color);
            stroke-width: 5;
        }
        .pronunciation-downstep-notation {
            display: inline;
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
        .entry-body ul,
        .entry-body ol {
            margin: 0;
            padding-inline-start: 1.1em;
        }
        .entry-body li {
            margin: 0;
        }
        .entry-body p {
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
        sb.append("<div class=\"entry\" data-type=\"term\" id=\"result-$index\">")
        sb.append("<div class=\"entry-header\">")

        // Line 1: headword (expression + reading)
        sb.append("<div class=\"headword-list\">")
        sb.append("<div class=\"headword\">")
        sb.append("<div class=\"headword-text-container\">")
        sb.append("<span class=\"headword-term-outer\"><span class=\"headword-term\">")
        sb.append(escape(result.matched))
        sb.append("</span></span>")
        if (result.term.reading.isNotEmpty() && result.term.reading != result.matched) {
            sb.append("<span class=\"headword-reading-outer\"><span class=\"headword-reading\">")
            sb.append(escape(result.term.reading))
            sb.append("</span></span>")
        }
        if (result.deinflected.isNotEmpty() && result.deinflected != result.matched) {
            sb.append("<span class=\"headword-reading-outer\"><span class=\"headword-reading headword-reading-deinflected\">← ")
            sb.append(escape(result.deinflected))
            sb.append("</span></span>")
        }
        sb.append("</div>")
        sb.append("</div>")
        sb.append("</div>")
        sb.append("</div>")

        sb.append("<div class=\"entry-body\">")

        // Line 2: frequency group tags
        if (result.term.frequencies.isNotEmpty()) {
            sb.append("<div class=\"entry-body-section\" data-section-type=\"frequencies\">")
            sb.append("<div class=\"entry-body-section-content frequency-group-list\">")
            result.term.frequencies.forEach { freqEntry ->
                sb.append(buildFrequencyGroup(freqEntry, result.term.expression, result.term.reading))
            }
            sb.append("</div>")
            sb.append("</div>")
        }

        // Line 3: pitch accents, rendered as Yomitan pronunciation elements.
        if (result.term.pitches.isNotEmpty()) {
            sb.append("<div class=\"entry-body-section\" data-section-type=\"pronunciations\">")
            sb.append("<ol class=\"entry-body-section-content pronunciation-group-list\">")
            result.term.pitches.groupBy { it.dictName }.forEach { (dictName, entries) ->
                sb.append("<li class=\"pronunciation-group\">")
                sb.append("<span class=\"pronunciation-group-tag-list\" data-count=\"1\">")
                sb.append("<span class=\"tag\" data-category=\"pronunciation-dictionary\">")
                sb.append("<span class=\"tag-label\"><span class=\"tag-label-content\">")
                sb.append(escape(dictName))
                sb.append("</span></span>")
                sb.append("</span></span>")
                entries.forEach { entry ->
                    entry.pitchPositions.forEach { position ->
                        sb.append(buildPronunciation(entry.reading, position))
                    }
                }
                sb.append("</li>")
            }
            sb.append("</ol>")
            sb.append("</div>")
        }

        // Line 4: glossaries grouped by dictionary
        sb.append("<div class=\"entry-body-section\" data-section-type=\"definitions\">")
        sb.append("<ol class=\"entry-body-section-content definition-list\">")
        result.term.glossaries
            .groupBy { it.dictName }
            .forEach { (dictName, entries) ->
                sb.append("<li class=\"definition-item\">")
                sb.append("<div class=\"definition-item-inner\">")
                sb.append("<div class=\"definition-item-content\">")
                sb.append("<div class=\"definition-tag-list tag-list\">")
                if (dictName.isNotEmpty()) {
                    sb.append("<span class=\"tag\" data-category=\"dictionary\">")
                    sb.append("<span class=\"tag-label\"><span class=\"tag-label-content\">")
                    sb.append(escape(dictName))
                    sb.append("</span></span>")
                    sb.append("</span>")
                }
                sb.append("</div>")
                sb.append("<ul class=\"gloss-list\">")
                entries.forEach { entry ->
                    sb.append("<li class=\"gloss-item\"><span class=\"gloss-content\">")
                    sb.append(GlossaryHtmlRenderer.renderGlossaryArray(dictName, entry.glossary, mediaLoader))
                    sb.append("</span></li>")
                }
                sb.append("</ul>")
                sb.append("</div>")
                sb.append("</div>")
                sb.append("</li>")
            }
        sb.append("</ol>")
        sb.append("</div>")

        sb.append("</div>") // entry-body
        sb.append("</div>") // entry
        return sb.toString()
    }

    /**
     * Builds a Yomitan-style frequency-group tag: a tag labeled with the
     * dictionary name whose body contains the frequency value(s).
     */
    private fun buildFrequencyGroup(
        freqEntry: de.manhhao.hoshi.FrequencyEntry,
        term: String,
        reading: String
    ): String {
        val sb = StringBuilder()
        sb.append("<span class=\"frequency-group-item\" data-details=\"").append(escape(freqEntry.dictName)).append("\">")
        sb.append("<span class=\"tag frequency-group-tag tag-has-body\" data-category=\"frequency\" data-details=\"").append(escape(freqEntry.dictName)).append("\">")
        sb.append("<span class=\"tag-label\"><span class=\"tag-label-content\">").append(escape(freqEntry.dictName)).append("</span></span>")
        sb.append("<span class=\"tag-body\"><span class=\"tag-body-content\">")
        sb.append("<span class=\"frequency-item\" data-term=\"").append(escape(term)).append("\"")
        if (reading.isNotEmpty()) {
            sb.append(" data-has-reading=\"true\" data-reading-is-same=\"").append(if (reading == term) "true" else "false").append("\"")
        } else {
            sb.append(" data-has-reading=\"false\"")
        }
        sb.append(" data-dictionary=\"").append(escape(freqEntry.dictName)).append("\">")
        sb.append("<span class=\"frequency-disambiguation-list\" data-count=\"0\"></span>")
        sb.append("<span class=\"frequency-value-list\" data-frequency=\"").append(escape(freqEntry.frequencies.joinToString(",") { it.displayValue })).append("\">")
        freqEntry.frequencies.forEach { f ->
            sb.append("<span class=\"frequency-value\" data-frequency=\"").append(f.value).append("\"")
            if (f.displayValue.isNotEmpty() && f.displayValue != f.value.toString()) {
                sb.append(" data-display-value=\"").append(escape(f.displayValue)).append("\"")
            }
            sb.append(">").append(escape(f.displayValue.ifEmpty { f.value.toString() })).append("</span>")
        }
        sb.append("</span></span></span></span></span>")
        return sb.toString()
    }

    /**
     * Builds a Yomitan-style pronunciation (pitch accent) element: the reading
     * split into morae with high/low accent lines, the [N] downstep notation,
     * and the pitch graph.
     */
    private fun buildPronunciation(reading: String, position: Int): String {
        val morae = getKanaMorae(reading)
        val sb = StringBuilder()
        sb.append("<span class=\"pronunciation\" data-pronunciation-type=\"pitch-accent\"")
        sb.append(" data-pitch-accent-downstep-position=\"").append(position).append("\" data-tag-count=\"0\">")
        sb.append("<span class=\"pronunciation-tag-list\" data-count=\"0\"></span>")
        sb.append("<span class=\"pronunciation-downstep-notation-container\">")
        sb.append(buildDownstepNotation(position))
        sb.append("</span>")
        if (morae.isNotEmpty()) {
            sb.append("<span class=\"pronunciation-text-container\" lang=\"ja\">")
            sb.append(buildPronunciationText(morae, position))
            sb.append("</span>")
            sb.append("<span class=\"pronunciation-graph-container\">")
            sb.append(buildPronunciationGraph(morae, position))
            sb.append("</span>")
        }
        sb.append("</span>")
        return sb.toString()
    }

    private fun buildDownstepNotation(position: Int): String {
        return "<span class=\"pronunciation-downstep-notation\" data-downstep-position=\"$position\">" +
            "<span class=\"pronunciation-downstep-notation-prefix\">[</span>" +
            "<span class=\"pronunciation-downstep-notation-number\">$position</span>" +
            "<span class=\"pronunciation-downstep-notation-suffix\">]</span>" +
            "</span>"
    }

    private fun buildPronunciationText(morae: List<String>, position: Int): String {
        val sb = StringBuilder()
        sb.append("<span class=\"pronunciation-text\">")
        for (i in morae.indices) {
            val high = isMoraPitchHigh(i, position)
            val highNext = isMoraPitchHigh(i + 1, position)
            sb.append("<span class=\"pronunciation-mora\" data-position=\"").append(i)
                .append("\" data-pitch=\"").append(if (high) "high" else "low")
                .append("\" data-pitch-next=\"").append(if (highNext) "high" else "low").append("\">")
            for (c in morae[i]) {
                sb.append("<span class=\"pronunciation-character\">").append(escape(c.toString())).append("</span>")
            }
            sb.append("<span class=\"pronunciation-mora-line\"></span>")
            sb.append("</span>")
        }
        sb.append("</span>")
        return sb.toString()
    }

    /**
     * Builds the SVG pitch graph in the style of Yomitan: dots per mora at high
     * (top) or low (bottom), a double dot marking the downstep, a connecting
     * line, and a dashed tail ending in a triangle.
     */
    private fun buildPronunciationGraph(morae: List<String>, position: Int): String {
        val ii = morae.size
        val sb = StringBuilder()
        sb.append("<svg class=\"pronunciation-graph\" viewBox=\"0 0 ${50 * (ii + 1)} 100\" focusable=\"false\">")
        if (ii <= 0) {
            sb.append("</svg>")
            return sb.toString()
        }

        val path1 = StringBuilder()
        val path2 = StringBuilder()
        path1.append("M")
        var first = true
        val downsteps = mutableListOf<Pair<Int, Int>>()
        for (i in 0 until ii) {
            val high = isMoraPitchHigh(i, position)
            val highNext = isMoraPitchHigh(i + 1, position)
            val x = i * 50 + 25
            val y = if (high) 25 else 75
            if (high && !highNext) {
                sb.append("<circle class=\"pronunciation-graph-dot-downstep1\" cx=\"$x\" cy=\"$y\" r=\"15\"></circle>")
                sb.append("<circle class=\"pronunciation-graph-dot-downstep2\" cx=\"$x\" cy=\"$y\" r=\"5\"></circle>")
                downsteps.add(Pair(x, y))
            } else {
                sb.append("<circle class=\"pronunciation-graph-dot\" cx=\"$x\" cy=\"$y\" r=\"15\"></circle>")
            }
            if (!first) path1.append(" L")
            path1.append("$x $y")
            first = false
        }
        sb.append("<path class=\"pronunciation-graph-line\" d=\"").append(path1).append("\"></path>")

        val highEnd = isMoraPitchHigh(ii, position)
        val xTail = ii * 50 + 25
        val yTail = if (highEnd) 25 else 75
        sb.append("<path class=\"pronunciation-graph-triangle\" d=\"M0 13 L15 -13 L-15 -13 Z\" transform=\"translate($xTail,$yTail)\"></path>")
        path2.append("M$xTail $yTail")
        sb.append("<path class=\"pronunciation-graph-line-tail\" d=\"").append(path2).append("\"></path>")
        sb.append("</svg>")
        return sb.toString()
    }

    /** Splits a kana reading into morae, joining small kana with the previous mora. */
    private fun getKanaMorae(text: String): List<String> {
        val morae = mutableListOf<String>()
        for (c in text) {
            if (isSmallKana(c) && morae.isNotEmpty()) {
                morae[morae.size - 1] += c
            } else {
                morae.add(c.toString())
            }
        }
        return morae
    }

    private fun isSmallKana(c: Char): Boolean = c in SMALL_KANA

    /** Yomitan's isMoraPitchHigh: position 0 = heiban, 1 = atamadaka, else nakadaka/odaka. */
    private fun isMoraPitchHigh(moraIndex: Int, position: Int): Boolean = when (position) {
        0 -> moraIndex > 0
        1 -> moraIndex < 1
        else -> moraIndex > 0 && moraIndex < position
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

    private val SMALL_KANA = "ゃゅょゎぁぃぅぇぉっヵヶャュョヮァィゥェォッヵヶｬｭｮｧｨｩｪｫｯ"
}