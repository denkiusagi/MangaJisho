package app.mangajisho.dictionary

/**
 * One dictionary this app knows how to fetch for the user, so they can start
 * using lookups without hunting down a `.zip` first.
 *
 * Every entry uses a fixed upstream release URL (never a moving "latest" URL)
 * and carries the exact [sha256] and [sizeBytes] of the published file, so a
 * replacement or truncated transfer fails verification instead of being
 * imported as a corrupt dictionary.
 *
 * @param id stable identifier, unique across the catalogue
 * @param name human-readable name shown in the picker
 * @param description one-line summary of what the dictionary contains
 * @param fileName name the downloaded file gets inside the zip directory
 * @param titlePrefix stable prefix of the title found in the imported dictionary
 * @param url absolute download URL for the selected release asset
 * @param sha256 lowercase hex SHA-256 of the exact expected bytes
 * @param sizeBytes expected length in bytes (cheap pre-check before hashing)
 * @param defaultSelected whether this entry starts selected in the download picker
 */
data class RecommendedDictionary(
    val id: String,
    val name: String,
    val description: String,
    val fileName: String,
    val titlePrefix: String,
    val url: String,
    val sha256: String,
    val sizeBytes: Long,
    val defaultSelected: Boolean = false
)

/**
 * The dictionaries offered by "Download recommended dictionaries".
 *
 * Sources (all Yomitan-format `.zip`s, imported with hoshidicts like any
 * user-provided file):
 * - Jitendex @ 2026.10.03.0 — JMdict-based Japanese→English term dictionary
 *   (`stephenmk/stephenmk.github.io` GitHub releases, CC BY-SA 4.0).
 * - JMnedict @ 2026-12-04 — Japanese proper names (`yomidevs/jmdict-yomitan`
 *   GitHub releases, CC BY-SA 4.0).
 * - JPDB v2.2 Kana — frequency data from JPDB, converted to Yomitan format by
 *   Kuuuube (`Kuuuube/yomitan-dictionaries` GitHub release).
 *
 * Jitendex publishes monthly, so the pinned revision here deliberately lags
 * upstream; bump the tag, [RecommendedDictionary.sha256] and
 * [RecommendedDictionary.sizeBytes] together when updating. (These are read
 * straight from the release's asset metadata on GitHub.)
 */
object DictionaryCatalogue {

    private const val JITENDEX_TAG = "2026.10.03.0"
    private const val JMNEDICT_TAG = "2026-12-04"
    private const val JPDB_TAG = "yomitan-permalink"

    val JITENDEX = RecommendedDictionary(
        id = "jitendex",
        name = "Jitendex",
        description = "Japanese → English dictionary (terms)",
        fileName = "jitendex-yomitan.zip",
        titlePrefix = "Jitendex",
        url = "https://github.com/stephenmk/stephenmk.github.io/releases/download/" +
            "$JITENDEX_TAG/jitendex-yomitan.zip",
        sha256 = "e914c76596220dffc6ee0c069cd05992f03adb2988c12c3cebe817a3ac271356",
        sizeBytes = 38_831_822L,
        defaultSelected = true
    )

    val JMNEDICT = RecommendedDictionary(
        id = "jmnedict",
        name = "JMnedict",
        description = "Japanese proper names (people, places, works)",
        fileName = "JMnedict.zip",
        titlePrefix = "JMnedict",
        url = "https://github.com/yomidevs/jmdict-yomitan/releases/download/" +
            "$JMNEDICT_TAG/JMnedict.zip",
        sha256 = "4a37c45d10257cb4a443b63abacc60f0ea010faf50d09303a9ceb6cc3da019b0",
        sizeBytes = 11_432_385L
    )

    val JPDB_V2 = RecommendedDictionary(
        id = "jpdb-v2",
        name = "JPDB v2.2 (Kana)",
        description = "Japanese word frequency (kana-aware)",
        fileName = "JPDB_v2.2_Frequency_Kana.zip",
        titlePrefix = "JPDBv2",
        url = "https://github.com/Kuuuube/yomitan-dictionaries/releases/download/" +
            "$JPDB_TAG/JPDB_v2.2_Frequency_Kana.zip",
        sha256 = "4fa06c784155ea0ea0953740b99d421296c775ee0d035cfe1ff65a40d7d3e685",
        sizeBytes = 5_996_363L
    )

    /** Everything the picker offers, in display order. */
    val recommended: List<RecommendedDictionary> = listOf(JITENDEX, JMNEDICT, JPDB_V2)

    fun byId(id: String): RecommendedDictionary? = recommended.firstOrNull { it.id == id }
}
