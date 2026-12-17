package app.mangajisho

import app.mangajisho.anki.AnkiCardFormat
import app.mangajisho.anki.AnkiField
import app.mangajisho.anki.AnkiNoteBuilder
import app.mangajisho.anki.AnkiNoteContext
import app.mangajisho.anki.template.AnkiFieldMarkers
import app.mangajisho.anki.template.AnkiTemplateEngine
import app.mangajisho.anki.template.TemplateBuild
import app.mangajisho.anki.template.buildTemplateData
import app.mangajisho.anki.template.getKebabCase
import app.mangajisho.dictionary.DictionaryTagInfo
import de.manhhao.hoshi.Frequency
import de.manhhao.hoshi.FrequencyEntry
import de.manhhao.hoshi.GlossaryEntry
import de.manhhao.hoshi.LookupResult
import de.manhhao.hoshi.PitchEntry
import de.manhhao.hoshi.TermResult
import java.io.File
import java.util.zip.ZipFile
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Extensive tests for the Handlebars template engine ([AnkiTemplateEngine])
 * and Yomitan-shaped data ([buildTemplateData]): helper parity, default
 * template marker renders (synthetic + real Jitendex data), the user's custom
 * `jp_mining_glossary` partial verbatim, dynamic `single-*` markers, error
 * paths, kebab rules, thread isolation and note-builder integration.
 */
class AnkiTemplateTest {

    private val engine = AnkiTemplateEngine()

    // ------------------------------------------------------------------
    // Fixtures
    // ------------------------------------------------------------------

    private fun richEntry(): LookupResult = LookupResult(
        matched = "食べる",
        deinflected = "食べる",
        process = arrayOf("past"),
        term = TermResult(
            "食べる",
            "たべる",
            "",
            0,
            arrayOf(
                GlossaryEntry("Jitendex", "[\"to eat\"]", "n", "v1"),
                GlossaryEntry("JMdict", "[\"to consume\"]", "", "")
            ),
            arrayOf(
                FrequencyEntry("JPDB", arrayOf(Frequency(5, "5"))),
                FrequencyEntry("BCCWJ", arrayOf(Frequency(8, "8")))
            ),
            arrayOf(PitchEntry("NHK", "たべる", intArrayOf(2)))
        ),
        preprocessorSteps = 0
    )

    private fun singleEntry(): LookupResult = richEntry().copy(
        term = richEntry().term.copy(
            glossaries = arrayOf(GlossaryEntry("Jitendex", "[\"to eat\"]", "n", "v1"))
        )
    )

    private fun tagResolver(dictName: String, tagName: String): DictionaryTagInfo? = when (tagName) {
        "n" -> DictionaryTagInfo("n", "partOfSpeech", 0, "noun", 0)
        "v1" -> DictionaryTagInfo("v1", "partOfSpeech", 1, "ichidan", 0)
        else -> null
    }

    private fun context() = AnkiNoteContext(
        fullQuery = "ご飯を食べる",
        sentence = "ご飯を食べる",
        documentTitle = "MangaJisho",
        url = ""
    )

    /**
     * The OCR'd readings live in their own variable; `sentence` must stay clean
     * even when they are present, because the stock Yomitan template renders
     * `{sentence}` and most cards want it bare.
     */
    @Test
    fun furiganaSentenceIsASeparateVariable() = runBlocking {
        val annotated = AnkiNoteContext(
            fullQuery = "ご飯(ごはん)を食べる",
            sentence = "ご飯を食べる",
            sentenceWithFurigana = "ご飯(ごはん)を食べる"
        )
        val data = buildTemplateData(
            richEntry(), annotated, emptyMap(), ::tagResolver, { _, _ -> null }
        ).root

        assertEquals("ご飯を食べる", data["sentence"])
        assertEquals("ご飯(ごはん)を食べる", data["sentenceWithFurigana"])

        @Suppress("UNCHECKED_CAST")
        val context = data["context"] as Map<String, Any?>
        assertEquals("ご飯を食べる", context["sentence"])
        assertEquals("ご飯(ごはん)を食べる", context["sentenceWithFurigana"])

        // The cloze body still comes from the bare sentence, so offsets line up.
        @Suppress("UNCHECKED_CAST")
        val cloze = data["definition"].let { (it as Map<String, Any?>)["cloze"] } as Map<String, Any?>
        assertEquals("ご飯を食べる", cloze["sentence"])
    }

    @Test
    fun sentenceWithFuriganaFallsBackToTheBareSentence() = runBlocking {
        val data = buildTemplateData(
            richEntry(), context(), emptyMap(), ::tagResolver, { _, _ -> null }
        ).root
        assertEquals(data["sentence"], data["sentenceWithFurigana"])
        assertEquals("ご飯を食べる", data["sentenceWithFurigana"])
    }

    @Test
    fun furiganaSentenceRendersThroughTheTemplate() = runBlocking {
        val annotated = AnkiNoteContext(
            fullQuery = "ご飯(ごはん)を食べる",
            sentence = "ご飯を食べる",
            sentenceWithFurigana = "ご飯(ごはん)を食べる"
        )
        val build = buildTemplateData(
            richEntry(), annotated, emptyMap(), ::tagResolver, { _, _ -> null }
        )
        assertEquals("ご飯(ごはん)を食べる", renderInline("{{sentenceWithFurigana}}", build.root))
    }

    /**
     * `{ocr-text}` carries the whole balloon the lookup came from, of which
     * `{sentence}` is one sentence when the popup works in sentence units.
     * With no block structure it degrades to the sentence itself.
     */
    @Test
    fun ocrTextMarkerCarriesTheWholeBlock() = runBlocking {
        val blockText = "全校朝礼を始めます。それから教室へ。"
        val context = context().copy(ocrText = blockText)
        val build = buildTemplateData(richEntry(), context, emptyMap(), ::tagResolver, { _, _ -> null })
        assertEquals(blockText, build.root["ocrText"])
        val (rendered, errors) = renderMarker(defaultSource(), "ocr-text", build)
        assertTrue(errors.isEmpty())
        assertEquals(blockText, rendered)
    }

    @Test
    fun ocrTextMarkerFallsBackToTheSentence() = runBlocking {
        val build = build(richEntry())
        assertEquals("ご飯を食べる", build.root["ocrText"])
        val (rendered, errors) = renderMarker(defaultSource(), "ocr-text", build)
        assertTrue(errors.isEmpty())
        assertEquals("ご飯を食べる", rendered)
    }

    private fun build(
        entry: LookupResult = richEntry(),
        mediaLoader: suspend (String, String) -> ByteArray? = { _, _ -> null }
    ): TemplateBuild = runBlocking {
        buildTemplateData(entry, context(), emptyMap(), ::tagResolver, mediaLoader)
    }

    private fun defaultSource(): String {
        val candidates = listOf(
            File("src/main/assets/anki/default-field-templates.handlebars"),
            File("app/src/main/assets/anki/default-field-templates.handlebars")
        )
        return candidates.firstOrNull { it.isFile }?.readText()
            ?: throw AssertionError("default template asset not found from ${File(".").absolutePath}")
    }

    private fun renderMarker(source: String, marker: String, build: TemplateBuild): Pair<String, List<String>> {
        val errors = mutableListOf<String>()
        return engine.renderField("{$marker}", source, build, errors) to errors
    }

    private fun renderInline(template: String, data: Map<String, Any?> = emptyMap()): String {
        val errors = mutableListOf<String>()
        val build = TemplateBuild(data, emptyMap(), emptyList(), emptyMap(), emptySet())
        // No {marker}: render the template body directly is not supported, so
        // wrap the snippet as a partial and dispatch to it.
        val source = "{{#*inline \"probe\"}}$template{{/inline}}"
        return engine.renderField("{probe}", source, build, errors)
    }

    // ------------------------------------------------------------------
    // Engine mechanics
    // ------------------------------------------------------------------

    @Test
    fun listLengthResolves() {
        // Critical: defaults use `{{x.length}}` everywhere.
        assertEquals("2", renderInline("{{list.length}}", mapOf("list" to listOf("a", "b"))))
        assertEquals("0", renderInline("{{list.length}}", mapOf("list" to emptyList<String>())))
    }

    @Test
    fun escapingMatchesYomitanSemantics() {
        // {{x}} escapes, {{{x}}} stays raw (verified probe). Block-helper
        // rawness is covered by multilineBlocksStayRaw.
        assertEquals("A&amp;B&lt;C&gt;", renderInline("{{x}}", mapOf("x" to "A&B<C>")))
        assertEquals("A&B<C>", renderInline("{{{x}}}", mapOf("x" to "A&B<C>")))
    }

    @Test
    fun commentsRenderNothing() {
        // The asset's provenance comment must not leak into output.
        assertEquals("x", renderInline("{{! hello }}x"))
    }

    @Test
    fun elseIfChains() {
        assertEquals("B", renderInline("{{#if a}}A{{else if b}}B{{else}}C{{/if}}", mapOf("b" to true)))
        assertEquals("C", renderInline("{{#if a}}A{{else if b}}B{{else}}C{{/if}}", emptyMap()))
    }

    @Test
    fun nestedBodyKeyResolves() {
        // Regression probe: {{{definition.cloze.body}}} rendered "" while
        // {{{definition.cloze.sentence}}} worked on the same map.
        val data = mapOf(
            "definition" to mapOf("cloze" to mapOf("body" to "B", "sentence" to "S"))
        )
        assertEquals("B", renderInline("{{{definition.cloze.body}}}", data))
        assertEquals("S", renderInline("{{{definition.cloze.sentence}}}", data))
        assertEquals("B", renderInline("{{definition.cloze.body}}", data))
    }

    @Test
    fun clozeBodyOnRealData() {
        // Same keys against real built data (distinguishes data vs partial).
        val data = build(singleEntry())
        val probe = "{{#*inline \"probe\"}}[{{{definition.cloze.body}}}|{{{definition.cloze.sentence}}}]{{/inline}}"
        val errors = mutableListOf<String>()
        assertEquals(
            "[食べる|ご飯を食べる]",
            engine.renderField("{probe}", probe, data, errors)
        )
        assertTrue(errors.isEmpty())
    }
    @Test
    fun clozeBodyAfterEachPrefixMarker() {
        // Order-independence: rendering every earlier marker first must not
        // affect cloze-body on a shared build.
        val source = defaultSource()
        val data = build(singleEntry())
        val prefix = listOf(
            "expression", "reading", "furigana", "furigana-plain",
            "dictionary", "dictionary-alias", "glossary", "tags",
            "part-of-speech", "conjugation", "sentence"
        )
        val errors = mutableListOf<String>()
        prefix.forEach { engine.renderField("{$it}", source, data, errors) }
        assertEquals("食べる", engine.renderField("{cloze-body}", source, data, errors))
        assertTrue(errors.isEmpty())
    }

    @Test
    fun tildeIfOnRealData() {
        val data = build(singleEntry())
        val errors = mutableListOf<String>()
        val probe = "{{#*inline \"probe\"}}{{~#if definition.cloze}}[{{{definition.cloze.body}}}]{{/if~}}{{/inline}}"
        assertEquals(
            "[食べる]",
            engine.renderField("{probe}", probe, data, errors)
        )
        assertTrue(errors.isEmpty())
    }

    @Test
    fun nestedEachAndScopeNavigation() {
        val data = mapOf(
            "groups" to listOf(
                mapOf("name" to "g1", "items" to listOf("a", "b")),
                mapOf("name" to "g2", "items" to listOf("c"))
            )
        )
        assertEquals(
            "g1:a,;b;g2:c;",
            renderInline(
                "{{#each groups}}{{name}}:{{#each items}}{{this}}{{#unless @last}},{{/unless}};{{/each}}{{/each}}",
                data
            )
        )
        assertEquals("g2", renderInline("{{#each groups}}{{#if @last}}{{name}}{{/if}}{{/each}}", data))
        assertEquals(
            "g1=a;g1=b;g2=c;",
            renderInline("{{#each groups}}{{#each items}}{{../name}}={{this}};{{/each}}{{/each}}", data)
        )
    }

    @Test
    fun unknownMarkerBecomesRenderError() {
        val (out, errors) = renderMarker(defaultSource(), "nope", build(singleEntry()))
        assertEquals("{nope-render-error}", out)
        assertEquals(listOf("nope"), errors)
    }

    @Test
    fun brokenTemplateValidatesAndFailsSoft() {
        assertTrue(engine.validate(defaultSource()) == null)
        val bad = "{{#if x}}unclosed"
        assertTrue(engine.validate(bad) != null)
        val errors = mutableListOf<String>()
        val out = engine.renderField(
            "{expression}",
            bad,
            build(singleEntry()),
            errors
        )
        assertEquals("{expression-render-error}", out)
        assertEquals(listOf("expression"), errors)
    }

    @Test
    fun dispatchAppendedWhenMissing() {
        val source = "{{#*inline \"expression\"}}EXPR{{/inline}}"
        val withDispatch = AnkiTemplateEngine.ensureDispatch(source)
        assertTrue(withDispatch.contains("(lookup . \"marker\")"))
        // Already present -> untouched.
        val already = "$source\n{{~> (lookup . \"marker\") ~}}"
        assertEquals(already, AnkiTemplateEngine.ensureDispatch(already))
    }

    @Test
    fun definedPartialsScan() {
        val defined = engine.definedPartials(defaultSource())
        assertTrue(defined.contains("expression"))
        assertTrue(defined.contains("glossary"))
        assertTrue(defined.contains("pitch-accent-list"))
        assertFalse(defined.contains("nope"))
    }

    // ------------------------------------------------------------------
    // Helper parity
    // ------------------------------------------------------------------

    @Test
    fun opTable() {
        assertEquals("y", renderInline("{{#if (op \"===\" 1 1)}}y{{/if}}"))
        assertEquals("", renderInline("{{#if (op \"===\" 1 \"1\")}}y{{/if}}"))
        assertEquals("y", renderInline("{{#if (op \"==\" 1 \"1\")}}y{{/if}}"))
        assertEquals("y", renderInline("{{#if (op \"!=\" 1 2)}}y{{/if}}"))
        assertEquals("y", renderInline("{{#if (op \"!==\" 1 \"1\")}}y{{/if}}"))
        assertEquals("n", renderInline("{{#if (op \">\" 2 10)}}y{{else}}n{{/if}}"))
        assertEquals("3", renderInline("{{op \"+\" 1 2}}"))
        assertEquals("a1", renderInline("{{op \"+\" \"a\" 1}}"))
        assertEquals("1", renderInline("{{op \"%\" 7 3}}"))
        assertEquals("8", renderInline("{{op \"**\" 2 3}}"))
        assertEquals("-6", renderInline("{{op \"~\" 5}}"))
        assertEquals("true", renderInline("{{op \"!\" \"\"}}"))
        assertEquals("4294967295", renderInline("{{op \">>>\" -1 0}}"))
        assertEquals("d", renderInline("{{op \"||\" \"\" \"d\"}}"))
        assertEquals("b", renderInline("{{op \"?:\" \"\" \"a\" \"b\"}}"))
        // Deviation: the library's built-in #if treats empty collections as
        // falsy (JS arrays are truthy). Defaults never #if directly on
        // arrays (they test booleans/numbers/strings), so parity holds.
        assertEquals("F", renderInline("{{#if list}}T{{else}}F{{/if}}", mapOf("list" to emptyList<String>())))
        assertEquals("F", renderInline("{{#if s}}T{{else}}F{{/if}}", mapOf("s" to "")))
    }

    @Test
    fun regexHelpers() {
        assertEquals("f00", renderInline("{{#regexReplace 'o' '0'}}foo{{/regexReplace}}"))
        assertEquals("F00", renderInline("{{#regexReplace 'O' '0' 'gi'}}Foo{{/regexReplace}}"))
        // No `g` flag: first match only (Yomitan parity).
        assertEquals("a", renderInline("{{#regexMatch '[a-z]+'}}a1b2{{/regexMatch}}"))
        assertEquals("ab", renderInline("{{#regexMatch '[a-z]+' 'g'}}a1b2{{/regexMatch}}"))
        assertTrue(renderInline("{{#regexReplace '(' 'x'}}y{{/regexReplace}}").contains("Exception"))
    }

    @Test
    fun scopeStateHelpers() {
        assertEquals("1", renderInline("{{#scope}}{{set \"a\" \"1\"}}{{get \"a\"}}{{/scope}}"))
        assertEquals(
            "inner|outer",
            renderInline(
                "{{set \"x\" \"outer\"}}{{#scope}}{{set \"x\" \"inner\"}}{{get \"x\"}}|{{/scope}}{{get \"x\"}}"
            )
        )
        assertEquals("X", renderInline("{{#set \"b\"}}X{{/set}}{{get \"b\"}}"))
        assertEquals("", renderInline("{{get \"missing\"}}"))
    }

    @Test
    fun collectionHelpers() {
        assertEquals(
            "1;2;3;",
            renderInline(
                "{{#each (spread a b)}}{{this}};{{/each}}",
                mapOf("a" to listOf("1", "2"), "b" to listOf("3"))
            )
        )
        assertEquals("v", renderInline("{{property obj \"k\"}}", mapOf("obj" to mapOf("k" to "v"))))
        assertEquals("2", renderInline("{{property list \"length\"}}", mapOf("list" to listOf("a", "b"))))
        assertEquals("", renderInline("{{property obj \"missing\"}}", mapOf("obj" to mapOf("k" to "v"))))
        assertEquals("ab1", renderInline("{{concat \"a\" \"b\" 1}}"))
        assertEquals("a-b", renderInline("{{join \"-\" \"a\" \"b\"}}"))
        assertEquals(
            "ab",
            renderInline(
                "{{#eachUpTo list 2}}{{this}}{{else}}empty{{/eachUpTo}}",
                mapOf("list" to listOf("a", "b", "c"))
            )
        )
        assertEquals(
            "empty",
            renderInline(
                "{{#eachUpTo list 2}}{{this}}{{else}}empty{{/eachUpTo}}",
                mapOf("list" to emptyList<String>())
            )
        )
    }

    @Test
    fun kanaAndFuriganaHelpers() {
        assertEquals("たべる", renderInline("{{hiragana \"タベル\"}}"))
        assertEquals("タベル", renderInline("{{katakana \"たべる\"}}"))
        assertEquals(
            "<ruby>食<rt>た</rt></ruby>べる",
            renderInline("{{furigana \"食べる\" \"たべる\"}}")
        )
        assertEquals(
            "食[た]べる",
            renderInline("{{furiganaPlain \"食べる\" \"たべる\"}}")
        )
    }

    @Test
    fun miscHelpers() {
        assertEquals("string", renderInline("{{typeof \"x\"}}"))
        assertEquals("number", renderInline("{{typeof 5}}"))
        assertEquals("object", renderInline("{{typeof missing}}"))
        assertEquals("hi", renderInline("{{#noop}}hi{{/noop}}"))
        assertEquals("true", renderInline("{{isMoraPitchHigh 1 2}}"))
        assertEquals("false", renderInline("{{isMoraPitchHigh 0 2}}"))
        assertEquals(
            "た-べ-る",
            renderInline("{{#each (getKanaMorae \"たべる\")}}{{this}}{{#unless @last}}-{{/unless}}{{/each}}")
        )
        assertEquals(
            "t1, d1",
            renderInline(
                "{{#mergeTags obj false false}}{{this}}{{/mergeTags}}",
                mapOf("obj" to mapOf(
                    "termTags" to listOf(mapOf("name" to "t1")),
                    "definitionTags" to listOf(mapOf("name" to "d1"))
                ))
            )
        )
        assertEquals(
            "v",
            renderInline(
                "{{property obj \"k\"}}",
                mapOf("obj" to mapOf("k" to "v"))
            )
        )
    }

    @Test
    fun multilineBlocksStayRaw() {
        assertEquals("a<br>b", renderInline("{{#multiLine}}a\nb{{/multiLine}}"))
    }

    // ------------------------------------------------------------------
    // Template data shapes
    // ------------------------------------------------------------------

    @Test
    fun templateDataShapes() {
        val root = build(singleEntry()).root
        @Suppress("UNCHECKED_CAST")
        val definition = root["definition"] as Map<String, Any?>
        assertEquals("term", definition["type"])
        assertEquals("食べる", definition["expression"])
        assertEquals("たべる", definition["reading"])
        assertEquals("Jitendex", definition["dictionary"])
        @Suppress("UNCHECKED_CAST")
        val cloze = definition["cloze"] as Map<String, Any?>
        assertEquals("ご飯を食べる", cloze["sentence"])
        assertEquals("ご飯を", cloze["prefix"])
        assertEquals("食べる", cloze["body"])
        assertEquals("たべる", cloze["bodyKana"])
        assertEquals("", cloze["suffix"])
        assertEquals(listOf("食べる"), root["uniqueExpressions"])
        assertEquals(listOf("たべる"), root["uniqueReadings"])
        assertEquals(1, root["pitchCount"])
    }

    // ------------------------------------------------------------------
    // Default template: core markers on synthetic data
    // ------------------------------------------------------------------

    @Test
    fun coreMarkersRender() {
        val source = defaultSource()
        val data = build(singleEntry())
        fun marker(name: String): String = renderMarker(source, name, data).first

        assertEquals("食べる", marker("expression"))
        assertEquals("たべる", marker("reading"))
        assertEquals("<ruby>食<rt>た</rt></ruby>べる", marker("furigana"))
        assertEquals("食[た]べる", marker("furigana-plain"))
        assertEquals("Jitendex", marker("dictionary"))
        assertEquals("Jitendex", marker("dictionary-alias"))
        assertEquals(
            "<div style=\"text-align: left;\" class=\"yomitan-glossary\">" +
                "<i>(n, Jitendex)</i> to eat</div>",
            marker("glossary")
        )
        assertEquals("v1, n", marker("tags"))
        assertEquals("Unknown", marker("part-of-speech"))
        assertEquals("past", marker("conjugation"))
        assertEquals("ご飯を食べる", marker("sentence"))
        assertEquals("食べる", marker("cloze-body"))
        assertEquals("たべる", marker("cloze-body-kana"))
        assertEquals("ご飯を", marker("cloze-prefix"))
        assertEquals("", marker("cloze-suffix"))
        assertEquals("ご飯を食べる", marker("search-query"))
        assertEquals("MangaJisho", marker("document-title"))
        assertEquals("<a href=\"\"></a>", marker("url"))
        assertEquals("", marker("url-plain"))
        assertEquals(
            "<ul style=\"text-align: left;\"><li>JPDB: 5</li><li>BCCWJ: 8</li></ul>",
            marker("frequencies")
        )
        assertEquals("6", marker("frequency-harmonic-rank"))
        assertEquals("6", marker("frequency-harmonic-occurrence"))
        assertEquals("6", marker("frequency-average-rank"))
        assertEquals("6", marker("frequency-average-occurrence"))
        assertEquals("ご飯を食べる", marker("sentence-furigana"))
        assertEquals("ご飯を食べる", marker("sentence-furigana-plain"))
        assertEquals("", marker("phonetic-transcriptions"))
        assertEquals("", marker("audio"))
        assertEquals("", marker("screenshot"))
        assertEquals("", marker("clipboard-image"))
        assertEquals("", marker("clipboard-text"))
        assertEquals("", marker("popup-selection-text"))
    }

    @Test
    fun glossaryVariants() {
        val source = defaultSource()
        val data = build()
        fun marker(name: String): String = renderMarker(source, name, data).first

        val full = marker("glossary")
        assertTrue(full.contains("<ul><li>to eat</li><li>to consume</li></ul>"))
        assertTrue(full.contains("<i>(n, Jitendex)</i>"))

        val brief = marker("glossary-brief")
        assertFalse(brief.contains("<i>("))
        assertTrue(brief.contains("to eat"))

        val noDict = marker("glossary-no-dictionary")
        // Tags stay, the dictionary name goes (Yomitan parity).
        assertTrue(noDict.contains("<i>(n)</i>"))
        assertFalse(noDict.contains("Jitendex"))
        assertTrue(noDict.contains("to eat"))

        val plain = marker("glossary-plain")
        assertTrue(plain.contains("(Jitendex)"))
        assertTrue(plain.contains("to eat"))

        val plainNoDict = marker("glossary-plain-no-dictionary")
        assertFalse(plainNoDict.contains("(Jitendex)"))
        assertTrue(plainNoDict.contains("to eat"))

        // Yomitan parity note: for definition.type "term", glossary-first
        // renders the whole definition (first-only applies to grouped/merged
        // modes, which Phase 1 never produces).
        val first = marker("glossary-first")
        assertTrue(first.contains("to eat"))
        assertTrue(first.contains("to consume"))

        val firstBrief = marker("glossary-first-brief")
        assertTrue(firstBrief.contains("to eat"))
        assertFalse(firstBrief.contains("<i>("))

        val firstNoDict = marker("glossary-first-no-dictionary")
        assertTrue(firstNoDict.contains("to eat"))
        // Tags stay (`<i>(n)`), the dictionary name goes.
        assertTrue(firstNoDict.contains("<i>(n)</i>"))
        assertFalse(firstNoDict.contains("Jitendex"))
    }

    @Test
    fun pitchMarkers() {
        val source = defaultSource()
        val data = build(singleEntry())
        fun marker(name: String): String = renderMarker(source, name, data).first

        assertEquals(
            "<span class=\"pronunciation-text\">" +
                "<span class=\"pronunciation-mora\" data-position=\"0\" " +
                "data-pitch=\"low\" data-pitch-next=\"high\">" +
                "<span class=\"pronunciation-character\">た</span></span>" +
                "<span class=\"pronunciation-mora\" data-position=\"1\" " +
                "data-pitch=\"high\" data-pitch-next=\"low\">" +
                "<span class=\"pronunciation-character\">べ</span></span>" +
                "<span class=\"pronunciation-mora\" data-position=\"2\" " +
                "data-pitch=\"low\" data-pitch-next=\"low\">" +
                "<span class=\"pronunciation-character\">る</span></span></span>",
            marker("pitch-accents")
        )
        assertEquals(
            "<span class=\"pronunciation-downstep-notation\" data-downstep-position=\"2\">" +
                "<span class=\"pronunciation-downstep-notation-prefix\">[</span>" +
                "<span class=\"pronunciation-downstep-notation-number\">2</span>" +
                "<span class=\"pronunciation-downstep-notation-suffix\">]</span></span>",
            marker("pitch-accent-positions")
        )
        val graph = marker("pitch-accent-graphs")
        assertTrue(graph.contains("viewBox=\"0 0 200 100\""))
        assertTrue(graph.contains("d=\"M25 75 L75 25 L125 75\""))
        assertTrue(graph.contains("d=\"M125 75 L175 75\""))
        assertTrue(graph.contains("pronunciation-graph-dot-downstep1"))
        val graphJj = marker("pitch-accent-graphs-jj")
        assertTrue(graphJj.contains("viewBox=\"0 0 137 75\""))
        assertTrue(graphJj.contains("<text"))
        assertEquals("nakadaka", marker("pitch-accent-categories"))
    }

    @Test
    fun pitchCategoriesHeiban() {
        val entry = richEntry().copy(
            term = richEntry().term.copy(
                pitches = arrayOf(PitchEntry("NHK", "たべる", intArrayOf(0, 2)))
            )
        )
        val (out, _) = renderMarker(defaultSource(), "pitch-accent-categories", build(entry))
        assertEquals("heiban,nakadaka", out)
    }

    @Test
    fun harmonicFloorQuirkMatchesYomitan() {
        // Yomitan uses Math.floor (not rounding): a single rank of 123 yields
        // 122 (122.999…), quirk-for-quirk parity.
        val entry = richEntry().copy(
            term = richEntry().term.copy(
                frequencies = arrayOf(FrequencyEntry("JPDB", arrayOf(Frequency(123, "123"))))
            )
        )
        val data = build(entry)
        assertEquals("122", renderMarker(defaultSource(), "frequency-harmonic-rank", data).first)
    }

    @Test
    fun emptyEntrySentinels() {
        val entry = richEntry().copy(
            process = arrayOf(),
            term = richEntry().term.copy(
                frequencies = arrayOf(),
                pitches = arrayOf(),
                glossaries = arrayOf(GlossaryEntry("Jitendex", "[\"x\"]", "", ""))
            )
        )
        val data = build(entry)
        fun marker(name: String): String = renderMarker(defaultSource(), name, data).first
        assertEquals("9999999", marker("frequency-harmonic-rank"))
        assertEquals("0", marker("frequency-harmonic-occurrence"))
        assertEquals("9999999", marker("frequency-average-rank"))
        assertEquals("0", marker("frequency-average-occurrence"))
        assertEquals("", marker("pitch-accents"))
        assertEquals("", marker("pitch-accent-categories"))
        assertEquals("", marker("frequencies"))
        assertEquals("", marker("conjugation"))
    }

    // ------------------------------------------------------------------
    // Dynamic single-* markers
    // ------------------------------------------------------------------

    @Test
    fun singleDictionaryMarkers() {
        val source = defaultSource()
        val data = build()
        fun marker(name: String): String = renderMarker(source, name, data).first

        val jmdict = marker("single-glossary-jmdict")
        assertTrue(jmdict.contains("to consume"))
        assertFalse(jmdict.contains("to eat"))
        assertTrue(jmdict.contains("(JMdict)"))

        val jitendex = marker("single-glossary-jitendex")
        assertTrue(jitendex.contains("to eat"))
        assertFalse(jitendex.contains("to consume"))

        // Unknown dicts have no partial (Yomitan generates them per enabled
        // dictionary only), so they render-error exactly like Yomitan.
        val (unknownOut, unknownErrors) = renderMarker(source, "single-glossary-unknown-dict", data)
        assertEquals("{single-glossary-unknown-dict-render-error}", unknownOut)
        assertEquals(listOf("single-glossary-unknown-dict"), unknownErrors)

        val brief = marker("single-glossary-jmdict-brief")
        assertTrue(brief.contains("to consume"))
        assertFalse(brief.contains("<i>("))

        val freq = marker("single-frequency-jpdb")
        assertTrue(freq.contains("JPDB: 5"))
        assertFalse(freq.contains("BCCWJ"))

        val freqNumber = marker("single-frequency-number-jpdb")
        assertEquals("5", freqNumber)
    }

    @Test
    fun userDefinedSingleWinsOverInterception() {
        val source = defaultSource() +
            "\n{{#*inline \"single-glossary-jmdict\"}}MINE{{/inline}}\n"
        assertEquals("MINE", renderMarker(source, "single-glossary-jmdict", build()).first)
    }

    // ------------------------------------------------------------------
    // The user's custom partial, verbatim
    // ------------------------------------------------------------------

    private val userMiningPartial = """
        {{~#*inline "jp_mining_glossary"~}}
            <div class="yomitan-glossary">
            {{~#if (op "===" definition.type "term")~}}
                {{~#unless (op "&&" selectedDictionary (op "!=" selectedDictionary definition.dictionary))~}}
                    {{~#regexReplace ' style="[^"]*"' '' 'gi'~}}
                    {{~#regexReplace " style='[^']*'" '' 'gi'~}}
                        {{~#each definition.glossary}}{{formatGlossary definition.dictionary .}}{{/each~}}
                    {{~/regexReplace~}}
                    {{~/regexReplace~}}
                {{~/unless~}}
            {{~else if (op "||" (op "===" definition.type "termGrouped") (op "===" definition.type "termMerged"))~}}
                {{~#each definition.definitions~}}
                    {{~#unless (op "&&" ../selectedDictionary (op "!=" ../selectedDictionary dictionary))~}}
                        {{~#regexReplace ' style="[^"]*"' '' 'gi'~}}
                        {{~#regexReplace " style='[^']*'" '' 'gi'~}}
                            {{~#each glossary}}{{formatGlossary ../dictionary .}}{{/each~}}
                        {{~/regexReplace~}}
                        {{~/regexReplace~}}
                    {{~/unless~}}
                {{~/each~}}
            {{~else if (op "===" definition.type "kanji")~}}
                {{~#if (op ">" definition.glossary.length 1)~}}
                    <ol>{{#each definition.glossary}}<li>{{.}}</li>{{/each}}</ol>
                {{~else~}}
                    {{~#each definition.glossary~}}{{.}}{{~/each~}}
                {{~/if~}}
            {{~/if~}}
            </div>
        {{~/inline~}}
    """.trimIndent()

    @Test
    fun userMiningPartialStripsStyles() {
        val glossary = """
            [{"type": "structured-content", "content": [
              {"tag": "span", "style": {"fontWeight": "bold", "color": "red"}, "content": "hearty"},
              "plain sense"
            ]}]
        """.trimIndent()
        val entry = singleEntry().copy(
            term = singleEntry().term.copy(
                glossaries = arrayOf(GlossaryEntry("Jitendex", glossary, "n", ""))
            )
        )
        val (out, errors) = renderMarker(userMiningPartial, "jp_mining_glossary", build(entry))
        assertTrue(errors.isEmpty())
        assertTrue(out.contains("<div class=\"yomitan-glossary\">"))
        assertTrue(out.contains("hearty"))
        assertTrue(out.contains("plain sense"))
        assertFalse(out.contains("style="))
        assertTrue(out.contains("<span class=\"gloss-sc-span\">hearty</span>"))
    }

    /**
     * The user's custom `jp_mining_glossary` was folded into the bundled default
     * as `glossary-stripped`, so a fresh install (or a reset to defaults) has the
     * style-stripping glossary without pasting anything.
     */
    @Test
    fun bundledDefaultProvidesTheStrippedGlossary() {
        val glossary = """
            [{"type": "structured-content", "content": [
              {"tag": "span", "style": {"fontWeight": "bold", "color": "red"}, "content": "hearty"},
              "plain sense"
            ]}]
        """.trimIndent()
        val entry = singleEntry().copy(
            term = singleEntry().term.copy(
                glossaries = arrayOf(GlossaryEntry("Jitendex", glossary, "n", ""))
            )
        )
        val source = defaultSource()
        assertTrue(AnkiFieldMarkers.available(source).contains("glossary-stripped"))
        val (out, errors) = renderMarker(source, "glossary-stripped", build(entry))
        assertTrue(errors.isEmpty())
        assertTrue(out.contains("<div class=\"yomitan-glossary\">"))
        assertTrue(out.contains("hearty"))
        assertTrue(out.contains("plain sense"))
        assertFalse(out.contains("style="))
    }

    @Test
    fun legacyGlossaryStripedMarkerStillResolvesToStrippedPartial() {
        val glossary = """
            [{"type": "structured-content", "content": [
              {"tag": "span", "style": {"fontWeight": "bold", "color": "red"}, "content": "hearty"}
            ]}]
        """.trimIndent()
        val entry = singleEntry().copy(
            term = singleEntry().term.copy(
                glossaries = arrayOf(GlossaryEntry("Jitendex", glossary, "n", ""))
            )
        )
        val (out, errors) = renderMarker(defaultSource(), "glossary-striped", build(entry))
        assertTrue(errors.isEmpty())
        assertTrue(out.contains("<div class=\"yomitan-glossary\">"))
        assertTrue(out.contains("hearty"))
        assertFalse(out.contains("style="))
    }

    @Test
    fun newGlossaryStrippedMarkerStillResolvesAgainstLegacyTemplate() {
        val legacyOnly = """{{#*inline "glossary-striped"}}LEGACY{{/inline}}"""
        val (out, errors) = renderMarker(legacyOnly, "glossary-stripped", build(singleEntry()))
        assertTrue(errors.isEmpty())
        assertEquals("LEGACY", out)
    }

    // ------------------------------------------------------------------
    // Real dictionary data
    // ------------------------------------------------------------------

    @Test
    fun realJitendexGlossaryRenders() {
        val zip = findDictionaryZip()
        assumeTrue(
            "dictionaries/jitendex-yomitan.zip not found from ${File(".").absolutePath}",
            zip != null
        )
        ZipFile(zip!!).use { zf ->
            val zipEntry = zf.entries().asSequence()
                .first { !it.isDirectory && it.name.endsWith("term_bank_176.json") }
            val text = zf.getInputStream(zipEntry).bufferedReader().use { it.readText() }
            val arr = org.json.JSONArray(text)
            val first = arr.getJSONArray(0)
            val term = first.getString(0)
            val reading = first.getString(1)
            val entry = LookupResult(
                matched = term,
                deinflected = term,
                process = arrayOf(),
                term = TermResult(
                    term,
                    reading,
                    first.optString(2),
                    first.optInt(4),
                    arrayOf(
                        GlossaryEntry(
                            "Jitendex",
                            first.getJSONArray(5).toString(),
                            first.optString(2),
                            first.optString(7)
                        )
                    ),
                    arrayOf(),
                    arrayOf()
                ),
                preprocessorSteps = 0
            )
            val (out, errors) = renderMarker(defaultSource(), "glossary", build(entry))
            assertTrue(errors.isEmpty())
            assertTrue(out.contains("data-sc-content=\"sense-group\""))
            assertTrue(out.contains("class=\"gloss-sc-span\""))
            val (expression, _) = renderMarker(defaultSource(), "expression", build(entry))
            assertEquals(term, expression)
        }
    }

    private fun findDictionaryZip(): File? {
        val candidates = listOf(
            File("../dictionaries/jitendex-yomitan.zip"),
            File("dictionaries/jitendex-yomitan.zip")
        )
        return candidates.firstOrNull { it.isFile }
    }

    // ------------------------------------------------------------------
    // Images + requirements
    // ------------------------------------------------------------------

    @Test
    fun imageGlossaryUsesPreresolvedMedia() {
        app.mangajisho.anki.template.AnkiTemplateHtml.base64Encode =
            { java.util.Base64.getEncoder().encodeToString(it) }
        val glossary = """
            [{"type": "image", "path": "pic.png", "width": 10, "height": 10, "description": "cap"}]
        """.trimIndent()
        val entry = singleEntry().copy(
            term = singleEntry().term.copy(
                glossaries = arrayOf(GlossaryEntry("Jitendex", glossary, "", ""))
            )
        )
        val bytes = byteArrayOf(1, 2, 3)
        val data = build(entry) { _, _ -> bytes }
        val (out, errors) = renderMarker(defaultSource(), "glossary", data)
        assertTrue(errors.isEmpty())
        assertTrue(out.contains("src=\"data:image/png;base64,"))
        assertTrue(out.contains("data-image-load-state=\"loaded\""))
    }

    @Test
    fun imageWithoutMediaRecordsRequirement() {
        val glossary = """
            [{"type": "image", "path": "missing.png", "description": "cap"}]
        """.trimIndent()
        val entry = singleEntry().copy(
            term = singleEntry().term.copy(
                glossaries = arrayOf(GlossaryEntry("Jitendex", glossary, "", ""))
            )
        )
        val data = build(entry)
        assertEquals(
            listOf(app.mangajisho.anki.template.DictionaryMediaRequirement("Jitendex", "missing.png")),
            data.requirements
        )
        val (out, _) = renderMarker(defaultSource(), "glossary", data)
        assertTrue(out.contains("data-image-load-state=\"load-error\""))
        assertFalse(out.contains("src=\"data:"))
    }

    // ------------------------------------------------------------------
    // Custom templates + thread isolation
    // ------------------------------------------------------------------

    @Test
    fun customTemplateOverridesWork() {
        val source = defaultSource() + "\n{{#*inline \"expression\"}}EXPR:{{definition.expression}}{{/inline}}\n"
        assertEquals("EXPR:食べる", renderMarker(source, "expression", build(singleEntry())).first)
    }

    @Test
    fun concurrentRendersDoNotShareState() {
        // set/get/scope state must be per-render: two threads render the same
        // engine with different data and must never see each other's values.
        val source = "{{#*inline \"p\"}}{{#scope}}{{set \"v\" tag}}{{get \"v\"}}{{/scope}}{{/inline}}"
        val errorsA = mutableListOf<String>()
        val errorsB = mutableListOf<String>()
        val outA = mutableListOf<String>()
        val outB = mutableListOf<String>()
        val buildA = TemplateBuild(mapOf("tag" to "A"), emptyMap(), emptyList(), emptyMap(), emptySet())
        val buildB = TemplateBuild(mapOf("tag" to "B"), emptyMap(), emptyList(), emptyMap(), emptySet())
        val t1 = kotlin.concurrent.thread {
            repeat(100) { outA.add(engine.renderField("{p}", source, buildA, errorsA)) }
        }
        val t2 = kotlin.concurrent.thread {
            repeat(100) { outB.add(engine.renderField("{p}", source, buildB, errorsB)) }
        }
        t1.join()
        t2.join()
        assertTrue(errorsA.isEmpty())
        assertTrue(errorsB.isEmpty())
        assertEquals(List(100) { "A" }, outA)
        assertEquals(List(100) { "B" }, outB)
    }

    // ------------------------------------------------------------------
    // Kebab rules (exact Yomitan port)
    // ------------------------------------------------------------------

    @Test
    fun kebabCaseMatchesYomitan() {
        assertEquals("jitendex", getKebabCase("Jitendex"))
        assertEquals("a-b", getKebabCase("A_B"))
        assertEquals("a-b", getKebabCase("a--b"))
        assertEquals("a", getKebabCase("-a-"))
        // Ideographic space becomes a dash; CJK letters survive; lowered.
        assertEquals("nhk-日本", getKebabCase("NHK　日本"))
        assertEquals("a-b", getKebabCase("a b"))
    }

    // ------------------------------------------------------------------
    // Note-builder integration through the engine
    // ------------------------------------------------------------------

    @Test
    fun noteBuilderRendersCardFormat() = runBlocking {
        val format = AnkiCardFormat(
            deck = "Japanese",
            model = "Basic",
            fields = mapOf(
                "Expression" to AnkiField("{expression}"),
                "Meaning" to AnkiField("{glossary}"),
                "Bogus" to AnkiField("{nope}")
            )
        )
        val built = AnkiNoteBuilder.createNote(
            singleEntry(),
            format,
            AnkiNoteContext(fullQuery = "食べる"),
            listOf("mangajisho"),
            templateSource = defaultSource()
        )
        assertEquals("食べる", built.note.fields["Expression"])
        assertTrue(built.note.fields["Meaning"]!!.contains("to eat"))
        assertEquals("{nope-render-error}", built.note.fields["Bogus"])
        assertEquals(listOf("nope"), built.errors)
        assertEquals("Japanese", built.note.deckName)
        assertTrue(AnkiNoteBuilder.isNoteValid(built.note))
        assertTrue(built.requirements.dictionaryMedia.isEmpty())
    }

    @Test
    fun noteBuilderRendersLegacyGlossaryStripedMapping() = runBlocking {
        val format = AnkiCardFormat(
            deck = "Japanese",
            model = "Tentou",
            fields = mapOf("Definition" to AnkiField("{glossary-striped}"))
        )
        val built = AnkiNoteBuilder.createNote(
            singleEntry(),
            format,
            AnkiNoteContext(fullQuery = "???"),
            emptyList(),
            templateSource = defaultSource()
        )
        assertTrue(built.errors.isEmpty())
        assertFalse(built.note.fields["Definition"]!!.contains("render-error"))
        assertTrue(built.note.fields["Definition"]!!.contains("to eat"))
    }

    @Test
    fun noteBuilderHonorsCustomTemplate() = runBlocking {
        val format = AnkiCardFormat(
            deck = "Japanese",
            model = "Basic",
            fields = mapOf("Front" to AnkiField("{expression}"))
        )
        val source = defaultSource() +
            "\n{{#*inline \"expression\"}}X{{definition.expression}}X{{/inline}}\n"
        val built = AnkiNoteBuilder.createNote(
            singleEntry(),
            format,
            AnkiNoteContext(fullQuery = "食べる"),
            emptyList(),
            templateSource = source
        )
        assertEquals("X食べるX", built.note.fields["Front"])
        assertTrue(built.errors.isEmpty())
    }

    @Test
    fun noteBuilderSurvivesBrokenTemplate() = runBlocking {
        val format = AnkiCardFormat(
            deck = "Japanese",
            model = "Basic",
            fields = mapOf("Front" to AnkiField("{expression}"))
        )
        val built = AnkiNoteBuilder.createNote(
            singleEntry(),
            format,
            AnkiNoteContext(fullQuery = "食べる"),
            emptyList(),
            templateSource = "{{#if broken}}"
        )
        assertEquals("{expression-render-error}", built.note.fields["Front"])
        assertEquals(listOf("expression"), built.errors)
    }
}
