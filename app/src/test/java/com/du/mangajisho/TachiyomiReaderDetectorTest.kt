package com.du.mangajisho.source

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit tests for how a Tachiyomi-family reader's top bar is turned into a
 * manga / chapter / page triple.
 *
 * These are the rules most likely to break silently — a reader reorders its
 * bar, a fork writes the chapter as `Chp.12.5`, an unnumbered prologue has no
 * `Ch.` at all — and none of them need a device, because [TreeSnapshot] is
 * built here from plain data rather than from a live node tree.
 *
 * The geometry is the real shape from Komikku 1.14.1 (1440x3040): title at
 * y 112-210, chapter at y 210-280, seekbar end labels at y 2648-2704.
 */
class TachiyomiReaderDetectorTest {

    private val detector = TachiyomiReaderDetector()
    private val context = SourceContext("app.komikku", null, "Komikku")

    // ---- Matching -------------------------------------------------------

    @Test
    fun matchesOnThePagingWidgetAlone() {
        // The primary signal. Deliberately no view ids and no activity class:
        // `viewIdResourceName` comes back null throughout on some builds, and no
        // window-state event has fired if the reader was already open.
        assertTrue(detector.matches(context, snapshot(classNames = setOf("FrameLayout", "DirectionalViewPager"))))
    }

    @Test
    fun matchesOnTheUpstreamActivityClass() {
        assertTrue(
            detector.matches(
                context.copy(activityClass = "eu.kanade.tachiyomi.ui.reader.ReaderActivity"),
                snapshot()
            )
        )
    }

    @Test
    fun anUnrelatedReaderActivityDoesNotMatch() {
        // Same tail, different ancestry: some other app's `.ui.reader.ReaderActivity`.
        assertFalse(
            detector.matches(
                context.copy(activityClass = "com.other.app.ui.reader.ReaderActivity"),
                snapshot()
            )
        )
    }

    @Test
    fun aPlainSettingsListDoesNotMatch() {
        assertFalse(
            detector.matches(
                context,
                snapshot(texts = listOf(node("Density", 200), node("Dark theme", 300)))
            )
        )
    }

    // ---- Hidden chrome: only the page counter survives --------------------

    @Test
    fun hiddenChromeYieldsOnlyThePage() {
        // This is the whole point of the reveal: with the bar hidden, the page
        // counter is the single text left in the tree.
        val read = detector.read(context, snapshot(texts = listOf(node("8 / 16", 2991))))
        assertEquals(8, read.infoOrEmpty.page)
        assertEquals(16, read.infoOrEmpty.pageCount)
        assertEquals("", read.infoOrEmpty.mangaTitle)
        assertFalse(read.infoOrEmpty.hasChapter)
    }

    // ---- Visible chrome: title + chapter ----------------------------------

    @Test
    fun readsTitleAndChapterFromTheTopBar() {
        val read = detector.read(context, snapshot(texts = chromeShowing())).infoOrEmpty
        assertEquals("Kagura Bachi", read.mangaTitle)
        assertEquals("134", read.chapterNumber)
        assertEquals("", read.chapterName)
        assertEquals(16, read.pageCount)
        // The visible bar shows the chapter length twice, never the current
        // page — so page stays 0 and the merge with the hidden pass supplies it.
        assertEquals(0, read.page)
    }

    @Test
    fun readsTheChapterNameWhenTheReaderShowsOne() {
        val read = detector.read(
            context,
            snapshot(
                texts = listOf(
                    node("Kagura Bachi", 112, 210),
                    node("Ch.134 - Back to the port", 210, 280),
                    node("16", 2648, 2704)
                )
            )
        ).infoOrEmpty
        assertEquals("134", read.chapterNumber)
        assertEquals("Back to the port", read.chapterName)
        assertEquals("Ch.134 - Back to the port", read.chapterLabel)
    }

    @Test
    fun anUnnumberedChapterFallsBackToItsTitle() {
        // A prologue has no number, so these readers label it with its title.
        // The discriminator is that a hidden bar leaves only the page counter,
        // which is filtered out — leaving fewer than two texts to pair up.
        val read = detector.read(
            context,
            snapshot(
                texts = listOf(
                    node("Kagura Bachi", 112, 210),
                    node("Prologue", 210, 280)
                )
            )
        ).infoOrEmpty
        assertEquals("Kagura Bachi", read.mangaTitle)
        assertEquals("Prologue", read.chapterName)
        assertEquals("", read.chapterNumber)
    }

    // ---- The page is in the same tree, and must not be read ---------------

    /**
     * Regression, found on device: a chapter-final page literally reads
     * "Previous: Chapter 48 / Current: Chapter 49". Those are real `TextView`s
     * in the reader's window, so an unfiltered read turned them into
     * `Ch.49` with `Previous:` as the series title — and because the result
     * looked complete it never revealed the chrome, quietly handing Anki a
     * wrong source.
     */
    @Test
    fun pageContentBelowTheChromeIsNotReadAsTheChapter() {
        val read = detector.read(
            context,
            snapshot(
                texts = listOf(
                    node("Previous:", 1240),
                    node("Chapter 48", 1338),
                    node("Current:", 1604),
                    node("Chapter 49", 1702),
                    node("1 / 20", 2991)
                )
            )
        ).infoOrEmpty
        assertFalse("page text leaked in as a chapter", read.hasChapter)
        assertEquals("", read.mangaTitle)
        // The page counter is still read - it lives at the bottom, outside the
        // band, and that is exactly why the band only guards title/chapter.
        assertEquals(1, read.page)
        assertEquals(20, read.pageCount)
    }

    /** The real chrome, well inside the band, is still read. */
    @Test
    fun chromeInsideTheBandIsStillRead() {
        val read = detector.read(context, snapshot(texts = chromeShowing())).infoOrEmpty
        assertEquals("Kagura Bachi", read.mangaTitle)
        assertEquals("134", read.chapterNumber)
    }

    // ---- Chapter spellings ----------------------------------------------

    @Test
    fun acceptsTheChapterSpellingsTheseReadersUse() {
        val cases = mapOf(
            "Ch.134" to "134",
            "Ch134" to "134",
            "Chp.12.5" to "12.5",
            "Chapter 7" to "7",
            "#99" to "99",
            "ch.134" to "134"
        )
        for ((label, expected) in cases) {
            val read = detector.read(
                context,
                snapshot(texts = listOf(node("Kagura Bachi", 112, 210), node(label, 210, 280)))
            ).infoOrEmpty
            assertEquals("chapter number for '$label'", expected, read.chapterNumber)
            assertEquals("title for '$label'", "Kagura Bachi", read.mangaTitle)
        }
    }

    @Test
    fun aBareNumberIsNeverAChapter() {
        // The seekbar's end labels are bare numbers. Treating one as a chapter
        // would turn "16" into "Ch.16" for every page of every chapter.
        val read = detector.read(
            context,
            snapshot(texts = listOf(node("16", 2648, 2704), node("16", 2648, 2704)))
        )
        assertFalse(read.infoOrEmpty.hasChapter)
        assertEquals(16, read.infoOrEmpty.pageCount)
    }

    // ---- Page counter ----------------------------------------------------

    @Test
    fun readsThePageCounterInEverySpacing() {
        for (label in listOf("8 / 16", "8/16", "8 /16", "1 / 1")) {
            val read = detector.read(context, snapshot(texts = listOf(node(label, 2991)))).infoOrEmpty
            assertEquals("page for '$label'", label.substringBefore('/').trim().toInt(), read.page)
            assertEquals("total for '$label'", label.substringAfter('/').trim().toInt(), read.pageCount)
        }
    }

    @Test
    fun aMirroredCounterIsStillReadTheRightWayRound() {
        // A right-to-left fork renders total / current; the page is the smaller.
        val read = detector.read(context, snapshot(texts = listOf(node("16 / 8", 2991)))).infoOrEmpty
        assertEquals(8, read.page)
        assertEquals(16, read.pageCount)
    }

    // ---- Merging across the two passes -----------------------------------

    @Test
    fun mergingStitchesThePageAndTheTitleTogether() {
        val hidden = detector.read(context, snapshot(texts = listOf(node("8 / 16", 2991)))).infoOrEmpty
        val visible = detector.read(context, snapshot(texts = chromeShowing())).infoOrEmpty
        val merged = hidden.mergedWith(visible)
        assertTrue(merged.isComplete)
        assertEquals("Kagura Bachi", merged.mangaTitle)
        assertEquals("134", merged.chapterNumber)
        assertEquals(8, merged.page)
        assertEquals(16, merged.pageCount)
        assertEquals("Kagura Bachi - Ch.134 - 8/16", merged.summary)
    }

    @Test
    fun mergingNeverOverwritesWhatIsAlreadyKnown() {
        val first = MangaSourceInfo(mangaTitle = "Kagura Bachi", page = 8)
        val second = MangaSourceInfo(mangaTitle = "Wrong", page = 99)
        val merged = first.mergedWith(second)
        assertEquals("Kagura Bachi", merged.mangaTitle)
        assertEquals(8, merged.page)
    }

    // ---- Empty / unrelated windows ---------------------------------------

    @Test
    fun anEmptyTreeReadsNothing() {
        val read = detector.read(context, snapshot())
        assertEquals(MangaSourceInfo(), read.infoOrEmpty)
    }

    // ---- Tap gating (canReveal) --------------------------------------------

    @Test
    fun refusesToTapAReaderScreenWithNoEvidenceAtAll() {
        // The library screen: same app, a ViewPager, but the activity is the
        // library and the tree has no page counter and no chapter. Tapping here
        // would open a manga instead of revealing the chapter title.
        val libraryContext = context.copy(
            activityClass = "eu.kanade.tachiyomi.ui.library.LibraryActivity"
        )
        assertFalse(detector.canReveal(libraryContext, MangaSourceInfo()))
    }

    @Test
    fun allowsTapWhenThePageCounterIsPresentButTheActivityClassIsMissing() {
        // Cold start: the service bound before any window-state event fired, so
        // there is no cached activity class. The persistent `10 / 20` bar is
        // enough on its own.
        val hidden = context.copy(activityClass = null)
        assertTrue(
            detector.canReveal(hidden, MangaSourceInfo(page = 10, pageCount = 20))
        )
    }

    @Test
    fun allowsTapOnTheReaderActivityEvenWhenTheTreeIsEmpty() {
        // The other half of the cold-start pair: the page counter was hidden in
        // the reader's settings, but the activity still proves where we are.
        val hidden = context.copy(
            activityClass = "eu.kanade.tachiyomi.ui.reader.ReaderActivity"
        )
        assertTrue(detector.canReveal(hidden, MangaSourceInfo()))
    }

    @Test
    fun allowsTapWhenAChapterWasAlreadyFound() {
        assertTrue(
            detector.canReveal(
                context.copy(activityClass = null),
                MangaSourceInfo(mangaTitle = "Kagura Bachi", chapterNumber = "134", pageCount = 16)
            )
        )
    }

    @Test
    fun refusesTapInAnUnrelatedAppThatOnlyLooksLikeAReader() {
        // Structural match alone is not enough to authorise a tap: a generic
        // tabbed UI also has a ViewPager.
        val tabbed = SourceContext("com.example.browser", null, "Browser")
        assertFalse(detector.canReveal(tabbed, MangaSourceInfo()))
    }

    // ---- Helpers ---------------------------------------------------------

    /** The reader's chrome as it appears on device: title, chapter, two totals. */
    private fun chromeShowing() = listOf(
        node("16", 2648, 2704),
        node("Ch.134", 210, 280),
        node("Kagura Bachi", 112, 210),
        node("16", 2648, 2704)
    )

    private fun node(text: String, top: Int, bottom: Int = top + 98) = TextNode(text, top, bottom)

    /** The emulator's screen, so the positional band is exercised for real. */
    private companion object {
        const val SCREEN_HEIGHT = 3040
    }

    private fun snapshot(
        texts: List<TextNode> = emptyList(),
        classNames: Set<String> = emptySet(),
        windowHeight: Int = SCREEN_HEIGHT
    ) = TreeSnapshot(
        texts = texts,
        viewIds = emptySet(),
        classNames = classNames,
        nodeCount = texts.size,
        windowHeight = windowHeight,
        truncated = false,
        outline = emptyList()
    )
}