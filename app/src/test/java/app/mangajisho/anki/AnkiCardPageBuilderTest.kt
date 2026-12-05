package app.mangajisho.anki

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The Anki-tab detail preview hosts stored card HTML in a JavaScript-enabled
 * WebView with file access. Card fields can be authored in AnkiDroid or come
 * from an imported shared deck, so the page must strip active content exactly as
 * the duplicate preview does (see DuplicateCardPageBuilderTest) while still
 * rendering legitimate markup.
 */
class AnkiCardPageBuilderTest {

    private fun html(fields: Map<String, String>) = AnkiCardPageBuilder.build(
        record = AnkiCardRecord(noteId = 1L, expression = "", fields = fields),
        dark = false,
        backgroundHex = "#ffffff",
        textHex = "#000000",
        mutedHex = "#777777",
        borderHex = "#dddddd"
    )

    @Test
    fun scriptInAFieldIsStripped() {
        val page = html(linkedMapOf("Glossary" to "<script>alert(1)</script><p>ok</p>"))
        assertFalse(page.contains("<script>alert(1)"))
        assertFalse(page.contains("alert(1)"))
        assertTrue(page.contains("<p>ok</p>"))
    }

    @Test
    fun eventHandlersAreStripped() {
        val page = html(
            linkedMapOf(
                "Glossary" to "<img src=\"a.png\" onerror=\"evil()\">" +
                    "<b onclick=\"evil()\">x</b>"
            )
        )
        assertFalse(page.contains("onerror"))
        assertFalse(page.contains("onclick"))
        // The safe flat media filename survives (its file base is the media dir).
        assertTrue(page.contains("a.png"))
    }

    @Test
    fun javascriptUrlsAreNeutralised() {
        val page = html(linkedMapOf("Glossary" to "<a href=\"javascript:evil()\">x</a>"))
        assertFalse(page.contains("javascript:"))
    }

    @Test
    fun entityEncodedJavascriptUrlAndArbitraryFileImageAreRemoved() {
        val page = html(
            linkedMapOf(
                "Glossary" to "<a href=\"java&#x73;cript:evil()\">x</a>" +
                    "<img src=\"file:///data/data/private.png\">" +
                    "<img src=\"../private.png\">"
            )
        )
        assertFalse(page.contains("javascript:"))
        assertFalse(page.contains("file:///"))
        assertFalse(page.contains("../private.png"))
        assertTrue(page.contains(">x</a>"))
    }

    @Test
    fun plainTextWithAngleBracketsIsEscaped() {
        val page = html(linkedMapOf("Symbol" to "a < b & c"))
        assertTrue(page.contains("a &lt; b &amp; c"))
        assertFalse(page.contains("a < b"))
    }

    @Test
    fun legitimateMarkupSurvives() {
        val page = html(
            linkedMapOf(
                "Reading" to "<ruby>食<rt>た</rt></ruby>",
                "Picture" to "<img src=\"shot.jpg\" />"
            )
        )
        assertTrue(page.contains("<ruby>食<rt>た</rt></ruby>"))
        assertTrue(page.contains("<img src=\"shot.jpg\""))
    }

    @Test
    fun theImageTapRelayScriptIsStillPresent() {
        // The preview's own script (not a card field) drives image taps; the
        // sanitisation must not remove it.
        val page = html(linkedMapOf("Expression" to "食べる"))
        assertTrue(page.contains(AnkiCardPageBuilder.IMAGE_OPEN_URL))
        assertTrue(page.contains("addEventListener('click'"))
    }
}
