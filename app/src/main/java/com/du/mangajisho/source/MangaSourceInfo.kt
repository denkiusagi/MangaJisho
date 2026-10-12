package com.du.mangajisho.source

/**
 * Which manga/app/page a lookup is reading, pulled straight out of the
 * foreground app's accessibility node tree — no OCR, no screenshot, no pixel
 * scraping.
 *
 * The reader app is the only reliable witness for "which chapter am I on": the
 * OCR'd page itself carries no such information, and the manga reader's own
 * database is a different process we are not allowed to read. So we read the UI
 * the reader is currently showing, which costs a single bounded walk over its
 * node tree (microseconds) rather than a capture + recognition pass.
 *
 * Every field maps 1:1 onto a Handlebars variable, so a card format can combine
 * them freely — `{{mangaTitle}} Ch.{{chapterNumber}} p.{{page}}` into one
 * `{source}` field, for instance. See the `mangaTitle` / `chapterNumber` /
 * `chapterName` / `page` / `pageCount` keys in `AnkiTemplateData`.
 *
 * Most users never write any of those markers: they put a single `{source}` in
 * their card format and let the app decide. [mangaSourceLabel] is that value —
 * it fills the `{source}` field in and decides whether the manual source prompt
 * is needed at all. See `AnkiSettings.shouldPromptSource(inApp, detectedSource)`.
 */
data class MangaSourceInfo(
    /** Id of the [SourceDetector] that produced this. */
    val integrationId: String = "",
    /** Reader app's package name, e.g. `app.komikku`. */
    val appPackage: String = "",
    /** Reader app's display name, e.g. "Komikku". */
    val appLabel: String = "",
    /** Series title exactly as the reader shows it, e.g. "Kagura Bachi". */
    val mangaTitle: String = "",
    /**
     * Chapter number exactly as displayed, without any "Ch." prefix, e.g.
     * "134". Blank when the chapter is unnumbered (a prologue, an extra).
     */
    val chapterNumber: String = "",
    /** Chapter title, when the reader shows one, e.g. "Back to the port". */
    val chapterName: String = "",
    /** 1-based page currently shown, or 0 when the reader did not say. */
    val page: Int = 0,
    /** Total pages in the chapter, or 0 when unknown. */
    val pageCount: Int = 0
) {

    /** Nothing was readable — do not treat as a source. */
    val isEmpty: Boolean
        get() = mangaTitle.isBlank() && !hasChapter && page <= 0 && pageCount <= 0

    /** True when at least the chapter could be identified. */
    val hasChapter: Boolean
        get() = chapterNumber.isNotBlank() || chapterName.isNotBlank()

    /**
     * True once the series, the chapter and the page are all known. Drives the
     * retry in [SourceManager]: the reader shows the page counter and the
     * title bar at *different* times, so a complete read needs both states.
     */
    val isComplete: Boolean
        get() = mangaTitle.isNotBlank() && hasChapter && page > 0

    /**
     * Human-readable chapter: "Ch.134", "Ch.134 - Back to the port", or the
     * bare chapter name for an unnumbered chapter.
     */
    val chapterLabel: String
        get() = when {
            chapterNumber.isBlank() -> chapterName
            chapterName.isBlank() -> CHAPTER_PREFIX + chapterNumber
            else -> CHAPTER_PREFIX + chapterNumber + NAME_SEPARATOR + chapterName
        }

    /** "8", "8/16" or blank when the page is unknown. */
    val pageLabel: String
        get() = when {
            page <= 0 -> ""
            pageCount > 0 -> "$page/$pageCount"
            else -> page.toString()
        }

    /** One-line "Kagura Bachi - Ch.134 - 8/16" summary for the preview popup. */
    val summary: String
        get() = listOf(mangaTitle, chapterLabel, pageLabel)
            .filter { it.isNotBlank() }
            .joinToString(SUMMARY_SEPARATOR)

    /**
     * The one-line source a card wants, built by [mangaSourceLabel] from this
     * result's title and chapter.
     */
    val sourceLabel: String
        get() = mangaSourceLabel(mangaTitle, chapterNumber)

    /**
     * Fills this result's blanks from [other] and keeps everything already
     * known. Used to stitch together the halves of a read that needed the
     * reader's UI toggled — see [SourceManager.detect].
     */
    fun mergedWith(other: MangaSourceInfo): MangaSourceInfo = MangaSourceInfo(
        integrationId = integrationId.ifBlank { other.integrationId },
        appPackage = appPackage.ifBlank { other.appPackage },
        appLabel = appLabel.ifBlank { other.appLabel },
        mangaTitle = mangaTitle.ifBlank { other.mangaTitle },
        chapterNumber = chapterNumber.ifBlank { other.chapterNumber },
        chapterName = chapterName.ifBlank { other.chapterName },
        page = if (page > 0) page else other.page,
        pageCount = if (pageCount > 0) pageCount else other.pageCount
    )

    /** Field-by-field dump for the detection log; blanks shown as `_`. */
    fun describe(): String =
        "title='${mangaTitle.ifBlank { "_" }}' ch='${chapterNumber.ifBlank { "_" }}' " +
            "name='${chapterName.ifBlank { "_" }}' page=$page/$pageCount"

    companion object {
        /** Prefix MangaJisho adds when rendering a bare chapter number. */
        const val CHAPTER_PREFIX = "Ch."

        /** Joins a number and a chapter name in [chapterLabel]. */
        const val NAME_SEPARATOR = " - "

        private const val SUMMARY_SEPARATOR = " - "
    }
}

/**
 * The one-line source a card's `{source}` field holds: `"Kagura Bachi Ch. 134"`,
 * the bare series title for an unnumbered chapter, or blank when the reader did
 * not say what series this is.
 *
 * Takes the two flat fields rather than a [MangaSourceInfo] because the Anki
 * template data only ever holds the flattened ones — and **this is the one
 * definition of the format**: the host's prompt gate and the value rendered
 * into the note both go through it, so they cannot drift.
 *
 * The series title is required — a chapter number on its own ("Ch. 134")
 * identifies nothing once it leaves the reader, so there is nothing to put on
 * the card. The chapter *name*, the page and the reader app are deliberately
 * excluded: decorative, or they change on every page turn.
 */
fun mangaSourceLabel(mangaTitle: String, chapterNumber: String): String = when {
    mangaTitle.isBlank() -> ""
    chapterNumber.isBlank() -> mangaTitle
    else -> "$mangaTitle ${MangaSourceInfo.CHAPTER_PREFIX} $chapterNumber"
}
