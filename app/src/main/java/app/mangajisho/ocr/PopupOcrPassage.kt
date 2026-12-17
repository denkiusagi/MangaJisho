package app.mangajisho.ocr

/**
 * The screen-selection popup reads the complete OCR result, not just its first
 * proximity-grouped block. Keep the manager's joined furigana/index maps when
 * available; without them, the raw result is already plain text.
 */
internal fun OcrResult.Success.toPopupPassage(): FuriganaSentence =
    furigana ?: FuriganaSentence.plain(text)

/**
 * Sentence navigation is useful for a camera-tapped block, but a screen
 * selection is one user-chosen passage and should remain whole in the popup.
 */
internal fun popupSentenceRanges(
    passage: FuriganaSentence,
    enableSentenceNavigation: Boolean
): List<IntRange> = when {
    passage.plain.isEmpty() -> emptyList()
    enableSentenceNavigation -> SentenceSplitter.split(passage.plain)
    else -> listOf(passage.plain.indices)
}
