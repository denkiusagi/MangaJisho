package com.du.mangajisho.dictionary

import com.du.mangajisho.ocr.FuriganaDictionary

/**
 * [FuriganaDictionary] backed by the imported Yomitan dictionaries. Used by the
 * post-OCR furigana cleanup to split one merged ruby reading across the words of
 * a run of kanji (e.g. `ぜんこうちょうれい` → 全校 + 朝礼); the reading itself
 * always comes from the OCR'd ruby, never from here.
 */
class DictionaryFuriganaDictionary(
    private val manager: DictionaryManager
) : FuriganaDictionary {

    /** Longest-match segmentation using the dictionary's prefix lookup. */
    override suspend fun segmentKanjiRun(run: String): List<String> {
        if (run.isEmpty()) return emptyList()
        val words = ArrayList<String>(run.length)
        var i = 0
        while (i < run.length) {
            val hit = runCatching { manager.lookup(run.substring(i), 8) }.getOrNull()
            val matched = hit?.map { it.matched }
                ?.filter { it.isNotEmpty() && run.startsWith(it, i) }
                ?.maxByOrNull { it.length }
            val length = matched?.length ?: 1
            words.add(run.substring(i, i + length))
            i += length
        }
        return words
    }

    override suspend fun readingsOf(word: String): List<String> =
        runCatching {
            manager.queryExact(word)
                .map { it.reading }
                .filter { it.isNotEmpty() }
                .distinct()
        }.getOrDefault(emptyList())
}
