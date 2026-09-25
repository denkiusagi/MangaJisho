package com.du.mangajisho.anki

import com.du.mangajisho.dictionary.JapaneseText

/**
 * Kotlin port of Yomitan's default Anki field templates
 * (`default-anki-field-templates.handlebars`) for term cards.
 *
 * Each `{marker}` in a card-format field value is replaced with the HTML
 * described below; unknown markers become `{<name>-render-error}` and are
 * collected in [errors] (mirrors `anki-template-util.js`).
 *
 * Phase 1 coverage (term markers):
 * expression/reading/furigana(-plain)/dictionary(-alias)/glossary(-brief/
 * -no-dictionary/-plain/-first variants)/tags/part-of-speech/conjugation/
 * sentence(-furigana[-plain])/cloze markers/search-query/document-title/url(-plain)/
 * frequencies/frequency-harmonic|average-rank|occurrence/pitch-accents/
 * -graphs(-jj)/-positions/-categories + dynamic single-glossary and single-
 * frequency(-number) markers per enabled dictionary (kebab-cased).
 *
 * Deferred to Phase 2/3 (render as empty, no error): audio, screenshot,
 * clipboard-image/text, popup-selection-text. sentence-furigana falls back to
 * the plain sentence until the text-furigana scanner lands in Phase 2.
 */
object AnkiFieldRenderer {

    private val MARKER_REGEX = Regex("\\{([\\p{L}\\p{N}_-]+)\\}")

    fun containsMarker(template: String): Boolean = MARKER_REGEX.containsMatchIn(template)

    fun markersIn(template: String): List<String> =
        MARKER_REGEX.findAll(template).map { it.groupValues[1] }.toList()

    /**
     * Renders [template], appending render errors to [errors].
     * Pure/sync (glossary HTML is pre-rendered into [data]); JVM-testable.
     */
    fun render(template: String, data: TermNoteData, errors: MutableList<String> = mutableListOf()): String {
        return MARKER_REGEX.replace(template) { match ->
            val marker = match.groupValues[1]
            renderMarker(marker, data) ?: run {
                errors.add(marker)
                "{$marker-render-error}"
            }
        }
    }

    private fun renderMarker(marker: String, data: TermNoteData): String? {
        when (marker) {
            "expression" -> return escape(data.expression)
            "reading" -> return escape(data.reading)
            "furigana" -> return data.furiganaHtml
            "furigana-plain" -> return escape(data.furiganaPlain)
            "dictionary" -> return escape(data.dictionary)
            "dictionary-alias" -> return escape(data.dictionaryAlias)
            "glossary" -> return data.glossaryHtml
            "glossary-brief" -> return data.glossaryBriefHtml
            "glossary-no-dictionary" -> return data.glossaryNoDictionaryHtml
            "glossary-plain" -> return data.glossaryPlainHtml
            "glossary-plain-no-dictionary" -> return stripDictPrefix(data.glossaryPlainHtml)
            "glossary-first" -> return data.glossaryFirstHtml
            "glossary-first-brief" -> return data.glossaryFirstBriefHtml
            "glossary-first-no-dictionary" -> return data.glossaryFirstNoDictionaryHtml
            "tags" -> return escape(data.tags)
            "part-of-speech" -> return escape(data.partOfSpeech)
            "conjugation" -> return data.conjugation
            "sentence" -> return escape(data.sentence)
            "sentence-furigana" -> return escape(data.sentence)
            "sentence-furigana-plain" -> return escape(data.sentence)
            "cloze-body" -> return escape(data.clozeBody)
            "cloze-body-kana" -> return escape(data.clozeBodyKana)
            "cloze-prefix" -> return escape(data.clozePrefix)
            "cloze-suffix" -> return escape(data.clozeSuffix)
            "search-query" -> return escapeMultiline(data.searchQuery)
            "document-title" -> return escape(data.documentTitle)
            "url" -> return if (data.url.isBlank()) "" else
                "<a href=\"${escapeAttr(data.url)}\">${escape(data.url)}</a>"
            "url-plain" -> return escape(data.url)
            "frequencies" -> return data.frequenciesHtml
            "frequency-harmonic-rank" -> return rankOr9999999(data.frequencyHarmonicRank)
            "frequency-harmonic-occurrence" -> return occurrenceOrZero(data.frequencyHarmonicOccurrence)
            "frequency-average-rank" -> return rankOr9999999(data.frequencyAverageRank)
            "frequency-average-occurrence" -> return occurrenceOrZero(data.frequencyAverageOccurrence)
            "pitch-accents" -> return pitchList(data, "text")
            "pitch-accent-graphs" -> return pitchList(data, "graph")
            "pitch-accent-graphs-jj" -> return pitchList(data, "graph")
            "pitch-accent-positions" -> return pitchList(data, "position")
            "pitch-accent-categories" -> return pitchCategories(data)
            // Phase 2/3 media markers: known but empty for now (NOT errors).
            "audio", "screenshot", "clipboard-image", "clipboard-text",
            "popup-selection-text" -> return ""
        }

        // Dynamic per-dictionary markers.
        for (prefix in listOf(
            "single-glossary-",
            "single-glossary-brief-",
            "single-glossary-no-dictionary-",
            "single-glossary-plain-",
            "single-frequency-number-",
            "single-frequency-"
        )) {
            if (marker.startsWith(prefix)) {
                val key = marker.substring(prefix.length)
                return when {
                    prefix.startsWith("single-glossary") -> data.singleGlossary[key] ?: ""
                    else -> data.singleFrequencies[key]?.let { escape(it) } ?: ""
                }
            }
        }
        return null
    }

    private fun pitchList(data: TermNoteData, format: String): String {
        if (data.pitches.isEmpty()) return ""
        val items = data.pitches.map { pitch ->
            val readings = if (pitch.positions.size > 1) "<ol>" +
                pitch.positions.joinToString("") { pos -> "<li>${pitchItem(pitch.reading, pos, format)}</li>" } +
                "</ol>" else pitchItem(pitch.reading, pitch.positions.firstOrNull() ?: 0, format)
            "<li>$readings</li>"
        }
        return if (data.pitches.size > 1 || data.pitches.any { it.positions.size > 1 }) {
            "<ol>${items.joinToString("")}</ol>"
        } else {
            items.joinToString("")
                .removePrefix("<li>").removeSuffix("</li>")
        }
    }

    private fun pitchItem(reading: String, position: Int, format: String): String = when (format) {
        "position" -> "[${position}] $reading".let { escape(it) }
        "graph" -> "${pitchText(reading, position)} ${pitchSvg(reading, position)}"
        else -> pitchText(reading, position)
    }

    private fun pitchText(reading: String, position: Int): String {
        val morae = JapaneseText.getKanaMorae(reading)
        val sb = StringBuilder()
        morae.forEachIndexed { i, mora ->
            val high = JapaneseText.isMoraPitchHigh(i, position)
            sb.append("<span class=\"pronunciation-mora\" data-pitch=\"")
                .append(if (high) "high" else "low").append("\">")
                .append("<span class=\"pronunciation-mora-line\"></span>")
                .append(escape(mora)).append("</span>")
        }
        return sb.toString()
    }

    private fun pitchSvg(reading: String, position: Int): String {
        // Minimal inline SVG graph (dots + line), mirroring Yomitan's graph shape.
        val morae = JapaneseText.getKanaMorae(reading)
        if (morae.isEmpty()) return ""
        val w = 20 * (morae.size + 1)
        val sb = StringBuilder()
        sb.append("<svg class=\"pronunciation-graph\" width=\"").append(w).append("\" height=\"30\">")
        var prevX = 10
        var prevY = if (JapaneseText.isMoraPitchHigh(0, position)) 8 else 22
        morae.forEachIndexed { i, _ ->
            val x = 10 + 20 * (i + 1)
            val y = if (JapaneseText.isMoraPitchHigh(i, position)) 8 else 22
            sb.append("<line x1=\"").append(prevX).append("\" y1=\"").append(prevY)
                .append("\" x2=\"").append(x).append("\" y2=\"").append(y)
                .append("\" stroke=\"currentColor\"/>")
            sb.append("<circle cx=\"").append(x).append("\" cy=\"").append(y)
                .append("\" r=\"3\" fill=\"currentColor\"/>")
            prevX = x
            prevY = y
        }
        sb.append("</svg>")
        return sb.toString()
    }

    private fun pitchCategories(data: TermNoteData): String {
        val names = data.pitches.flatMap { pitch ->
            pitch.positions.map { pos ->
                when (pos) {
                    0 -> "heiban"
                    1 -> "atamadaka"
                    pitch.reading.length -> "odaka"
                    else -> "nakadaka"
                }
            }
        }.distinct()
        return escape(names.joinToString(","))
    }

    private fun rankOr9999999(rank: Long): String =
        if (rank < 0) "9999999" else rank.toString()

    private fun occurrenceOrZero(occurrence: Long): String =
        if (occurrence < 0) "0" else occurrence.toString()

    private fun stripDictPrefix(plainHtml: String): String {
        // glossaryPlainHtml prefixes each dict block with "(Dict)<br>"; the
        // -no-dictionary variant drops those header lines.
        return Regex("\\([^<>]*\\)<br>").replace(plainHtml, "")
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

    private fun escapeAttr(s: String): String = escape(s)

    private fun escapeMultiline(s: String): String =
        escape(s).replace("\n", "<br>")
}
