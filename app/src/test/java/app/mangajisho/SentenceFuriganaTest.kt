package app.mangajisho

import app.mangajisho.anki.AnkiNoteContext
import app.mangajisho.anki.template.AnkiTemplateEngine
import app.mangajisho.anki.template.SentenceFuriganaResolver
import app.mangajisho.anki.template.buildSentenceFuriganaEntries
import app.mangajisho.anki.template.buildTemplateData
import app.mangajisho.anki.template.renderSentenceFuriganaHtml
import app.mangajisho.anki.template.renderSentenceFuriganaPlain
import app.mangajisho.dictionary.JapaneseText
import de.manhhao.hoshi.LookupResult
import de.manhhao.hoshi.TermResult
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression tests for `{sentence-furigana}`: previously
 * `media.textFurigana` was always empty, so the markers fell back to the
 * plain sentence while Yomitan showed furigana. A fake prefix lookup stands in
 * for hoshidicts (same longest-prefix contract).
 */
class SentenceFuriganaTest {

    private val engine = AnkiTemplateEngine()

    private fun fakeHit(surface: String, reading: String) = LookupResult(
        matched = surface,
        deinflected = surface,
        process = emptyArray(),
        term = TermResult(surface, reading, "", 0, emptyArray(), emptyArray(), emptyArray()),
        preprocessorSteps = 0
    )

    private fun fakeResolver(vararg pairs: Pair<String, String>) = SentenceFuriganaResolver { remainder ->
        val key = pairs.map { it.first }
            .filter { remainder.startsWith(it) }
            .maxByOrNull { it.length }
            ?: return@SentenceFuriganaResolver null
        fakeHit(key, pairs.first { it.first == key }.second)
    }

    private fun entry(): LookupResult = fakeHit("食べる", "たべる")

    private fun context() = AnkiNoteContext(
        fullQuery = "ご飯を食べる",
        sentence = "ご飯を食べる",
        documentTitle = "MangaJisho",
        url = ""
    )

    private fun defaultSource(): String {
        val candidates = listOf(
            File("src/main/assets/anki/default-field-templates.handlebars"),
            File("app/src/main/assets/anki/default-field-templates.handlebars")
        )
        return candidates.firstOrNull { it.isFile }?.readText()
            ?: throw AssertionError("default template asset not found from ${File(".").absolutePath}")
    }

    // ---- distributeFuriganaInflected ----

    @Test
    fun inflectedFormKeepsFuriganaOnStem() {
        val segments = JapaneseText.distributeFuriganaInflected("食べる", "たべる", "食べた")
        assertEquals(
            listOf(
                JapaneseText.FuriganaSegment("食", "た"),
                JapaneseText.FuriganaSegment("べた", "")
            ),
            segments
        )
    }

    @Test
    fun stemLengthIsCodepointSafe() {
        assertEquals(2, JapaneseText.getStemLength("食べる", "食べた"))
        assertEquals(0, JapaneseText.getStemLength("", "あ"))
        assertEquals(3, JapaneseText.getStemLength("あいう", "あいうえ"))
    }

    // ---- segmentation + rendering ----

    @Test
    fun segmentsSentenceAndMergesMisses() = runBlocking {
        val resolver = fakeResolver("ご飯" to "ごはん", "食べる" to "たべる")
        val tokens = resolver.tokens("ご飯を食べる")
        assertEquals(3, tokens.size)
        assertEquals("ご飯", tokens[0].surface)
        assertEquals("ごはん", tokens[0].reading)
        // The unmatched particle merges into one ungrouped token.
        assertEquals("を", tokens[1].surface)
        assertEquals("", tokens[1].term)
        assertEquals("食べる", tokens[2].surface)
    }

    @Test
    fun htmlUsesFuriganaPerSegment() = runBlocking {
        val resolver = fakeResolver("ご飯" to "ごはん", "食べる" to "たべる")
        val tokens = resolver.tokens("ご飯を食べる")
        assertEquals(
            "<span class=\"term\">ご<ruby>飯<rt>はん</rt></ruby></span>" +
                "<span class=\"term\">を</span>" +
                "<span class=\"term\"><ruby>食<rt>た</rt></ruby>べる</span>",
            renderSentenceFuriganaHtml(tokens, null, "食べる", "たべる")
        )
    }

    @Test
    fun plainUsesBracketNotation() = runBlocking {
        val resolver = fakeResolver("ご飯" to "ごはん", "食べる" to "たべる")
        val tokens = resolver.tokens("ご飯を食べる")
        assertEquals(
            "ご 飯[はん]を 食[た]べる",
            renderSentenceFuriganaPlain(tokens, null, "食べる", "たべる")
        )
    }

    @Test
    fun readingModeConverts() = runBlocking {
        val resolver = fakeResolver("ご飯" to "ごはん")
        val tokens = resolver.tokens("ご飯")
        assertTrue(
            renderSentenceFuriganaHtml(tokens, "katakana", "", "").contains("<rt>ハン</rt>")
        )
        assertTrue(
            renderSentenceFuriganaPlain(tokens, "katakana", "", "").contains("飯[ハン]")
        )
    }

    @Test
    fun headwordOverrideWinsPerSegment() = runBlocking {
        val resolver = fakeResolver("ご飯" to "ごはん")
        val tokens = resolver.tokens("ご飯")
        // Segment text "飯" equals the override term, so its reading is replaced.
        assertTrue(
            renderSentenceFuriganaHtml(tokens, null, "飯", "めし").contains("<rt>めし</rt>")
        )
    }

    @Test
    fun inflectedSurfaceRendersThroughResolver() = runBlocking {
        val resolver = SentenceFuriganaResolver { remainder ->
            if (remainder.startsWith("食べた")) {
                LookupResult(
                    matched = "食べた",
                    deinflected = "食べる",
                    process = arrayOf("past"),
                    term = TermResult("食べる", "たべる", "", 0, emptyArray(), emptyArray(), emptyArray()),
                    preprocessorSteps = 0
                )
            } else {
                null
            }
        }
        val tokens = resolver.tokens("食べた")
        assertEquals(1, tokens.size)
        assertEquals(
            "<span class=\"term\"><ruby>食<rt>た</rt></ruby>べた</span>",
            renderSentenceFuriganaHtml(tokens, null, "食べる", "たべる")
        )
    }

    // ---- end-to-end through the real template ----

    @Test
    fun sentenceFuriganaMarkerShowsFurigana() = runBlocking {
        val resolver = fakeResolver("ご飯" to "ごはん", "食べる" to "たべる")
        val build = buildTemplateData(entry(), context(), furiganaResolver = resolver)
        val errors = mutableListOf<String>()
        val source = defaultSource()
        val html = engine.renderField("{sentence-furigana}", source, build, errors)
        assertTrue(errors.isEmpty())
        assertTrue(html.contains("<ruby>飯<rt>はん</rt></ruby>"))
        assertTrue(html.contains("<ruby>食<rt>た</rt></ruby>"))
        val plain = engine.renderField("{sentence-furigana-plain}", source, build, errors)
        assertTrue(errors.isEmpty())
        // Boundary spaces must survive the field cleanup: Anki's {{furigana:}}
        // filter takes everything before '[' as the ruby base, so gluing
        // "ご飯[はん]" would render the reading over the whole "ご飯".
        assertEquals("ご 飯[はん]を 食[た]べる", plain)
    }

    @Test
    fun noResolverFallsBackToPlainSentence() = runBlocking {
        val build = buildTemplateData(entry(), context())
        val errors = mutableListOf<String>()
        val source = defaultSource()
        assertEquals("ご飯を食べる", engine.renderField("{sentence-furigana}", source, build, errors))
        assertEquals("ご飯を食べる", engine.renderField("{sentence-furigana-plain}", source, build, errors))
        assertTrue(errors.isEmpty())
    }

    @Test
    fun entriesCoverAllReadingModes() = runBlocking {
        val resolver = fakeResolver("ご飯" to "ごはん")
        val entries = buildSentenceFuriganaEntries("ご飯", "", "", resolver)
        assertEquals(setOf(null, "hiragana", "katakana"), entries.map { it["readingMode"] }.toSet())
        assertTrue(entries.all { (it["furiganaHtml"] as String).contains("<ruby>") })
    }
}
