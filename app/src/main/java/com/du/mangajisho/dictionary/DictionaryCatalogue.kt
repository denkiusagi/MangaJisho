package com.du.mangajisho.dictionary

/**
 * One dictionary this app knows how to fetch for the user, so they can start
 * using lookups without hunting down a `.zip` first.
 *
 * Every entry is pinned to an immutable upstream release (a Git tag, never a
 * branch) and carries the exact [sha256] and [sizeBytes] of the published file,
 * so a later re-upload or a truncated transfer fails verification instead of
 * being imported as a corrupt dictionary.
 *
 * @param id stable identifier, unique across the catalogue
 * @param name human-readable name shown in the picker
 * @param description one-line summary of what the dictionary contains
 * @param fileName name the downloaded file gets inside the zip directory
 * @param url absolute download URL at the pinned revision
 * @param sha256 lowercase hex SHA-256 of the exact expected bytes
 * @param sizeBytes expected length in bytes (cheap pre-check before hashing)
 */
data class RecommendedDictionary(
    val id: String,
    val name: String,
    val description: String,
    val fileName: String,
    val url: String,
    val sha256: String,
    val sizeBytes: Long
)

/**
 * The dictionaries offered by "Download recommended dictionaries".
 *
 * Sources (all Yomitan-format `.zip`s, imported with hoshidicts like any
 * user-provided file):
 * - Jitendex @ 2026.10.03.0 — JMdict-based Japanese→English term dictionary
 *   (`stephenmk/stephenmk.github.io` GitHub releases, CC BY-SA 4.0).
 *
 * Jitendex publishes monthly, so the pinned revision here deliberately lags
 * upstream; bump the tag, [RecommendedDictionary.sha256] and
 * [RecommendedDictionary.sizeBytes] together when updating. (These are read
 * straight from the release's asset metadata on GitHub.)
 */
object DictionaryCatalogue {

    private const val JITENDEX_TAG = "2026.10.03.0"

    val JITENDEX = RecommendedDictionary(
        id = "jitendex",
        name = "Jitendex",
        description = "Japanese → English dictionary (terms)",
        fileName = "jitendex-yomitan.zip",
        url = "https://github.com/stephenmk/stephenmk.github.io/releases/download/" +
            "$JITENDEX_TAG/jitendex-yomitan.zip",
        sha256 = "e914c76596220dffc6ee0c069cd05992f03adb2988c12c3cebe817a3ac271356",
        sizeBytes = 38_831_822L
    )

    /** Everything the picker offers, in display order. */
    val recommended: List<RecommendedDictionary> = listOf(JITENDEX)

    fun byId(id: String): RecommendedDictionary? = recommended.firstOrNull { it.id == id }
}
