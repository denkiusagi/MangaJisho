package app.mangajisho.anki.template

import app.mangajisho.anki.AnkiNoteContext
import app.mangajisho.dictionary.DictionaryTagInfo
import app.mangajisho.dictionary.GlossaryHtmlRenderer
import app.mangajisho.dictionary.JapaneseText
import de.manhhao.hoshi.LookupResult
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

/**
 * Builds the Yomitan-shaped template context (`NoteData`) for one lookup
 * entry — a port of `anki-note-data-creator.js` for `definition.type=term`
 * (split mode; group/merge deferred like the rest of Phase 1).
 *
 * Everything is plain Kotlin maps/lists/strings/numbers/booleans so the
 * Handlebars engine resolves it natively. Raw glossary items stay raw
 * (strings or deep-converted maps); `formatGlossary` renders them.
 *
 * Documented deviations from Yomitan (hoshidicts exposes less data):
 * - one entry merges all dictionary sections (Yomitan entries are usually
 *   per-dictionary); `dictionary` = first section's dict, media resolution
 *   falls back across section dicts;
 * - `wordClasses` is empty (POS approximated nowhere here — the
 *   `part-of-speech` partial prints "Unknown", same as before);
 * - nasal/devoice pitch positions are empty (hoshidicts has no source);
 * - `termFrequency` comes from tag-bank scores (popular/rare/normal);
 * - harmonic/average use `Math.floor` exactly like Yomitan (so e.g. a single
 *   rank of 123 yields 122 — quirk-for-quirk parity);
 * - cloze offset = first index of the matched text; bodyKana uses plain
 *   furigana distribution (not the inflected variant).
 * - sentence furigana (`media.textFurigana`, behind `{sentence-furigana}`) is
 *   segmented with hoshidicts prefix lookups via [SentenceFuriganaResolver]
 *   (a port of Yomitan's scanning-parser + `createFuriganaHtml/Plain`); null
 *   resolver = empty list, so the markers fall back to the plain sentence.
 */
data class TemplateBuild(
    val root: Map<String, Any?>,
    val mediaBytes: Map<MediaKey, ByteArray>,
    val requirements: List<DictionaryMediaRequirement>,
    /** Per-dictionary raw sections (powers `single-*` marker restriction). */
    val dictSections: Map<String, TemplateDictSection>,
    /** Dictionary names carrying frequencies (powers `single-frequency-*`). */
    val freqDicts: Set<String>
)

data class TemplateDictSection(
    val dictName: String,
    val glossary: List<Any?>,
    val definitionTags: List<Map<String, Any?>>,
    val termTags: List<Map<String, Any?>>
)

data class MediaKey(val dictName: String, val path: String)

/** Dictionary image media referenced by an entry (for upload/embedding). */
data class DictionaryMediaRequirement(
    val dictName: String,
    val path: String
)

suspend fun buildTemplateData(
    entry: LookupResult,
    context: AnkiNoteContext,
    dictionaryCss: Map<String, String> = emptyMap(),
    tagResolver: (dictName: String, tagName: String) -> DictionaryTagInfo? = { _, _ -> null },
    mediaLoader: suspend (dictName: String, path: String) -> ByteArray? = { _, _ -> null },
    // Anki media filename for the `{audio}` marker (Yomitan's `media.audio`
    // `{value: audioFileName}`); null = no audio (marker renders empty).
    audioFileName: String? = null,
    // Same for the `{screenshot}` marker (Yomitan's `media.screenshot`).
    screenshotFileName: String? = null,
    // Segments the cloze sentence for `{sentence-furigana}` (Yomitan's
    // `_getTextFurigana` path); null = no furigana (markers fall back to the
    // plain sentence, the pre-fix behavior).
    furiganaResolver: SentenceFuriganaResolver? = null
): TemplateBuild {
    val term = entry.term
    val matched = removeJapaneseIntercharacterWhitespace(entry.matched)
    val expression = removeJapaneseIntercharacterWhitespace(term.expression.ifEmpty { matched })
    val reading = removeJapaneseIntercharacterWhitespace(term.reading)
    val sections = term.glossaries.toList()
    val firstDict = sections.firstOrNull()?.dictName ?: ""

    // ---- Tags (merged across sections, order-preserving, de-duplicated) ----
    val definitionTagNames = sections.flatMap { splitTags(it.definitionTags) }.distinct()
    val termTagNames = sections.flatMap { splitTags(it.termTags) }.distinct()
    fun tagInfo(name: String): DictionaryTagInfo? =
        sections.firstNotNullOfOrNull { tagResolver(it.dictName, name) }
    fun tagMap(name: String): Map<String, Any?> {
        val info = tagInfo(name)
        return mapOf(
            "name" to name,
            "category" to (info?.category ?: ""),
            "notes" to (info?.notes ?: ""),
            "order" to (info?.order ?: 0),
            "score" to (info?.score ?: 0),
            "dictionary" to "",
            "redundant" to false
        )
    }
    val definitionTags = definitionTagNames.map(::tagMap)
    val termTags = termTagNames.map(::tagMap)
    val termFrequency = run {
        val total = (definitionTagNames + termTagNames).distinct().sumOf { tagInfo(it)?.score ?: 0 }
        when {
            total > 0 -> "popular"
            total < 0 -> "rare"
            else -> "normal"
        }
    }

    // ---- Frequencies ----
    // Note: frequencies live on the term (not per glossary section); expand
    // every value of every frequency entry, in order.
    val frequencies = mutableListOf<Map<String, Any?>>()
    term.frequencies.forEach { fe ->
        fe.frequencies.forEach { f ->
            frequencies.add(
                mapOf(
                    "index" to frequencies.size,
                    "expressionIndex" to 0,
                    "dictionary" to fe.dictName,
                    "dictionaryAlias" to fe.dictName,
                    "dictionaryOrder" to mapOf("index" to 0),
                    "expression" to expression,
                    "reading" to reading,
                    "hasReading" to reading.isNotBlank(),
                    "frequency" to f.displayValue.ifBlank { f.value.toString() }
                )
            )
        }
    }
    // First value per dictionary, displayValue leading-digits rule (exact port).
    val frequencyNumbers = mutableListOf<Map<String, Any?>>()
    val seenFreqDicts = HashSet<String>()
    term.frequencies.forEach { fe ->
        if (!seenFreqDicts.add(fe.dictName)) return@forEach
        val f = fe.frequencies.firstOrNull() ?: return@forEach
        val parsed = Regex("^\\d+").find(f.displayValue)?.value?.toIntOrNull()
        val number = when {
            parsed != null && parsed > 0 -> parsed
            f.value > 0 -> f.value
            else -> return@forEach
        }
        frequencyNumbers.add(mapOf("dictionary" to fe.dictName, "frequency" to number))
    }
    val rankValues = frequencyNumbers.mapNotNull { (it["frequency"] as? Number)?.toInt() }
    fun harmonic(): Long {
        if (rankValues.isEmpty()) return -1L
        var total = 0.0
        rankValues.forEach { total += 1.0 / it }
        return kotlin.math.floor(rankValues.size / total).toLong()
    }
    fun average(): Long {
        if (rankValues.isEmpty()) return -1L
        return kotlin.math.floor(rankValues.sum().toDouble() / rankValues.size).toLong()
    }
    val harmonicRank = harmonic()
    val averageRank = average()

    // ---- Pitches (grouped by dictionary, Yomitan getPitches shape) ----
    val pitchGroups = term.pitches.groupBy { it.dictName }.map { (dictName, entries) ->
        mapOf(
            "dictionary" to dictName,
            "pitches" to entries.flatMap { p ->
                p.pitchPositions.map { pos ->
                    mapOf(
                        "expressions" to listOf(expression),
                        "reading" to p.reading,
                        "positions" to pos,
                        "nasalPositions" to emptyList<Int>(),
                        "devoicePositions" to emptyList<Int>(),
                        "tags" to emptyList<Any?>(),
                        "exclusiveExpressions" to emptyList<String>(),
                        "exclusiveReadings" to emptyList<String>()
                    )
                }
            }
        )
    }
    val pitchCount = term.pitches.sumOf { it.pitchPositions.size }

    // ---- Glossary (raw items) ----
    val glossaryItems = mutableListOf<Any?>()
    val dictSections = LinkedHashMap<String, TemplateDictSection>()
    sections.forEach { section ->
        val items = GlossaryHtmlRenderer.parseItems(section.glossary).map { toTemplateValue(it) }
        glossaryItems.addAll(items)
        val sectionDefTags = splitTags(section.definitionTags).distinct().map(::tagMap)
        val sectionTermTags = splitTags(section.termTags).distinct().map(::tagMap)
        val existing = dictSections[section.dictName]
        if (existing == null) {
            dictSections[section.dictName] = TemplateDictSection(
                section.dictName, items, sectionDefTags, sectionTermTags
            )
        } else {
            dictSections[section.dictName] = existing.copy(
                glossary = existing.glossary + items,
                definitionTags = (existing.definitionTags + sectionDefTags).distinctBy {
                    it["name"]
                },
                termTags = (existing.termTags + sectionTermTags).distinctBy { it["name"] }
            )
        }
    }

// ---- Cloze ----
    val fullQuery = removeJapaneseIntercharacterWhitespace(context.fullQuery)
    val sentence = removeJapaneseIntercharacterWhitespace(
        context.sentence.ifBlank { fullQuery }
    )
    // Never derived from `sentence`: the readings the OCR recovered are carried
    // separately so `{sentence}` stays plain and a template opts in to the
    // annotated form through `{sentenceWithFurigana}`.
    val sentenceWithFurigana = removeJapaneseIntercharacterWhitespace(
        context.sentenceWithFurigana.ifBlank { sentence }
    )
    val offset = sentence.indexOf(matched).takeIf { it >= 0 } ?: 0
    val end = (offset + matched.length).coerceAtMost(sentence.length)
    val body = sentence.substring(offset, end)
    val bodyKana = JapaneseText.distributeFurigana(expression, reading).let { segments ->
        // Approximation of getCloze's inflected distribution (documented).
        segments.joinToString("") { if (it.reading.isNotEmpty()) it.reading else it.text }
    }
    val cloze = mapOf(
        "sentence" to sentence,
        "prefix" to sentence.substring(0, offset),
        "body" to body,
        "bodyKana" to bodyKana,
        "suffix" to sentence.substring(end)
    )

    // ---- Expressions ----
    val furiganaSegments = JapaneseText.distributeFurigana(expression, reading).map {
        mapOf("text" to it.text, "furigana" to it.reading)
    }
    val expressions = listOf(
        mapOf(
            "sourceTerm" to entry.deinflected,
            "expression" to expression,
            "reading" to reading,
            "termTags" to termTags,
            "frequencies" to frequencies,
            "pitches" to term.pitches.map { p ->
                mapOf(
                    "index" to 0,
                    "expressionIndex" to 0,
                    "dictionary" to p.dictName,
                    "dictionaryAlias" to p.dictName,
                    "dictionaryOrder" to mapOf("index" to 0),
                    "expression" to expression,
                    "reading" to p.reading,
                    "pitches" to listOf(
                        mapOf("positions" to p.pitchPositions.toList(), "tags" to emptyList<Any?>())
                    )
                )
            },
            "furiganaSegments" to furiganaSegments,
            "termFrequency" to termFrequency,
            "wordClasses" to emptyList<String>()
        )
    )

    // ---- Inflections ----
    val inflectionCandidates = if (entry.process.any { it.isNotBlank() }) {
        listOf(
            mapOf(
                "inflectionRules" to entry.process.filter { it.isNotBlank() }.map { mapOf("name" to it) }
            )
        )
    } else {
        emptyList()
    }

    // Dictionary CSS is untrusted (it ships inside the .zip), and a card template
    // that places this inside a <style> block would otherwise let it close the
    // element and run script — on AnkiDroid, Anki desktop and AnkiWeb, i.e.
    // after the card has synced off the device. Sanitised for the same reason as
    // the in-app result page; see GlossaryHtmlRenderer.sanitizeDictionaryCss.
    val scopedStyles = sections.map { it.dictName }.distinct().mapNotNull { dictionaryCss[it] }
        .filter { it.isNotBlank() }
        .map(GlossaryHtmlRenderer::sanitizeDictionaryCss)
        .joinToString("\n")

    val definition: Map<String, Any?> = mapOf(
        "type" to "term",
        "expression" to expression,
        "reading" to reading,
        "expressions" to expressions,
        "glossary" to glossaryItems,
        "definitionTags" to definitionTags,
        "termTags" to termTags,
        "dictionary" to firstDict,
        "dictionaryAlias" to firstDict,
        "frequencies" to frequencies,
        "frequencyNumbers" to frequencyNumbers,
        "frequencyHarmonicRank" to harmonicRank,
        "frequencyHarmonicOccurrence" to harmonicRank,
        "frequencyAverageRank" to averageRank,
        "frequencyAverageOccurrence" to averageRank,
        "pitches" to emptyList<Any?>(),
        "phoneticTranscriptions" to emptyList<Any?>(),
        "inflectionRuleChainCandidates" to inflectionCandidates,
        "score" to term.score,
        "source" to matched,
        "rawSource" to fullQuery,
        "sourceTerm" to entry.deinflected,
        "url" to context.url,
        "cloze" to cloze,
        "furiganaSegments" to furiganaSegments,
        "glossaryScopedStyles" to scopedStyles
    )

    // ---- Sentence furigana (Yomitan's `_getTextFurigana` path) ----
    val textFurigana = if (furiganaResolver != null) {
        buildSentenceFuriganaEntries(sentence, expression.ifEmpty { matched }, reading, furiganaResolver)
    } else {
        emptyList()
    }

    // ---- Dictionary media (pre-resolved; helpers stay synchronous) ----
    val requirements = collectTemplateMedia(entry)
    val mediaBytes = LinkedHashMap<MediaKey, ByteArray>()
    val dictionaryMedia = LinkedHashMap<String, MutableMap<String, Map<String, String>>>()
    requirements.forEach { req ->
        val bytes = try {
            mediaLoader(req.dictName, req.path)
        } catch (_: Exception) {
            null
        } ?: return@forEach
        mediaBytes[MediaKey(req.dictName, req.path)] = bytes
        val dataUri = "data:${mimeFor(req.path)};base64,${AnkiTemplateHtml.base64Encode(bytes)}"
        dictionaryMedia.getOrPut(req.dictName) { LinkedHashMap() }[req.path] = mapOf("value" to dataUri)
    }

    val root: Map<String, Any?> = mapOf(
        "marker" to "",
        "definition" to definition,
        "glossaryLayoutMode" to "default",
        "compactTags" to false,
        "group" to false,
        "merge" to false,
        "compactGlossaries" to false,
        "uniqueExpressions" to listOf(expression),
        "uniqueReadings" to listOf(reading),
        "pitches" to pitchGroups,
        "pitchCount" to pitchCount,
        "phoneticTranscriptions" to emptyList<Any?>(),
        // App-specific pair (not a Yomitan variable): the same sentence in its
        // bare and its OCR-annotated form, so a card format can show readings
        // without them leaking into `{sentence}`.
        "sentence" to sentence,
        "sentenceWithFurigana" to sentenceWithFurigana,
        // App-specific (not a Yomitan variable): where this card came from —
        // the user's own answer, or the series/chapter read out of the app the
        // lookup came from when they did not give one. Resolved in the data
        // rather than in the `source` partial, because Yomitan's own default
        // template already defines that partial and a pasted copy wins over the
        // app's; see AnkiNoteContext.resolvedSource.
        "source" to context.resolvedSource,
        // App-specific: the series/chapter/page read out of the app the lookup
        // came from (accessibility node tree, no OCR). Kept as separate
        // variables rather than one pre-joined string so a card format can lay
        // them out however it likes — e.g. one `{source}` field holding
        // `{{mangaTitle}} Ch.{{chapterNumber}} p.{{page}}`.
        "mangaTitle" to context.mangaTitle,
        "chapterNumber" to context.chapterNumber,
        "chapterName" to context.chapterName,
        "page" to context.page,
        "pageCount" to context.pageCount,
        "readerApp" to context.readerApp,
        // App-specific: the whole OCR'd text block (balloon) the lookup came
        // from, of which `sentence` is one sentence when the popup works in
        // sentence units. Reached as `{ocr-text}` via its own partial.
        "ocrText" to removeJapaneseIntercharacterWhitespace(
            context.ocrText.ifBlank { sentence }
        ),
        "context" to mapOf(
            "query" to fullQuery,
            "fullQuery" to fullQuery,
            "sentence" to sentence,
            "sentenceWithFurigana" to sentenceWithFurigana,
            // Raw: what the user actually typed, unlike the resolved top-level
            // `source`. A template can tell the two apart.
            "source" to context.source,
            "mangaTitle" to context.mangaTitle,
            "chapterNumber" to context.chapterNumber,
            "chapterName" to context.chapterName,
            "page" to context.page,
            "pageCount" to context.pageCount,
            "readerApp" to context.readerApp,
            "document" to mapOf("title" to context.documentTitle)
        ),
        "media" to mapOf(
            "audio" to (audioFileName?.let { mapOf("value" to it) }),
            "screenshot" to (screenshotFileName?.let { mapOf("value" to it) }),
            "clipboardImage" to null,
            "clipboardText" to null,
            "popupSelectionText" to null,
            "textFurigana" to textFurigana,
            "dictionaryMedia" to dictionaryMedia
        )
    )
    return TemplateBuild(root, mediaBytes, requirements, dictSections, term.frequencies.map { it.dictName }.toSet())
}

/** Image media referenced by an entry's glossaries (unchanged semantics). */
fun collectTemplateMedia(entry: LookupResult): List<DictionaryMediaRequirement> {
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
            if (item.optString("type") == "image" || item.optString("tag") == "img") {
                item.optString("path").takeIf { it.isNotEmpty() }?.let { out.add(it) }
            }
            val content = item.opt("content")
            out.addAll(collectMediaPaths(content))
        }
        is JSONArray -> {
            for (i in 0 until item.length()) out.addAll(collectMediaPaths(item.opt(i)))
        }
    }
    return out
}

/** Deep-converts org.json trees to plain Kotlin (engine resolves Maps natively). */
internal fun toTemplateValue(value: Any?): Any? = when (value) {
    null, is String, is Number, is Boolean -> value
    is JSONObject -> {
        val map = LinkedHashMap<String, Any?>()
        val keys = value.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            map[k] = toTemplateValue(value.opt(k))
        }
        map
    }
    is JSONArray -> (0 until value.length()).map { toTemplateValue(value.opt(it)) }
    else -> value.toString()
}

/**
 * Kebab-case for dynamic markers — exact port of Yomitan's `getKebabCase`
 * (spaces/underscores/ideographic spaces become dashes, non-letters/numbers
 * stripped, dashes collapsed/trimmed, lowercased; CJK letters survive).
 */
internal fun getKebabCase(name: String): String {
    var result = name.replace(Regex("[\\s_\u3000]"), "-")
    result = result.replace(Regex("[^\\p{L}\\p{N}-]"), "")
    result = result.replace(Regex("--+"), "-")
    result = result.replace(Regex("^-|-$"), "")
    return result.lowercase()
}

internal fun splitTags(tags: String): List<String> =
    tags.split(' ').map { it.trim() }.filter { it.isNotEmpty() }

internal fun mimeFor(path: String): String {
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
