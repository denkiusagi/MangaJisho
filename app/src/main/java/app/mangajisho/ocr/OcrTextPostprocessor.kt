package app.mangajisho.ocr

// Half-width to full-width conversion mappings for Japanese text.
private val HALF_TO_FULL_TABLE = CharArray(127) { it.toChar() }.apply {
    this['!'.code] = '！'
    this['"'.code] = '"'
    this['#'.code] = '＃'
    this['$'.code] = '＄'
    this['%'.code] = '％'
    this['&'.code] = '＆'
    this['\''.code] = '\''
    this['('.code] = '（'
    this[')'.code] = '）'
    this['*'.code] = '＊'
    this['+'.code] = '＋'
    this[','.code] = '，'
    this['-'.code] = '－'
    this['.'.code] = '．'
    this['/'.code] = '／'
    this['0'.code] = '０'
    this['1'.code] = '１'
    this['2'.code] = '２'
    this['3'.code] = '３'
    this['4'.code] = '４'
    this['5'.code] = '５'
    this['6'.code] = '６'
    this['7'.code] = '７'
    this['8'.code] = '８'
    this['9'.code] = '９'
    this[':'.code] = '：'
    this[';'.code] = '；'
    this['<'.code] = '＜'
    this['='.code] = '＝'
    this['>'.code] = '＞'
    this['?'.code] = '？'
    this['@'.code] = '＠'
    this['A'.code] = 'Ａ'
    this['B'.code] = 'Ｂ'
    this['C'.code] = 'Ｃ'
    this['D'.code] = 'Ｄ'
    this['E'.code] = 'Ｅ'
    this['F'.code] = 'Ｆ'
    this['G'.code] = 'Ｇ'
    this['H'.code] = 'Ｈ'
    this['I'.code] = 'Ｉ'
    this['J'.code] = 'Ｊ'
    this['K'.code] = 'Ｋ'
    this['L'.code] = 'Ｌ'
    this['M'.code] = 'Ｍ'
    this['N'.code] = 'Ｎ'
    this['O'.code] = 'Ｏ'
    this['P'.code] = 'Ｐ'
    this['Q'.code] = 'Ｑ'
    this['R'.code] = 'Ｒ'
    this['S'.code] = 'Ｓ'
    this['T'.code] = 'Ｔ'
    this['U'.code] = 'Ｕ'
    this['V'.code] = 'Ｖ'
    this['W'.code] = 'Ｗ'
    this['X'.code] = 'Ｘ'
    this['Y'.code] = 'Ｙ'
    this['Z'.code] = 'Ｚ'
    this['['.code] = '［'
    this['\\'.code] = '＼'
    this[']'.code] = '］'
    this['^'.code] = '＾'
    this['_'.code] = '＿'
    this['`'.code] = '\''
    this['a'.code] = 'ａ'
    this['b'.code] = 'ｂ'
    this['c'.code] = 'ｃ'
    this['d'.code] = 'ｄ'
    this['e'.code] = 'ｅ'
    this['f'.code] = 'ｆ'
    this['g'.code] = 'ｇ'
    this['h'.code] = 'ｈ'
    this['i'.code] = 'ｉ'
    this['j'.code] = 'ｊ'
    this['k'.code] = 'ｋ'
    this['l'.code] = 'ｌ'
    this['m'.code] = 'ｍ'
    this['n'.code] = 'ｎ'
    this['o'.code] = 'ｏ'
    this['p'.code] = 'ｐ'
    this['q'.code] = 'ｑ'
    this['r'.code] = 'ｒ'
    this['s'.code] = 'ｓ'
    this['t'.code] = 'ｔ'
    this['u'.code] = 'ｕ'
    this['v'.code] = 'ｖ'
    this['w'.code] = 'ｗ'
    this['x'.code] = 'ｘ'
    this['y'.code] = 'ｙ'
    this['z'.code] = 'ｚ'
    this['{'.code] = '｛'
    this['|'.code] = '｜'
    this['}'.code] = '｝'
    this['~'.code] = '～'
}

/**
 * Post-processes raw OCR output: trims blank lines, collapses runs of OCR
 * dot/exclamation/question look-alikes into plain punctuation, and converts
 * half-width characters to full-width when the line contains Japanese text.
 */
class OcrTextPostprocessor {
    fun postprocess(text: String): String {
        if (text.isEmpty()) return text

        val normalizedLines = text
            .replace("\r\n", "\n")
            .replace('\r', '\n')
            .split('\n')
            .map(::postprocessSingleLine)
            .dropWhile(String::isEmpty)
            .dropLastWhile(String::isEmpty)

        return normalizedLines.joinToString(separator = "\n")
    }

    private fun postprocessSingleLine(text: String): String {
        if (text.isEmpty()) return text

        val hasJapaneseText = text.any { it.isJapaneseScript() }

        // Local per call: the class carries no mutable state, so an instance is
        // safe to share without relying on the caller's external locking (an
        // earlier version reused one field and only worked because every owner
        // happened to serialize its own calls).
        val stringBuilder = StringBuilder(text.length + 16)
        stringBuilder.ensureCapacity(text.length)

        var i = 0
        val len = text.length
        var previousNonWhitespace: Char? = null

        while (i < len) {
            val char = text[i]

            if (char.isWhitespace()) {
                var nextIndex = i + 1
                while (nextIndex < len && text[nextIndex].isWhitespace()) {
                    nextIndex++
                }
                val nextNonWhitespace = text.getOrNull(nextIndex)
                val shouldKeepSpace = previousNonWhitespace != null &&
                    nextNonWhitespace != null &&
                    !previousNonWhitespace.isJapaneseScript() &&
                    !nextNonWhitespace.isJapaneseScript()
                if (shouldKeepSpace && (stringBuilder.isEmpty() || stringBuilder.last() != ' ')) {
                    stringBuilder.append(' ')
                }
                i = nextIndex
                continue
            }

            if (char == '…') {
                stringBuilder.append("...")
                previousNonWhitespace = char
                i++
                continue
            }

            if (char.isOcrDotLike()) {
                var dotCount = 1
                var laterCharIndex = i + 1
                while (laterCharIndex < len && text[laterCharIndex].isOcrDotLike()) {
                    dotCount++
                    laterCharIndex++
                }
                if (dotCount >= 2) {
                    repeat(dotCount) { stringBuilder.append('.') }
                    previousNonWhitespace = text[laterCharIndex - 1]
                    i = laterCharIndex
                    continue
                }
            }

            if (char.isOcrExclamationLike() || char.isOcrQuestionLike()) {
                var punctuationCount = 1
                var laterCharIndex = i + 1
                while (
                    laterCharIndex < len &&
                    (text[laterCharIndex].isOcrExclamationLike() || text[laterCharIndex].isOcrQuestionLike())
                ) {
                    punctuationCount++
                    laterCharIndex++
                }
                if (punctuationCount >= 2) {
                    for (index in i until laterCharIndex) {
                        stringBuilder.append(
                            if (text[index].isOcrExclamationLike()) '!' else '?'
                        )
                    }
                    previousNonWhitespace = text[laterCharIndex - 1]
                    i = laterCharIndex
                    continue
                }
            }

            if (hasJapaneseText) {
                val code = char.code
                if (code < HALF_TO_FULL_TABLE.size) {
                    stringBuilder.append(HALF_TO_FULL_TABLE[code])
                } else {
                    stringBuilder.append(char)
                }
            } else {
                stringBuilder.append(char)
            }
            previousNonWhitespace = char
            i++
        }

        return stringBuilder.toString()
    }

    private fun Char.isJapaneseScript(): Boolean {
        val codePoint = code
        return codePoint in 0x3040..0x30FF ||
            codePoint in 0x4E00..0x9FFF ||
            codePoint in 0x3400..0x4DBF ||
            codePoint in 0xF900..0xFAFF
    }

    private fun Char.isOcrDotLike(): Boolean =
        this == '.' || this == '．' || this == '・' || this == '･'

    private fun Char.isOcrExclamationLike(): Boolean =
        this == '!' || this == '！'

    private fun Char.isOcrQuestionLike(): Boolean =
        this == '?' || this == '？'
}

/**
 * Stitches recognized OCR lines into the single string the popup field and the
 * dictionary lookup use.
 *
 * Japanese is written without inter-word spaces, so lines are concatenated
 * directly; a space is only inserted when the previous line ends with
 * sentence/clause punctuation (period, comma, closing quote, …), where it keeps
 * the two clauses readable. Without this, a hard newline in the recognized text
 * was rendered by the single-line popup as an unwanted space in the middle of a
 * word (e.g. "氷の姫は小さな陽だまり" + "でとかされたい").
 */
internal fun stitchOcrLines(text: String): String {
    val normalized = text.replace("\r\n", "\n").replace('\r', '\n')
    if (normalized.indexOf('\n') < 0) return normalized
    val sb = StringBuilder(normalized.length)
    normalized.split('\n').forEach { raw ->
        val line = raw.trim()
        if (line.isEmpty()) return@forEach
        if (sb.isNotEmpty() && sb.last() in STITCH_PUNCTUATION) sb.append(' ')
        sb.append(line)
    }
    return sb.toString()
}

/**
 * Characters that, at the end of an OCR line, signal a clause/sentence boundary
 * where a joining space is appropriate. Shared with `FuriganaSentence.joinLines`
 * so the cleaned and un-cleaned paths break lines in exactly the same places.
 */
internal val STITCH_PUNCTUATION: Set<Char> = setOf(
    // Sentence terminators (ASCII + Japanese full-width)
    '.', '．', '。', '!', '！', '?', '？', '…', '‥',
    // Separators (comma, colon, semicolon)
    ',', '，', '、', ':', '：', ';', '；',
    // Closing quotes / brackets
    '」', '』', '】', '）', ')', '］', ']', '｝', '}', '》', '〉', '”', '’', '"', '\''
)