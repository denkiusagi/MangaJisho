package app.mangajisho.anki.template

/**
 * Removes whitespace accidentally inserted between Japanese characters.
 * Spaces between Japanese and non-Japanese text are retained.
 */
internal fun removeJapaneseIntercharacterWhitespace(text: String): String {
    if (text.isEmpty()) return text

    val out = StringBuilder(text.length)
    var index = 0
    while (index < text.length) {
        if (!text[index].isWhitespace()) {
            val codePoint = text.codePointAt(index)
            out.appendCodePoint(codePoint)
            index += Character.charCount(codePoint)
            continue
        }

        val whitespaceStart = index
        while (index < text.length && text[index].isWhitespace()) index++
        val previous = if (whitespaceStart > 0) text.codePointBefore(whitespaceStart) else null
        val next = if (index < text.length) text.codePointAt(index) else null
        if (previous == null || next == null ||
            !previous.isJapaneseScriptCodePoint() || !next.isJapaneseScriptCodePoint()
        ) {
            out.append(text, whitespaceStart, index)
        }
    }
    return out.toString()
}

private fun Int.isJapaneseScriptCodePoint(): Boolean =
    this in 0x3040..0x30FF || // Hiragana, Katakana, and the prolonged sound mark
        this in 0x3400..0x4DBF || // CJK Unified Ideographs Extension A
        this in 0x4E00..0x9FFF || // CJK Unified Ideographs
        this in 0xF900..0xFAFF || // CJK Compatibility Ideographs
        this in 0xFF66..0xFF9D // Half-width Katakana
