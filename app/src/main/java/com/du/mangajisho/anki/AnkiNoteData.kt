package com.du.mangajisho.anki

import com.du.mangajisho.dictionary.GlossaryHtmlRenderer
import com.du.mangajisho.dictionary.JapaneseText
import de.manhhao.hoshi.LookupResult
import org.json.JSONArray
import org.json.JSONObject

/**
 * Term `NoteData` — port of `anki-note-data-creator.js` for `definition.type=term`.
 * Group/merge output modes are deferred (always per-entry term data in Phase 1).
 *
 * Caveats (documented, see plan.md):
 * - hoshidicts exposes no `wordClasses`, so `partOfSpeech` is approximated from
 *   `rules` + definition/term tag names.
 * - `cloze` has no real sentence parsing yet: [prefix] is empty and [body]/[bodyKana]
 *   are the context sentence (or the full query); [suffix] is empty.
 * - `url`/`documentTitle` map to the lookup context (no browser URL on Android).
 */
data class TermNoteData(
    val expression: String,
    val reading: String,
    val furiganaHtml: String,
    val furiganaPlain: String,
    val dictionary: String,
    val dictionaryAlias: String,
    val glossaryHtml: String,
    val glossaryBriefHtml: String,
    val glossaryNoDictionaryHtml: String,
    val glossaryPlainHtml: String,
    val glossaryFirstHtml: String,
    val glossaryFirstBriefHtml: String,
    val glossaryFirstNoDictionaryHtml: String,
    val singleGlossary: Map<String, String>,
    val frequenciesHtml: String,
    val frequencyNumbers: List<String>,
    val singleFrequencies: Map<String, String>,
    val frequencyHarmonicRank: Long,
    val frequencyHarmonicOccurrence: Long,
    val frequencyAverageRank: Long,
    val frequencyAverageOccurrence: Long,
    val pitches: List<AnkiPitch>,
    val tags: String,
    val partOfSpeech: String,
    val conjugation: String,
    val clozePrefix: String,
    val clozeBody: String,
    val clozeBodyKana: String,
    val clozeSuffix: String,
    val sentence: String,
    val searchQuery: String,
    val documentTitle: String,
    val url: String,
    val glossaryScopedStyles: String
)

data class AnkiPitch(
    val dictionary: String,
    val reading: String,
    val positions: List<Int>
)

data class DictionaryMediaRequirement(
    val dictName: String,
    val path: String
)

/**
 * Builds [TermNoteData] for one lookup result. Suspends only for structured
 * glossary HTML (image inlining via [mediaLoader]); everything else is pure.
 */
suspend fun buildTermNoteData(
    entry: LookupResult,
    context: AnkiNoteContext,
    dictionaryCss: Map<String, String> = emptyMap(),
    mediaLoader: suspend (dictName: String, path: String) -> ByteArray? = { _, _ -> null }
): TermNoteData {
    val term = entry.term
    val expression = term.expression.ifEmpty { entry.matched }
    val reading = term.reading

    val furiganaHtml = furiganaRuby(expression, reading)
    val furiganaPlain = if (reading.isNotEmpty() && reading != expression) {
        "$expression[$reading]"
    } else {
        expression
    }

    val glossaries = term.glossaries.toList()
    val firstDict = glossaries.firstOrNull()?.dictName ?: ""

    fun dictLabel(dictName: String): String = dictName

    // Per-definition `<i>(tags, dict)</i> gloss` rows.
    suspend fun glossaryRow(
        dictName: String,
        definitionTags: String,
        termTags: String,
        glossaryJson: String,
        brief: Boolean,
        noDictionaryTag: Boolean
    ): String {
        val sb = StringBuilder()
        if (!brief) {
            val names = (splitTags(definitionTags) + splitTags(termTags)).distinct()
            val prefix = buildList {
                addAll(names)
                if (!noDictionaryTag) add(dictLabel(dictName))
            }
            if (prefix.isNotEmpty()) {
                sb.append("<i>(").append(prefix.joinToString(", ") { escapeHtml(it) }).append(")</i> ")
            }
        }
        val items = GlossaryHtmlRenderer.parseItems(glossaryJson)
        if (items.size <= 1) {
            items.forEach { item ->
                sb.append(
                    GlossaryHtmlRenderer.renderGlossContent(dictName, item, mediaLoader) ?: ""
                )
            }
        } else {
            sb.append("<ul>")
            items.forEach { item ->
                sb.append("<li>")
                sb.append(
                    GlossaryHtmlRenderer.renderGlossContent(dictName, item, mediaLoader) ?: ""
                )
                sb.append("</li>")
            }
        }
        return sb.toString()
    }

    suspend fun fullGlossary(brief: Boolean, noDictionaryTag: Boolean): String {
        val sb = StringBuilder()
        sb.append("<div style=\"text-align: left;\" class=\"yomitan-glossary\">")
        glossaries.forEach { g ->
            sb.append(
                glossaryRow(g.dictName, g.definitionTags, g.termTags, g.glossary, brief, noDictionaryTag)
            )
        }
        sb.append("</div>")
        return sb.toString()
    }

    fun plainGlossary(): String {
        val sb = StringBuilder()
        glossaries.forEachIndexed { gi, g ->
            sb.append("(").append(dictLabel(g.dictName)).append(")<br>")
            val items = GlossaryHtmlRenderer.parseItems(g.glossary)
            items.forEachIndexed { ii, item ->
                sb.append(escapeHtml(plainText(item)))
                if (ii < items.size - 1) sb.append("<br>")
            }
            if (gi < glossaries.size - 1) sb.append("<br>")
        }
        return sb.toString()
    }

    suspend fun firstGlossary(brief: Boolean, noDictionaryTag: Boolean): String {
        val g = glossaries.firstOrNull() ?: return ""
        val sb = StringBuilder()
        sb.append("<div style=\"text-align: left;\" class=\"yomitan-glossary\">")
        sb.append(glossaryRow(g.dictName, g.definitionTags, g.termTags, g.glossary, brief, noDictionaryTag))
        sb.append("</div>")
        return sb.toString()
    }

    val glossaryHtml = fullGlossary(brief = false, noDictionaryTag = false)
    val glossaryBriefHtml = fullGlossary(brief = true, noDictionaryTag = false)
    val glossaryNoDictionaryHtml = fullGlossary(brief = false, noDictionaryTag = true)
    val glossaryPlainHtml = plainGlossary()
    val glossaryFirstHtml = firstGlossary(brief = false, noDictionaryTag = false)
    val glossaryFirstBriefHtml = firstGlossary(brief = true, noDictionaryTag = false)
    val glossaryFirstNoDictionaryHtml = firstGlossary(brief = false, noDictionaryTag = true)

    val singleGlossary = LinkedHashMap<String, String>()
    glossaries.groupBy { it.dictName }.forEach { (dictName, entries) ->
        val sb = StringBuilder()
        sb.append("<div style=\"text-align: left;\" class=\"yomitan-glossary\">")
        entries.forEach { g ->
            sb.append(glossaryRow(g.dictName, g.definitionTags, g.termTags, g.glossary, false, false))
        }
        sb.append("</div>")
        singleGlossary[kebab(dictName)] = sb.toString()
    }

    // Frequencies.
    data class FreqRow(val dict: String, val expression: String, val reading: String, val display: String)
    val freqRows = term.frequencies.flatMap { fe ->
        fe.frequencies.map { f ->
            FreqRow(fe.dictName, expression, reading, f.displayValue.ifBlank { f.value.toString() })
        }
    }
    val frequenciesHtml = if (freqRows.isEmpty()) {
        ""
    } else {
        buildString {
            append("<ul style=\"text-align: left;\">")
            freqRows.forEach { row ->
                append("<li>")
                if (expression != reading) {
                    append("(").append(furiganaRuby(row.expression, row.reading)).append(") ")
                }
                append(escapeHtml(dictLabel(row.dict))).append(": ").append(escapeHtml(row.display))
                append("</li>")
            }
            append("</ul>")
        }
    }
    val frequencyNumbers = freqRows.map { it.display }
    val singleFrequencies = LinkedHashMap<String, String>()
    term.frequencies.forEach { fe ->
        singleFrequencies[kebab(fe.dictName)] = fe.frequencies.joinToString(", ") {
            it.displayValue.ifBlank { it.value.toString() }
        }
    }
    val ranks = term.frequencies.flatMap { fe -> fe.frequencies.map { it.value } }.filter { it > 0 }
    val harmonicRank = if (ranks.isEmpty()) -1L else {
        val n = ranks.size.toDouble()
        // Round (don't truncate): float division of e.g. 1/(1/123) is 122.99…
        kotlin.math.round(n / ranks.sumOf { 1.0 / it }).toLong()
    }
    val averageRank = if (ranks.isEmpty()) -1L else {
        kotlin.math.round(ranks.sum().toDouble() / ranks.size).toLong()
    }

    val pitches = term.pitches.map { p ->
        AnkiPitch(p.dictName, p.reading, p.pitchPositions.toList())
    }

    val tagNames = glossaries.flatMap { g ->
        splitTags(g.definitionTags) + splitTags(g.termTags)
    }.distinct()
    val tags = tagNames.joinToString(", ")
    val partOfSpeech = approximatePos(term.rules, tagNames)
    val conjugation = entry.process.filter { it.isNotBlank() }.joinToString(" \u00ab ") {
        escapeHtml(it)
    }

    val sentence = context.sentence.ifBlank { context.fullQuery }
    val scopedStyles = glossaries.map { it.dictName }.distinct().mapNotNull { dictionaryCss[it] }
        .filter { it.isNotBlank() }
        .joinToString("\n")

    return TermNoteData(
        expression = expression,
        reading = reading,
        furiganaHtml = furiganaHtml,
        furiganaPlain = furiganaPlain,
        dictionary = firstDict,
        dictionaryAlias = firstDict,
        glossaryHtml = glossaryHtml,
        glossaryBriefHtml = glossaryBriefHtml,
        glossaryNoDictionaryHtml = glossaryNoDictionaryHtml,
        glossaryPlainHtml = glossaryPlainHtml,
        glossaryFirstHtml = glossaryFirstHtml,
        glossaryFirstBriefHtml = glossaryFirstBriefHtml,
        glossaryFirstNoDictionaryHtml = glossaryFirstNoDictionaryHtml,
        singleGlossary = singleGlossary,
        frequenciesHtml = frequenciesHtml,
        frequencyNumbers = frequencyNumbers,
        singleFrequencies = singleFrequencies,
        frequencyHarmonicRank = harmonicRank,
        frequencyHarmonicOccurrence = harmonicRank,
        frequencyAverageRank = averageRank,
        frequencyAverageOccurrence = averageRank,
        pitches = pitches,
        tags = tags,
        partOfSpeech = partOfSpeech,
        conjugation = conjugation,
        clozePrefix = "",
        clozeBody = sentence,
        clozeBodyKana = sentence,
        clozeSuffix = "",
        sentence = sentence,
        searchQuery = context.fullQuery,
        documentTitle = context.documentTitle,
        url = context.url,
        glossaryScopedStyles = scopedStyles
    )
}

/** Collects image media referenced by a result's glossaries (two-pass Phase 1/2 split). */
fun collectDictionaryMedia(entry: LookupResult): List<DictionaryMediaRequirement> {
    val out = mutableListOf<DictionaryMediaRequirement>()
    entry.term.glossaries.forEach { g ->
        GlossaryHtmlRenderer.parseItems(g.glossary).forEach { item ->
            collectMediaPaths(item).forEach { path ->
                out.add(DictionaryMediaRequirement(g.dictName, path))
            }
        }
    }
    return out.distinct()
}

private fun collectMediaPaths(item: Any?): List<String> {
    val out = mutableListOf<String>()
    when (item) {
        is JSONObject -> {
            if (item.optString("type") == "image") {
                item.optString("path").takeIf { it.isNotEmpty() }?.let { out.add(it) }
            }
            if (item.has("tag") && item.optString("tag") == "img") {
                // Structured {tag:"img", path:...} shape.
                item.optString("path").takeIf { it.isNotEmpty() }?.let { out.add(it) }
            }
            val content = if (item.has("tag")) item.opt("content") else item.opt("content")
            out.addAll(collectMediaPaths(content))
        }
        is JSONArray -> {
            for (i in 0 until item.length()) out.addAll(collectMediaPaths(item.opt(i)))
        }
    }
    return out
}

private fun furiganaRuby(expression: String, reading: String): String {
    if (reading.isEmpty() || reading == expression) return escapeHtml(expression)
    val sb = StringBuilder()
    JapaneseText.distributeFurigana(expression, reading).forEach { seg ->
        if (seg.reading.isEmpty()) {
            sb.append(escapeHtml(seg.text))
        } else {
            sb.append("<ruby>").append(escapeHtml(seg.text))
                .append("<rt>").append(escapeHtml(seg.reading)).append("</rt></ruby>")
        }
    }
    return sb.toString()
}

private fun plainText(item: Any?): String = when (item) {
    null -> ""
    is String -> item
    is JSONObject -> {
        if (item.has("tag")) {
            plainText(item.opt("content"))
        } else {
            when (item.optString("type")) {
                "text" -> item.optString("content", "")
                "image" -> item.optString("description", "")
                else -> plainText(item.opt("content"))
            }
        }
    }
    is JSONArray -> (0 until item.length()).joinToString("") { plainText(item.opt(it)) }
    else -> ""
}

/**
 * POS approximation: hoshidicts has no `wordClasses`, so map Yomitan tag/rule
 * shorthands to pretty names (v1/v5/vk/vs/vz/adj-i/n); unknown -> "Unknown".
 */
internal fun approximatePos(rules: String, tagNames: List<String>): String {
    val tokens = (splitTags(rules) + tagNames.flatMap { splitTags(it) }).distinct()
    val pretty = mapOf(
        "v1" to "Ichidan verb",
        "v5" to "Godan verb",
        "vk" to "Kuru verb",
        "vs" to "Suru verb",
        "vz" to "Zuru verb",
        "adj-i" to "I-adjective",
        "n" to "Noun"
    )
    val found = tokens.mapNotNull { pretty[it] }.distinct()
    return if (found.isEmpty()) "Unknown" else found.joinToString(", ")
}

internal fun splitTags(tags: String): List<String> =
    tags.split(' ').map { it.trim() }.filter { it.isNotEmpty() }

/** Kebab-case for dynamic `single-*` markers (mirrors Yomitan's template util). */
internal fun kebab(name: String): String {
    val sb = StringBuilder()
    var needDash = false
    for (c in name.lowercase()) {
        if (c in 'a'..'z' || c in '0'..'9') {
            if (needDash && sb.isNotEmpty()) sb.append('-')
            sb.append(c)
            needDash = false
        } else if (c == ' ' || c == '_' || c == '-' || c == ':' || c == '/') {
            needDash = true
        }
    }
    return sb.toString()
}

private fun escapeHtml(s: String): String = buildString {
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
