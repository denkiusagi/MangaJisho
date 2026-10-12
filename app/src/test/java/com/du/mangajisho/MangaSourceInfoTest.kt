package com.du.mangajisho.source

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * [MangaSourceInfo.sourceLabel] is what a card's `{source}` field renders itself
 * from, and what tells the app it does not have to ask the user. A card format
 * only ever contains `{source}`, so this value is the whole feature.
 */
class MangaSourceInfoTest {

    @Test
    fun titleAndChapterBecomeOneLine() {
        assertEquals(
            "Kagura Bachi Ch. 134",
            MangaSourceInfo(mangaTitle = "Kagura Bachi", chapterNumber = "134").sourceLabel
        )
    }

    @Test
    fun aTitleAloneIsStillASource() {
        assertEquals("Kagura Bachi", MangaSourceInfo(mangaTitle = "Kagura Bachi").sourceLabel)
    }

    /**
     * A chapter number on its own identifies nothing once it leaves the reader,
     * so there is nothing worth putting on the card — and nothing that could
     * replace the prompt either.
     */
    @Test
    fun aChapterWithoutATitleIsNotASource() {
        assertEquals("", MangaSourceInfo(chapterNumber = "134").sourceLabel)
        assertEquals(
            "",
            MangaSourceInfo(chapterNumber = "134", chapterName = "Back to the port").sourceLabel
        )
    }

    @Test
    fun nothingDetectedIsBlank() {
        assertEquals("", MangaSourceInfo().sourceLabel)
        // What a non-reader app, or a page count alone, comes back as.
        assertEquals("", MangaSourceInfo(page = 8, pageCount = 16).sourceLabel)
    }

    /** The chapter *name* is decorative and spelled differently per reader. */
    @Test
    fun theChapterNameIsNotPartOfTheSource() {
        assertEquals(
            "Kagura Bachi Ch. 134",
            MangaSourceInfo(
                mangaTitle = "Kagura Bachi",
                chapterNumber = "134",
                chapterName = "Back to the port"
            ).sourceLabel
        )
    }

    /** Non-numeric chapter spellings pass through the reader verbatim. */
    @Test
    fun anUnusualChapterNumberIsKeptAsIs() {
        assertEquals(
            "Kagura Bachi Ch. 12.5",
            MangaSourceInfo(mangaTitle = "Kagura Bachi", chapterNumber = "12.5").sourceLabel
        )
        assertEquals(
            "Kagura Bachi Ch. Extras",
            MangaSourceInfo(mangaTitle = "Kagura Bachi", chapterNumber = "Extras").sourceLabel
        )
    }

    @Test
    fun whitespaceOnlyValuesDoNotCountAsASource() {
        assertEquals("", MangaSourceInfo(mangaTitle = "   ").sourceLabel)
        assertEquals(
            "Kagura Bachi",
            MangaSourceInfo(mangaTitle = "Kagura Bachi", chapterNumber = "  ").sourceLabel
        )
    }

    /**
     * Detection stitches two reads of the same chapter, so the label has to be
     * built from the merged result — never from whichever half arrived first.
     */
    @Test
    fun aStitchedReadStillProducesOneLine() {
        val hiddenChrome = MangaSourceInfo(page = 8, pageCount = 16)
        val revealedChrome = MangaSourceInfo(
            integrationId = "tachiyomi_reader",
            appPackage = "app.komikku",
            appLabel = "Komikku",
            mangaTitle = "Kagura Bachi",
            chapterNumber = "134"
        )
        assertEquals(
            "Kagura Bachi Ch. 134",
            hiddenChrome.mergedWith(revealedChrome).sourceLabel
        )
    }

    /** A title-only read never grows a dangling "Ch." once the merge lands. */
    @Test
    fun mergingNeverAppendsToALabelThatIsAlreadyComplete() {
        val titleOnly = MangaSourceInfo(mangaTitle = "Kagura Bachi")
        val withChapter = MangaSourceInfo(
            mangaTitle = "Kagura Bachi",
            chapterNumber = "134"
        )
        assertEquals("Kagura Bachi Ch. 134", titleOnly.mergedWith(withChapter).sourceLabel)
        assertEquals("Kagura Bachi Ch. 134", withChapter.mergedWith(titleOnly).sourceLabel)
    }
}
