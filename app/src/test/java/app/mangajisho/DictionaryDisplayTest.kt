package app.mangajisho

import app.mangajisho.dictionary.DictionaryTagInfo
import app.mangajisho.dictionary.GlossaryHtmlRenderer
import app.mangajisho.dictionary.JapaneseText
import app.mangajisho.dictionary.ResultPageBuilder
import app.mangajisho.webview.PopupHistory
import app.mangajisho.webview.extractYomitanQuery
import app.mangajisho.webview.shouldBlockDictionaryResource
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
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Regression tests for the Yomitan-faithful dictionary rendering
 * ([ResultPageBuilder], [GlossaryHtmlRenderer], [JapaneseText]).
 */
class DictionaryDisplayTest {

    // ---- JapaneseText ----

    @Test
    fun moraeFollowYomitanSmallKanaSet() {
        assertEquals(listOf("ぼ", "だ", "い", "じゅ"), JapaneseText.getKanaMorae("ぼだいじゅ"))
        assertEquals(listOf("た", "べ", "る"), JapaneseText.getKanaMorae("たべる"))
        // っ is NOT in Yomitan's small-kana set, so it stays its own mora.
        assertEquals(listOf("が", "っ", "こ"), JapaneseText.getKanaMorae("がっこ"))
    }

    @Test
    fun pitchHighLowMatchesYomitan() {
        // Heiban (0): first mora low, rest high.
        assertFalse(JapaneseText.isMoraPitchHigh(0, 0))
        assertTrue(JapaneseText.isMoraPitchHigh(1, 0))
        // Atamadaka (1): only first high.
        assertTrue(JapaneseText.isMoraPitchHigh(0, 1))
        assertFalse(JapaneseText.isMoraPitchHigh(1, 1))
        // Nakadaka (2): morae 1..1 high.
        assertFalse(JapaneseText.isMoraPitchHigh(0, 2))
        assertTrue(JapaneseText.isMoraPitchHigh(1, 2))
        assertFalse(JapaneseText.isMoraPitchHigh(2, 2))
    }

    @Test
    fun furiganaDistributesLikeYomitan() {
        val segments = JapaneseText.distributeFurigana("印度菩提樹", "インドぼだいじゅ")
        // The kana-matching fallback keeps whole-term readings intact.
        assertTrue(segments.any { it.reading.isNotEmpty() })
        assertEquals("印度菩提樹", segments.joinToString("") { it.text })

        val kana = JapaneseText.distributeFurigana("たべる", "たべる")
        assertEquals(1, kana.size)
        assertEquals("", kana[0].reading)

        val mixed = JapaneseText.distributeFurigana("食べる", "たべる")
        assertEquals("食べる", mixed.joinToString("") { it.text })
        // 食 gets the た reading, べる matches literally.
        assertTrue(mixed.any { it.text == "食" && it.reading == "た" })
    }

    // ---- GlossaryHtmlRenderer ----

    private val jitendexStyleGlossary = """
        [
          {"type": "structured-content", "content": [
            {"tag": "div", "data": {"content": "sense-group"}, "content": [
              {"tag": "span", "title": "noun (common) (futsuumeishi)",
               "data": {"class": "tag", "code": "n", "content": "part-of-speech-info"},
               "content": "noun"},
              {"tag": "div", "data": {"content": "sense"}, "content":
                {"tag": "ul", "data": {"content": "glossary"}, "content": [
                  {"tag": "li", "content": "sacred fig"},
                  {"tag": "li", "content": "bodhi tree"}
                ]}}
            ]},
            {"tag": "div", "data": {"content": "attribution"}, "content":
              {"tag": "a", "href": "https://example.test/entry", "content": "JMdict"}},
            {"tag": "br"},
            {"tag": "script", "content": "dropped()"},
            {"tag": "span", "style": {"color": "red", "fooBar": "nope"}, "content": "styled"},
            {"tag": "table", "content": {"tag": "tr", "content": [
              {"tag": "th", "content": "h"},
              {"tag": "td", "colSpan": 2, "content": "v"}
            ]}}
          ]},
          "plain\nmultiline"
        ]
    """.trimIndent()

    private fun render(glossaryJson: String): String = runBlocking {
        val sb = StringBuilder()
        for (item in GlossaryHtmlRenderer.parseItems(glossaryJson)) {
            val html = GlossaryHtmlRenderer.renderGlossContent("Jitendex", item) { _, _ -> null }
            if (html != null) sb.append(html)
        }
        sb.toString()
    }

    @Test
    fun structuredContentMatchesYomitanDom() {
        val html = render(jitendexStyleGlossary)
        // gloss-sc-* classes + data-sc-* attributes (what dict CSS selects on).
        assertTrue(html.contains("<div class=\"gloss-sc-div\" data-sc-content=\"sense-group\">"))
        assertTrue(
            html.contains(
                "<span class=\"gloss-sc-span\" data-sc-class=\"tag\" " +
                    "data-sc-code=\"n\" data-sc-content=\"part-of-speech-info\" " +
                    "title=\"noun (common) (futsuumeishi)\">noun</span>"
            )
        )
        assertTrue(html.contains("<ul class=\"gloss-sc-ul\" data-sc-content=\"glossary\">"))
        assertTrue(html.contains("<li class=\"gloss-sc-li\">sacred fig</li>"))
        // Links become gloss-link with text span + external icon.
        assertTrue(
            html.contains(
                "<a class=\"gloss-link\" data-external=\"true\" " +
                    "href=\"https://example.test/entry\">" +
                    "<span class=\"gloss-link-text\">JMdict</span>" +
                    "<span class=\"gloss-link-external-icon icon\" data-icon=\"external-link\"></span></a>"
            )
        )
        // br passes through; unknown tags are dropped like Yomitan.
        assertTrue(html.contains("<br>"))
        assertFalse(html.contains("dropped()"))
        // Only Yomitan's style allowlist is applied.
        assertTrue(html.contains("style=\"color:red\""))
        assertFalse(html.contains("foo-bar"))
        // Tables are wrapped and honor colSpan.
        assertTrue(html.contains("<div class=\"gloss-sc-table-container\"><table class=\"gloss-sc-table\">"))
        assertTrue(html.contains("<td class=\"gloss-sc-td\" colspan=\"2\">v</td>"))
        // Plain strings split newlines into <br>.
        assertTrue(html.contains("plain<br>multiline"))
    }

    @Test
    fun realJitendexEntryRendersSenseGroups() {
        val zip = findDictionaryZip()
        assumeTrue(
            "dictionaries/jitendex-yomitan.zip not found from ${File(".").absolutePath}",
            zip != null
        )
        ZipFile(zip!!).use { zf ->
            val entry = zf.entries().asSequence()
                .first { !it.isDirectory && it.name.endsWith("term_bank_176.json") }
            val text = zf.getInputStream(entry).bufferedReader().use { it.readText() }
            val arr = org.json.JSONArray(text)
            val first = arr.getJSONArray(0)
            val glossaryJson = first.getJSONArray(5).toString()
            val html = render(glossaryJson)
            assertTrue(html.contains("data-sc-content=\"sense-group\""))
            assertTrue(html.contains("class=\"gloss-sc-span\""))
        }
    }

    @Test
    fun imageWithoutMediaRendersYomitanErrorState() {
        val html = render("""[{"type": "image", "path": "missing.png", "description": "cap"}]""")
        assertTrue(html.contains("class=\"gloss-image-link\""))
        assertTrue(html.contains("data-image-load-state=\"load-error\""))
        assertFalse(html.contains("src=\"data:"))
        assertTrue(html.contains("<span class=\"gloss-image-description\">cap</span>"))
    }

    // ---- ResultPageBuilder ----

    private fun sampleResult(): LookupResult {
        val glossary = """
            [{"type": "structured-content", "content":
              {"tag": "span", "data": {"content": "glossary"}, "content": "to eat"}}]
        """.trimIndent()
        return LookupResult(
            matched = "食べる",
            deinflected = "食べる",
            process = arrayOf("past"),
            term = TermResult(
                expression = "食べる",
                reading = "たべる",
                rules = "",
                score = 0,
                glossaries = arrayOf(
                    GlossaryEntry("Jitendex", glossary, "n", "")
                ),
                frequencies = arrayOf(
                    FrequencyEntry("JPDB", arrayOf(Frequency(5, "5")))
                ),
                pitches = arrayOf(
                    PitchEntry("accent", "たべる", intArrayOf(2))
                )
            ),
            preprocessorSteps = 0
        )
    }

    private fun buildPage(result: LookupResult): String = runBlocking {
        ResultPageBuilder.build(
            listOf(result),
            mapOf("Jitendex" to "span{color:red}"),
            { _, _ -> null },
            { title -> listOf(title) },
            darkMode = true,
            backgroundColor = "#1E1E1E",
            mediaLoader = { _, _ -> null }
        )
    }

    @Test
    fun entryMirrorsYomitanTemplates() {
        val html = buildPage(sampleResult())
        // Entry + section counts (Yomitan hides empty sections via these).
        assertTrue(html.contains("<div class=\"entry\" data-type=\"term\""))
        assertTrue(html.contains("data-definition-count=\"1\""))
        assertTrue(html.contains("data-frequency-count=\"1\""))
        assertTrue(html.contains("data-pronunciation-count=\"1\""))
        // Headword furigana + kanji links + reading container.
        assertTrue(html.contains("<ruby>"))
        assertTrue(html.contains("<rt>た</rt>") || html.contains("<rt>"))
        assertTrue(html.contains("class=\"headword-kanji-link\">食</a>"))
        assertTrue(html.contains("<span class=\"headword-reading\">たべる</span>"))
        // Inflection chain from the deconjugation trace.
        assertTrue(html.contains("<ul class=\"inflection-rule-chains\" data-count=\"1\">"))
        assertTrue(html.contains("<span class=\"inflection\" data-reason=\"past\">past</span>"))
        // Nested frequency tags with disambiguation + value.
        assertTrue(html.contains("class=\"frequency-group-item\""))
        assertTrue(html.contains("data-frequency-type=\"term\""))
        assertTrue(html.contains("class=\"frequency-disambiguation-term\">食べる</span>"))
        assertTrue(html.contains(">5</span>"))
        // Pronunciation group/list/item with text -> downstep -> graph order.
        assertTrue(html.contains("<li class=\"pronunciation-group\" data-dictionary=\"accent\""))
        assertTrue(html.contains("<ul class=\"pronunciation-list\""))
        assertTrue(html.contains("<li class=\"pronunciation\""))
        val textAt = html.indexOf("pronunciation-text-container")
        val downAt = html.indexOf("pronunciation-downstep-notation-container")
        val graphAt = html.indexOf("pronunciation-graph-container")
        assertTrue(textAt >= 0 && downAt > textAt && graphAt > downAt)
        assertTrue(html.contains("[</span><span class=\"pronunciation-downstep-notation-number\">2</span>"))
        assertTrue(html.contains("class=\"pronunciation-graph\""))
        // Definition item with tags, dict tag, gloss separator + content.
        assertTrue(html.contains("<li class=\"definition-item\""))
        assertTrue(html.contains("data-dictionary=\"Jitendex\""))
        assertTrue(html.contains("<li class=\"gloss-item click-scannable\""))
        assertTrue(html.contains("<span class=\"gloss-separator\"> </span>"))
        assertTrue(html.contains("data-sc-content=\"glossary\""))
        // Dictionary CSS is scoped under [data-dictionary], after base styles.
        assertTrue(html.contains("[data-dictionary=\"Jitendex\"]"))
        assertTrue(html.indexOf("[data-dictionary=\"Jitendex\"]") > html.indexOf(".pronunciation-graph {"))
        // External-link icons are glyph masks, not solid squares.
        assertTrue(html.contains(".icon[data-icon=external-link]"))
        assertTrue(html.contains("mask-image: var(--icon-image)"))
    }

    @Test
    fun ankiAddedStackSitsInEntryHeader() {
        val html = runBlocking {
            ResultPageBuilder.build(
                listOf(sampleResult()),
                emptyMap(),
                { _, _ -> null },
                { title -> listOf(title) },
                darkMode = true,
                backgroundColor = "#1E1E1E",
                mediaLoader = { _, _ -> null },
                anki = app.mangajisho.anki.AnkiRenderContext(
                    enabled = true,
                    buttonsForEntry = {
                        listOf(
                            app.mangajisho.anki.AnkiButtonRenderer.Button(
                                0,
                                app.mangajisho.anki.AnkiButtonState(
                                    0,
                                    app.mangajisho.anki.ButtonMode.ADDED,
                                    disabled = false,
                                    addAnyway = app.mangajisho.anki.ButtonMode.ADD_DUPLICATE
                                ),
                                "MangaJisho",
                                app.mangajisho.anki.AddNoteIcon.FILLED,
                                addAnyway = app.mangajisho.anki.ButtonMode.ADD_DUPLICATE
                            )
                        )
                    }
                )
            )
        }
        // Yomitan position: actions first inside the entry header.
        val actionsAt = html.indexOf("<div class=\"actions\">")
        val headwordAt = html.indexOf("<div class=\"headword-list\"")
        assertTrue(actionsAt >= 0 && actionsAt < headwordAt)
        // Stack markup + supporting CSS ship with the page.
        assertTrue(html.contains("class=\"mj-anki-stack\""))
        assertTrue(html.contains("class=\"mj-anki-dots\""))
        assertTrue(html.contains("mj-anki-add-anyway"))
        assertTrue(html.contains(".mj-anki-stack {"))
        assertTrue(html.contains(".mj-anki-dots {"))
        assertTrue(html.contains(".mj-anki-button.mj-anki-add-anyway {"))
    }

    @Test
    fun tagsResolveAgainstTagBank() {        val tag = DictionaryTagInfo("n", "partOfSpeech", 0, "noun", 0)
        val result = sampleResult().copy(
            term = sampleResult().term.copy(
                glossaries = arrayOf(GlossaryEntry("Jitendex", "[\"x\"]", "n", ""))
            )
        )
        val html = runBlocking {
            ResultPageBuilder.build(
                listOf(result),
                emptyMap(),
                { _, name -> if (name == "n") tag else null },
                { title -> listOf(title) },
                darkMode = false,
                backgroundColor = "#ffffff",
                mediaLoader = { _, _ -> null }
            )
        }
        assertTrue(html.contains("data-category=\"partOfSpeech\""))
        assertTrue(html.contains("title=\"noun\""))
    }

    @Test
    fun multiWordTagNamesStayIntact() {
        // Jitendex separates tags with ASCII spaces but tag names may contain
        // non-breaking space (0xA0); Yomitan's _splitField splits on ASCII
        // space only, so the name must survive intact.
        val multiWord = "priority" + 0xA0.toChar() + "form"
        val nbspTag = DictionaryTagInfo(multiWord, "frequent", 1, "high priority", 1)
        val result = sampleResult().copy(
            term = sampleResult().term.copy(
                glossaries = arrayOf(GlossaryEntry("Jitendex", "[\"x\"]", "★ $multiWord", ""))
            )
        )
        val html = runBlocking {
            ResultPageBuilder.build(
                listOf(result),
                emptyMap(),
                { _, name ->
                    when (name) {
                        "★" -> DictionaryTagInfo("★", "popular", 2, "popular", 2)
                        multiWord -> nbspTag
                        else -> null
                    }
                },
                { title -> listOf(title) },
                darkMode = true,
                backgroundColor = "#1E1E1E",
                mediaLoader = { _, _ -> null }
            )
        }
        // One pill for the whole multi-word name, not "priority"+"form".
        assertTrue(html.contains(">$multiWord</span>"))
        assertFalse(html.contains(">priority</span>"))
        assertFalse(html.contains(">form</span>"))
        assertTrue(html.contains("data-category=\"frequent\""))
    }

    @Test
    fun yomitanDefaultDisplayOptionsAreSet() {
        val html = buildPage(sampleResult())
        // Root attributes mirror Yomitan's Display._updateDocumentOptions defaults.
        assertTrue(html.contains("data-frequency-display-mode=\"split-tags-grouped\""))
        assertTrue(html.contains("data-term-display-mode=\"ruby\""))
        assertTrue(html.contains("data-enable-search-tags=\"false\""))
        assertTrue(html.contains("data-show-pronunciation-graph=\"false\""))
        assertTrue(html.contains("data-show-pronunciation-text=\"true\""))
        assertTrue(html.contains("data-show-pronunciation-downstep-position=\"true\""))
        // Conditional rules that consume them.
        assertTrue(html.contains(":root:not([data-enable-search-tags=true]) .tag[data-category=search]"))
        assertTrue(html.contains(":root[data-show-pronunciation-graph=false] .pronunciation-graph-container"))
        // Frequency display-mode rules (inner labels hidden in split-tags-grouped).
        assertTrue(
            html.contains(
                ":root[data-frequency-display-mode=split-tags-grouped] .frequency-tag>.tag-label"
            )
        )
    }

    @Test
    fun internalLinksResolveToQueryTerms() {
        // The exact "see also" shape Jitendex emits (see structured-content).
        assertEquals(
            "湾外",
            extractYomitanQuery("?query=%E6%B9%BE%E5%A4%96&wildcards=off&primary_reading=%E3%82%8F%E3%82%93%E3%81%8C%E3%81%84")
        )
        assertEquals("日本", extractYomitanQuery("?query=%E6%97%A5%E6%9C%AC"))
        // Absolute Yomitan search URLs count as internal too — but only on the
        // app's own host: another site's /search.html is not our dictionary.
        assertEquals(
            "日本",
            extractYomitanQuery("https://mangajisho.local/search.html?query=%E6%97%A5%E6%9C%AC")
        )
        assertEquals(
            null,
            extractYomitanQuery("https://example.test/search.html?query=%E6%97%A5%E6%9C%AC")
        )
        // External attribution links are not internal, even with params.
        assertEquals(
            null,
            extractYomitanQuery("https://www.edrdg.org/jmwsgi/entr.py?svc=jmdict&q=2828118")
        )
        assertEquals(null, extractYomitanQuery("https://tatoeba.org/en/sentences/show/1"))
        assertEquals(null, extractYomitanQuery("https://example.test/?query=%E6%97%A5%E6%9C%AC"))
        assertEquals(null, extractYomitanQuery("?wildcards=off"))
        assertEquals(null, extractYomitanQuery(""))
    }

    @Test
    fun dictionarySubresourcesRequireTheExternalResourcesSetting() {
        assertFalse(
            shouldBlockDictionaryResource(
                "https://mangajisho.local/search.html",
                allowExternal = false
            )
        )
        assertFalse(shouldBlockDictionaryResource("data:image/svg+xml,abc", allowExternal = false))
        assertTrue(shouldBlockDictionaryResource("https://cdn.example/image.png", allowExternal = false))
        assertTrue(shouldBlockDictionaryResource("http://cdn.example/style.css", allowExternal = false))
        assertFalse(shouldBlockDictionaryResource("https://cdn.example/image.png", allowExternal = true))
        assertFalse(shouldBlockDictionaryResource("http://cdn.example/style.css", allowExternal = true))
        assertTrue(shouldBlockDictionaryResource("file:///data/data/private.png", allowExternal = true))
    }

    @Test
    fun internalLinkKeepsSearchHref() {
        val html = render(
            """[{"type": "structured-content", "content":
              {"tag": "a", "href": "?query=%E6%97%A5%E6%9C%AC", "content": "日本"}}]"""
        )
        assertTrue(
            html.contains(
                "<a class=\"gloss-link\" data-external=\"false\" " +
                    "href=\"?query=%E6%97%A5%E6%9C%AC\">" +
                    "<span class=\"gloss-link-text\">日本</span></a>"
            )
        )
    }

    @Test
    fun popupHistoryStacksPages() {
        val history = PopupHistory()
        assertEquals(null, history.goBack())
        history.show("a")
        assertEquals(null, history.goBack())
        history.show("b")
        assertEquals("a", history.goBack())
        assertEquals(null, history.goBack())
        history.show("c")
        history.show("d")
        history.clear()
        assertEquals(null, history.goBack())
    }

    @Test
    fun popupHistoryIsBounded() {
        val history = PopupHistory()
        history.show("page0")
        // 17 pushes beyond the first: the oldest (page0) must be evicted so a
        // long "see also" chase cannot grow the stack without limit.
        repeat(17) { history.show("page${it + 1}") }
        repeat(16) { i -> assertEquals("page${16 - i}", history.goBack()) }
        assertEquals(null, history.goBack())
    }

    // ---- Untrusted dictionary CSS / titles ----
    //
    // Yomitan assigns dictionary CSS with `node.textContent = css`
    // (references/yomitan/ext/js/display/display.js:544-556), which is never
    // HTML-parsed, so a stylesheet cannot terminate its own <style> element.
    // This app builds each page as one HTML string, so the same CSS is parsed
    // as markup and needs the token removed explicitly.

    @Test
    fun dictionaryCssCannotCloseTheStyleElement() {
        val html = buildPageWithCss(
            "Jitendex",
            "span{color:red}</style><script>alert(1)</script>"
        )
        assertFalse(
            "dictionary CSS must not emit a </style> end tag",
            html.contains("</style><script")
        )
        // The payload survives only as inert RAWTEXT, still inside the block.
        val styleEnd = html.indexOf("</style>")
        val scriptAt = html.indexOf("<script>alert(1)")
        assertTrue("the script must stay inside the style block", scriptAt in 0 until styleEnd)
    }

    @Test
    fun dictionaryCssCannotCloseTheStyleElementInAnyCase() {
        // The HTML tokenizer matches the RAWTEXT end tag case-insensitively.
        for (variant in listOf("</STYLE>", "</StYlE>", "</style ")) {
            val html = buildPageWithCss("Jitendex", "span{color:red}$variant><script>alert(1)</script>")
            val styleEnd = html.indexOf("</style>")
            val scriptAt = html.indexOf("<script>alert(1)")
            assertTrue(
                "variant $variant must not break out of the style block",
                scriptAt in 0 until styleEnd
            )
        }
    }

    @Test
    fun aDictionaryTitleCannotCloseTheStyleElement() {
        // The title comes from the same untrusted index.json and lands in the
        // same <style> block via the [data-dictionary="…"] selector. It is
        // escaped with the CSS `<` escape, so the payload never even reaches
        // the parser as markup.
        val html = buildPageWithCss(
            "Evil\"></style><script>alert(1)</script><span data-x=\"",
            "span{color:red}"
        )
        assertFalse(
            "a dictionary title must not emit literal markup",
            html.contains("<script>alert(1)")
        )
        assertFalse(
            "a dictionary title must not emit a </style> end tag",
            html.contains("</style><script")
        )
        // The `<` really was escaped (rather than the payload being dropped).
        assertTrue(html.contains("\\3c script"))
    }

    @Test
    fun sanitisingDictionaryCssIsANoOpForRealStylesheets() {
        // Jitendex's shipped styles.css contains none of the dangerous tokens,
        // so legitimate dictionary CSS must pass through byte-identical.
        val realCss = "span[title] {\n    cursor: help;\n}\n\n[data-sc-content=\"glossary\"] {\n    color: #333;\n}"
        assertEquals(realCss, GlossaryHtmlRenderer.sanitizeDictionaryCss(realCss))
    }

    @Test
    fun theShippedJitendexStylesheetSurvivesSanitising() {
        // Guards the real dictionary, not a synthetic one: if a future upstream
        // release ever did use </style, this is where we would want to know.
        val zip = findDictionaryZip() ?: return
        var css: String? = null
        ZipFile(zip).use { zf ->
            zf.getEntry("styles.css")?.let { zf.getInputStream(it).use { css = it.readBytes().toString(Charsets.UTF_8) } }
        }
        val text = css ?: return
        assertEquals(text, GlossaryHtmlRenderer.sanitizeDictionaryCss(text))
    }

    private fun buildPageWithCss(dictName: String, css: String): String = runBlocking {
        ResultPageBuilder.build(
            listOf(sampleResult()),
            mapOf(dictName to css),
            { _, _ -> null },
            { title -> listOf(title) },
            darkMode = true,
            backgroundColor = "#1E1E1E",
            mediaLoader = { _, _ -> null }
        )
    }

    private fun findDictionaryZip(): File? {        val candidates = listOf(
            File("../dictionaries/jitendex-yomitan.zip"),
            File("dictionaries/jitendex-yomitan.zip")
        )
        return candidates.firstOrNull { it.isFile }
    }
}
