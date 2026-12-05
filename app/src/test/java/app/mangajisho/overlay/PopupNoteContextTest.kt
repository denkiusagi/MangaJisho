package app.mangajisho.overlay

import app.mangajisho.source.MangaSourceInfo
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The popup screenshot add path closes the popup before the note is built, and
 * `dismissDictionaryPopup()` clears the popup's own source/block fields. The
 * note context is therefore built from values captured at tap time — these
 * tests pin that a detected source still reaches `{source}` in that case.
 */
class PopupNoteContextTest {

    private val detected = MangaSourceInfo(
        integrationId = "tachiyomi_reader",
        appPackage = "app.komikku",
        appLabel = "Komikku",
        mangaTitle = "Someone Hertz",
        chapterNumber = "5",
        page = 4,
        pageCount = 19
    )

    @Test
    fun capturedSourceStillFillsSourceAfterThePopupIsGone() {
        val context = buildPopupNoteContext(
            query = "そう",
            sentenceWithFurigana = "そう(そう)",
            source = detected,
            blockText = "そう言った"
        )

        assertEquals("", context.source)
        assertEquals("Someone Hertz", context.mangaTitle)
        assertEquals("5", context.chapterNumber)
        assertEquals(4, context.page)
        assertEquals(19, context.pageCount)
        assertEquals("Komikku", context.readerApp)
        assertEquals("そう(そう)", context.sentenceWithFurigana)
        assertEquals("Someone Hertz Ch. 5", context.resolvedSource)
    }

    @Test
    fun aTypedSourceStillWinsOverTheDetectedOne() {
        val context = buildPopupNoteContext("そう", "", detected, "そう言った")
            .copy(source = "Typed source")

        assertEquals("Typed source", context.resolvedSource)
    }

    @Test
    fun noDetectedSourceLeavesSourceBlank() {
        val context = buildPopupNoteContext("そう", "", null, "")

        assertEquals("", context.resolvedSource)
    }

    @Test
    fun capturedBlockTextIsKeptForOcrText() {
        val context = buildPopupNoteContext("そう", "", detected, "そう言った")

        assertEquals("そう言った", context.ocrText)
    }

    @Test
    fun ocrTextFallsBackToTheQueryWithoutABlock() {
        val context = buildPopupNoteContext("そう", "", null, "")

        assertEquals("そう", context.ocrText)
    }
}
