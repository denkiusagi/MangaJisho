package com.du.mangajisho

import com.du.mangajisho.anki.AnkiButtonRenderer
import com.du.mangajisho.anki.AnkiDuplicateChecker
import com.du.mangajisho.anki.AnkiFieldRenderer
import com.du.mangajisho.anki.AnkiNote
import com.du.mangajisho.anki.AnkiNoteBuilder
import com.du.mangajisho.anki.AnkiNoteContext
import com.du.mangajisho.anki.AnkiPitch
import com.du.mangajisho.anki.ButtonMode
import com.du.mangajisho.anki.DuplicateBehavior
import com.du.mangajisho.anki.DuplicateScope
import com.du.mangajisho.anki.OverwriteMode
import com.du.mangajisho.anki.TermNoteData
import com.du.mangajisho.anki.backend.AnkiConnectBackend
import com.du.mangajisho.anki.backend.AnkiException
import com.du.mangajisho.anki.backend.buildDuplicateQuery
import com.du.mangajisho.anki.backend.escapeQuery
import com.du.mangajisho.anki.backend.getRootDeckName
import com.du.mangajisho.anki.buildTermNoteData
import de.manhhao.hoshi.Frequency
import de.manhhao.hoshi.FrequencyEntry
import de.manhhao.hoshi.GlossaryEntry
import de.manhhao.hoshi.LookupResult
import de.manhhao.hoshi.PitchEntry
import de.manhhao.hoshi.TermResult
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AnkiPhase1Test {

    private fun noteData(): TermNoteData = TermNoteData(
        expression = "食べる",
        reading = "たべる",
        furiganaHtml = "<ruby>食<rt>た</rt></ruby>べる",
        furiganaPlain = "食べる[たべる]",
        dictionary = "Jitendex",
        dictionaryAlias = "Jitendex",
        glossaryHtml = "<div>to eat</div>",
        glossaryBriefHtml = "<div>to eat</div>",
        glossaryNoDictionaryHtml = "<div>to eat</div>",
        glossaryPlainHtml = "(Jitendex)<br>to eat",
        glossaryFirstHtml = "<div>to eat</div>",
        glossaryFirstBriefHtml = "<div>to eat</div>",
        glossaryFirstNoDictionaryHtml = "<div>to eat</div>",
        singleGlossary = mapOf("jitendex" to "<div>to eat</div>"),
        frequenciesHtml = "<ul><li>JPDB: 123</li></ul>",
        frequencyNumbers = listOf("123"),
        singleFrequencies = mapOf("jpdb" to "123"),
        frequencyHarmonicRank = 123,
        frequencyHarmonicOccurrence = 123,
        frequencyAverageRank = 123,
        frequencyAverageOccurrence = 123,
        pitches = listOf(AnkiPitch("NHK", "たべる", listOf(2))),
        tags = "v1",
        partOfSpeech = "Ichidan verb",
        conjugation = "past",
        clozePrefix = "",
        clozeBody = "ご飯を食べる",
        clozeBodyKana = "ご飯を食べる",
        clozeSuffix = "",
        sentence = "ご飯を食べる",
        searchQuery = "ご飯を食べる",
        documentTitle = "MangaJisho",
        url = "",
        glossaryScopedStyles = ""
    )

    private fun render(template: String): Pair<String, List<String>> {
        val errors = mutableListOf<String>()
        return AnkiFieldRenderer.render(template, noteData(), errors) to errors
    }

    // ---- Marker substitution ----

    @Test
    fun coreMarkersRender() {
        assertEquals("食べる", render("{expression}").first)
        assertEquals("たべる", render("{reading}").first)
        assertEquals("<ruby>食<rt>た</rt></ruby>べる", render("{furigana}").first)
        assertEquals("Jitendex", render("{dictionary}").first)
        assertEquals("Jitendex", render("{dictionary-alias}").first)
        assertEquals("<div>to eat</div>", render("{glossary}").first)
        assertEquals("(Jitendex)<br>to eat", render("{glossary-plain}").first)
        assertEquals("to eat", render("{glossary-plain-no-dictionary}").first)
        assertEquals("<div>to eat</div>", render("{glossary-first}").first)
        assertEquals("v1", render("{tags}").first)
        assertEquals("Ichidan verb", render("{part-of-speech}").first)
        assertEquals("past", render("{conjugation}").first)
        assertEquals("ご飯を食べる", render("{sentence}").first)
        assertEquals("ご飯を食べる", render("{cloze-body}").first)
        assertEquals("ご飯を食べる", render("{search-query}").first)
        assertEquals("MangaJisho", render("{document-title}").first)
        assertEquals("", render("{url}").first)
        assertEquals("<ul><li>JPDB: 123</li></ul>", render("{frequencies}").first)
        assertEquals("123", render("{frequency-harmonic-rank}").first)
        assertEquals("123", render("{frequency-average-occurrence}").first)
    }

    @Test
    fun unknownMarkerBecomesRenderError() {
        val (out, errors) = render("a {nope} b")
        assertEquals("a {nope-render-error} b", out)
        assertEquals(listOf("nope"), errors)
    }

    @Test
    fun phase2MediaMarkersRenderEmptyWithoutError() {
        listOf("audio", "screenshot", "clipboard-image", "clipboard-text", "popup-selection-text")
            .forEach { marker ->
                val (out, errors) = render("{$marker}")
                assertEquals("", out)
                assertTrue(errors.isEmpty())
            }
    }

    @Test
    fun dynamicSingleDictionaryMarkers() {
        assertEquals("<div>to eat</div>", render("{single-glossary-jitendex}").first)
        assertEquals("", render("{single-glossary-unknown-dict}").first)
        assertEquals("123", render("{single-frequency-jpdb}").first)
        assertEquals("123", render("{single-frequency-number-jpdb}").first)
    }

    @Test
    fun missingFrequencyRankUsesYomitanSentinels() {
        val data = noteData().copy(
            frequencyHarmonicRank = -1,
            frequencyHarmonicOccurrence = -1,
            frequencyAverageRank = -1,
            frequencyAverageOccurrence = -1
        )
        val errors = mutableListOf<String>()
        assertEquals("9999999", AnkiFieldRenderer.render("{frequency-harmonic-rank}", data, errors))
        assertEquals("0", AnkiFieldRenderer.render("{frequency-harmonic-occurrence}", data, errors))
        assertEquals("9999999", AnkiFieldRenderer.render("{frequency-average-rank}", data, errors))
        assertEquals("0", AnkiFieldRenderer.render("{frequency-average-occurrence}", data, errors))
    }

    @Test
    fun pitchMarkersRender() {
        val (text, _) = render("{pitch-accents}")
        assertTrue(text.contains("たべる") || text.contains("pronunciation-mora"))
        val (positions, _) = render("{pitch-accent-positions}")
        assertTrue(positions.contains("[2]"))
        val (categories, _) = render("{pitch-accent-categories}")
        assertEquals("nakadaka", categories)
        val (graphs, _) = render("{pitch-accent-graphs}")
        assertTrue(graphs.contains("<svg"))
    }

    // ---- Overwrite merge modes ----

    @Test
    fun overwriteModes() {        val get = AnkiNoteBuilder::getOverwrittenField
        assertEquals("new", get("old", "new", OverwriteMode.OVERWRITE))
        assertEquals("old\nnew", get("old", "new", OverwriteMode.APPEND))
        assertEquals("new\nold", get("old", "new", OverwriteMode.PREPEND))
        assertEquals("old", get("old", "new", OverwriteMode.COALESCE))
        assertEquals("new", get("", "new", OverwriteMode.COALESCE))
        assertEquals("new", get("old", "new", OverwriteMode.COALESCE_NEW))
        assertEquals("old", get("old", "", OverwriteMode.COALESCE_NEW))
        assertEquals("old", get("old", "new", OverwriteMode.SKIP))
        assertEquals("new", get("", "new", OverwriteMode.APPEND))
    }

    // ---- Duplicate queries ----

    @Test
    fun duplicateQueryBuilding() {
        // Exact Yomitan `_getNoteQuery` shape: whole query quoted, field name
        // lowercased, `"deck:<name>"` prefix for deck scopes.
        assertEquals(
            "\"expression:食べる\"",
            buildDuplicateQuery("Expression", "食べる", null, "collection")
        )
        assertEquals(
            "\"deck:Japanese\" \"expression:食べる\"",
            buildDuplicateQuery("Expression", "食べる", "Japanese", "deck")
        )
        // Quotes are stripped like Yomitan's _escapeQuery.
        assertEquals("aabb", escapeQuery("aa\"bb\""))
        assertEquals("Japanese", getRootDeckName("Japanese::Manga"))
        assertEquals("Japanese", getRootDeckName("Japanese"))
    }

    @Test
    fun deckRootConversion() {
        val (scope, deck) = AnkiNoteBuilder.resolveDuplicateScope(
            DuplicateScope.DECK_ROOT, "Japanese::Manga"
        )
        assertEquals(DuplicateScope.DECK, scope)
        assertEquals("Japanese", deck)
    }

    @Test
    fun duplicateStateResolution() {
        val resolve = AnkiDuplicateChecker::resolveState
        assertEquals(ButtonMode.DISABLED, resolve(false, emptyList(), DuplicateBehavior.NEW))
        assertEquals(ButtonMode.ADD, resolve(true, emptyList(), DuplicateBehavior.NEW))
        assertEquals(ButtonMode.ADD_DUPLICATE, resolve(true, listOf(1), DuplicateBehavior.NEW))
        assertEquals(ButtonMode.OVERWRITE, resolve(true, listOf(1), DuplicateBehavior.OVERWRITE))
        assertEquals(ButtonMode.DISABLED, resolve(true, listOf(1), DuplicateBehavior.PREVENT))
    }

    @Test
    fun duplicateQueryForNoteUsesFirstField() {
        val note = AnkiNote(
            fields = mapOf("Expression" to "食べる", "Reading" to "たべる"),
            deckName = "Japanese",
            modelName = "Basic"
        )
        val query = AnkiDuplicateChecker.duplicateQueryFor(note, DuplicateScope.DECK)
        assertEquals("\"deck:Japanese\" \"expression:食べる\"", query)
        assertNull(
            AnkiDuplicateChecker.duplicateQueryFor(
                note.copy(fields = emptyMap()), DuplicateScope.COLLECTION
            )
        )
    }

    // ---- Note validity ----

    @Test
    fun noteValidity() {
        assertTrue(
            AnkiNoteBuilder.isNoteValid(
                AnkiNote(mapOf("F" to "x"), emptyList(), "D", "M")
            )
        )
        assertFalse(AnkiNoteBuilder.isNoteValid(AnkiNote(mapOf("F" to "x"), emptyList(), "", "M")))
        assertFalse(AnkiNoteBuilder.isNoteValid(AnkiNote(mapOf("F" to "x"), emptyList(), "D", "")))
        assertFalse(AnkiNoteBuilder.isNoteValid(AnkiNote(emptyMap(), emptyList(), "D", "M")))
    }

    // ---- Anki action URLs ----

    @Test
    fun parseAnkiAction() {
        assertEquals(3 to 1, AnkiButtonRenderer.parseAnkiAction("mangajisho-anki://add?entry=3&format=1"))
        assertNull(AnkiButtonRenderer.parseAnkiAction("https://example.com/?query=x"))
        assertNull(AnkiButtonRenderer.parseAnkiAction("mangajisho-anki://add?entry=x&format=1"))
        assertNull(AnkiButtonRenderer.parseAnkiAction("?query=食べる"))
    }

    @Test
    fun buttonContainerRendersPerFormat() {
        val buttons = listOf(
            AnkiButtonRenderer.Button(
                0,
                com.du.mangajisho.anki.AnkiButtonState(0),
                "MangaJisho",
                com.du.mangajisho.anki.AddNoteIcon.BIG_CIRCLE
            )
        )
        val html = AnkiButtonRenderer.renderContainer(2, buttons)
        assertTrue(html.contains("mangajisho-anki://add?entry=2&format=0"))
        assertEquals("", AnkiButtonRenderer.renderContainer(2, emptyList()))
    }

    // ---- AnkiConnect transport shaping ----

    @Test
    fun ankiConnectEnvelopeAndParsing() = runBlocking {
        var lastBody = ""
        val backend = AnkiConnectBackend(
            server = { "http://127.0.0.1:8765" },
            transport = { _, body ->
                lastBody = body
                """{"result": ["Default"], "error": null}"""
            }
        )
        assertEquals(listOf("Default"), backend.deckNames())
        val sent = JSONObject(lastBody)
        assertEquals("deckNames", sent.getString("action"))
        assertEquals(2, sent.getInt("version"))
    }

    @Test
    fun ankiConnectErrorMapping() = runBlocking {
        val backend = AnkiConnectBackend(
            server = { "http://127.0.0.1:8765" },
            transport = { _, _ -> """{"result": null, "error": "collection is not available"}""" }
        )
        try {
            backend.deckNames()
            throw AssertionError("expected AnkiException")
        } catch (e: AnkiException) {
            assertEquals(AnkiException.Kind.ANKI_ERROR, e.kind)
        }
    }

    @Test
    fun canAddNotesDetailFallsBackOnUnsupportedAction() = runBlocking {
        val backend = AnkiConnectBackend(
            server = { "http://127.0.0.1:8765" },
            transport = { _, _ -> """{"result": null, "error": "unsupported action"}""" }
        )
        val note = AnkiNote(mapOf("F" to "x"), emptyList(), "D", "M")
        assertNull(backend.canAddNotesWithDetail(listOf(note)))
    }

    // ---- Note data from a real-shaped lookup result ----

    private fun lookupResult(): LookupResult = LookupResult(
        matched = "食べる",
        deinflected = "食べる",
        process = arrayOf("past"),
        term = TermResult(
            expression = "食べる",
            reading = "たべる",
            rules = "v1",
            score = 1,
            glossaries = arrayOf(GlossaryEntry("Jitendex", "[\"to eat\"]", "", "v1")),
            frequencies = arrayOf(
                FrequencyEntry("JPDB", arrayOf(Frequency(123, "123")))
            ),
            pitches = arrayOf(PitchEntry("NHK", "たべる", intArrayOf(2)))
        ),
        preprocessorSteps = 0
    )

    @Test
    fun termNoteDataFromLookupResult() = runBlocking {
        val data = buildTermNoteData(
            lookupResult(),
            AnkiNoteContext(fullQuery = "ご飯を食べる", sentence = "ご飯を食べる")
        )
        assertEquals("食べる", data.expression)
        assertEquals("たべる", data.reading)
        assertTrue(data.furiganaHtml.contains("<ruby>"))
        assertTrue(data.glossaryHtml.contains("to eat"))
        assertEquals("Ichidan verb", data.partOfSpeech)
        assertEquals(123L, data.frequencyHarmonicRank)
        assertEquals(1, data.pitches.size)
        assertEquals(listOf(2), data.pitches[0].positions)
        assertEquals("ご飯を食べる", data.sentence)
    }

    @Test
    fun noteBuilderRendersCardFormat() = runBlocking {
        val format = com.du.mangajisho.anki.AnkiCardFormat(
            deck = "Japanese",
            model = "Basic",
            fields = mapOf(
                "Expression" to com.du.mangajisho.anki.AnkiField("{expression}"),
                "Meaning" to com.du.mangajisho.anki.AnkiField("{glossary}"),
                "Bogus" to com.du.mangajisho.anki.AnkiField("{nope}")
            )
        )
        val built = AnkiNoteBuilder.createNote(
            lookupResult(), format, AnkiNoteContext(fullQuery = "食べる"), listOf("mangajisho")
        )
        assertEquals("食べる", built.note.fields["Expression"])
        assertTrue(built.note.fields["Meaning"]!!.contains("to eat"))
        assertEquals("{nope-render-error}", built.note.fields["Bogus"])
        assertEquals(listOf("nope"), built.errors)
        assertEquals("Japanese", built.note.deckName)
        assertTrue(AnkiNoteBuilder.isNoteValid(built.note))
    }

    @Test
    fun universalOverwriteToggle() {
        val format = com.du.mangajisho.anki.AnkiCardFormat(
            fields = mapOf("F" to com.du.mangajisho.anki.AnkiField("{x}", OverwriteMode.APPEND))
        )
        val perField = com.du.mangajisho.anki.AnkiSettings()
        assertEquals(OverwriteMode.APPEND, perField.effectiveOverwriteMode(format, "F"))
        assertEquals(OverwriteMode.OVERWRITE, perField.effectiveOverwriteMode(format, "Missing"))
        val universal = perField.copy(
            useUniversalOverwrite = true,
            universalOverwriteMode = OverwriteMode.PREPEND
        )
        assertEquals(OverwriteMode.PREPEND, universal.effectiveOverwriteMode(format, "F"))
        // JSON round-trip preserves the toggle.
        val restored = com.du.mangajisho.anki.AnkiSettings.fromJson(universal.toJson().toString())
        assertEquals(true, restored.useUniversalOverwrite)
        assertEquals(OverwriteMode.PREPEND, restored.universalOverwriteMode)
        assertEquals(OverwriteMode.PREPEND, restored.effectiveOverwriteMode(format, "F"))
    }
}
