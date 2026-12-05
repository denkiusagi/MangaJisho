package app.mangajisho.overlay

import app.mangajisho.anki.AnkiNoteContext
import app.mangajisho.source.MangaSourceInfo

/**
 * Builds the Anki note context for a popup lookup from the values that belong
 * to that page.
 *
 * [source] and [blockText] are parameters rather than reads of the popup's
 * live fields on purpose: the screenshot add path closes the popup before the
 * note is built, and `dismissDictionaryPopup()` clears both `popupSource` and
 * `popupBlockText`. Reading them after the close rendered an empty `{source}`
 * (and degraded `{ocr-text}`) for every card added with "close popup when
 * screenshotting" on. `PendingPopupScreenshot` captures them at tap time and
 * passes them here.
 */
internal fun buildPopupNoteContext(
    query: String,
    sentenceWithFurigana: String,
    source: MangaSourceInfo?,
    blockText: String
): AnkiNoteContext = AnkiNoteContext(
    fullQuery = query,
    sentence = query,
    sentenceWithFurigana = sentenceWithFurigana,
    // The whole OCR'd block (balloon) the lookup came from — of which
    // `{sentence}` is one sentence when the popup is in sentence units.
    // Degrades to the lookup text when there was no block structure.
    ocrText = blockText.ifBlank { query },
    mangaTitle = source?.mangaTitle.orEmpty(),
    chapterNumber = source?.chapterNumber.orEmpty(),
    chapterName = source?.chapterName.orEmpty(),
    page = source?.page ?: 0,
    pageCount = source?.pageCount ?: 0,
    readerApp = source?.appLabel.orEmpty()
)
