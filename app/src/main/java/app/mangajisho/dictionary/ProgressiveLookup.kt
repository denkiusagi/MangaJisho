package app.mangajisho.dictionary

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * Finds the first character of [text] that produces a dictionary result,
 * advancing one code point at a time when the lookup is empty.
 */
object ProgressiveLookup {

    data class Result<T>(val offset: Int, val results: List<T>)

    suspend fun <T> lookup(
        text: String,
        lookup: suspend (String) -> List<T>
    ): Result<T> {
        if (text.isEmpty()) return Result(0, emptyList())
        var offset = 0
        while (offset < text.length) {
            currentCoroutineContext().ensureActive()
            val candidate = if (offset == 0) text else text.substring(offset)
            val results = lookup(candidate)
            if (results.isNotEmpty()) return Result(offset, results)
            offset += Character.charCount(text.codePointAt(offset))
        }
        return Result(0, emptyList())
    }
}
