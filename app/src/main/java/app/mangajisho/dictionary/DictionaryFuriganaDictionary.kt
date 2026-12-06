package app.mangajisho.dictionary

import app.mangajisho.ocr.FuriganaDictionary

/**
 * [FuriganaDictionary] backed by the imported Yomitan dictionaries. Used by the
 * post-OCR furigana cleanup to split one merged furigana reading across the words of
 * a run of kanji (e.g. `ぜんこうちょうれい` → 全校 + 朝礼); the reading itself
 * always comes from the OCR'd furigana, never from here.
 *
 * Both lookups run once per distinct word/run and are memoised: furigana
 * cleanup asks for the same words repeatedly (a common kanji appears in every
 * bubble, and re-OCRing the same screen re-asks for the same segmentation), and
 * each miss costs a full hoshidicts scan.
 */
class DictionaryFuriganaDictionary(
    private val manager: DictionaryManager,
    private val cacheSize: Int = 256
) : FuriganaDictionary {

    private val segmentCache = object : LinkedHashMap<String, List<String>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<String>>?): Boolean =
            size > cacheSize
    }

    private val readingCache = object : LinkedHashMap<String, List<String>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<String>>?): Boolean =
            size > cacheSize
    }

    /** Longest-match segmentation using the dictionary's prefix lookup. */
    override suspend fun segmentKanjiRun(run: String): List<String> {
        if (run.isEmpty()) return emptyList()
        synchronized(segmentCache) { segmentCache[run] }?.let { return it }
        val words = ArrayList<String>(run.length)
        var i = 0
        while (i < run.length) {
            // Longest match, chosen explicitly rather than by trusting the
            // engine's result ordering. Segmentation is the foundation of the
            // whole furigana attach, so taking "the first result" instead of the
            // longest would silently split words whenever that ordering is not
            // what we assumed. A few candidates is enough to find the longest
            // prefix; asking for exactly one would make correctness depend on
            // an ordering this code does not control.
            val matched = runCatching { manager.lookup(run.substring(i), MAX_MATCH_CANDIDATES) }
                .getOrNull().orEmpty()
                .filter { it.matched.isNotEmpty() && run.startsWith(it.matched, i) }
                .maxByOrNull { it.matched.length }
                ?.matched
            val length = matched?.length ?: 1
            words.add(run.substring(i, i + length))
            i += length
        }
        synchronized(segmentCache) { segmentCache[run] = words }
        return words
    }

    override suspend fun readingsOf(word: String): List<String> {
        synchronized(readingCache) { readingCache[word] }?.let { return it }
        val readings = runCatching {
            manager.queryExact(word)
                .map { it.reading }
                .filter { it.isNotEmpty() }
                .distinct()
        }.getOrDefault(emptyList())
        synchronized(readingCache) { readingCache[word] = readings }
        return readings
    }

    private companion object {
        /**
         * How many candidates to ask for when looking for the longest prefix.
         * Small: enough to out-rank a single-kanji entry, cheap enough that the
         * extra term bodies this materialises never show up in a lookup.
         */
        const val MAX_MATCH_CANDIDATES = 4
    }
}
