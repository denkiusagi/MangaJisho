package app.mangajisho.dictionary

/**
 * Update-lineage metadata read from an imported dictionary's `index.json`.
 * [sourceKey] identifies the updatable dictionary (its download/index URL), and
 * [version] is the revision (falling back to the title) used to pick the newest
 * copy when several versions of the same source are installed.
 */
internal data class DictionaryUpdateInfo(
    val sourceKey: String,
    val version: String
)

/** One installed dictionary candidate for update-version replacement. */
internal data class UpdatableVersionEntry(
    val id: String,
    val info: DictionaryUpdateInfo,
    val enabled: Boolean
)

/** An older installed version of [replacementId]'s source. */
internal data class SupersededDictionary(
    val oldId: String,
    val replacementId: String
)

/**
 * Finds installed versions of the same updatable dictionary that should be
 * replaced by the newest enabled one. The winner is the highest-version enabled
 * entry per [DictionaryUpdateInfo.sourceKey]; every other entry at or below
 * that version is superseded. A disabled newer version is left alone, so an
 * explicit user disable cannot be overridden by an older enabled copy.
 */
internal fun supersededDictionaryVersions(
    entries: List<UpdatableVersionEntry>
): List<SupersededDictionary> {
    if (entries.size < 2) return emptyList()
    val winnerBySource = entries
        .filter { it.enabled }
        .groupBy { it.info.sourceKey }
        .mapValues { (_, group) ->
            group.reduce { best, candidate ->
                if (compareDictionaryVersions(candidate.info.version, best.info.version) > 0) {
                    candidate
                } else {
                    best
                }
            }
        }
    return entries.mapNotNull { entry ->
        val winner = winnerBySource[entry.info.sourceKey] ?: return@mapNotNull null
        if (entry.id == winner.id) return@mapNotNull null
        if (compareDictionaryVersions(entry.info.version, winner.info.version) <= 0) {
            SupersededDictionary(oldId = entry.id, replacementId = winner.id)
        } else {
            null
        }
    }
}

/**
 * Compares two dictionary revision strings numerically where possible, so
 * `2026.10.03.0` sorts after `2026.08.11.0` and `[2026-10-03]` after
 * `[2026-08-11]`. Non-numeric text is a final tiebreaker for stability.
 */
internal fun compareDictionaryVersions(a: String, b: String): Int {
    val numbersA = VERSION_NUMBER.findAll(a).mapNotNull { it.value.toLongOrNull() }.toList()
    val numbersB = VERSION_NUMBER.findAll(b).mapNotNull { it.value.toLongOrNull() }.toList()
    for (i in 0 until maxOf(numbersA.size, numbersB.size)) {
        val x = numbersA.getOrElse(i) { 0L }
        val y = numbersB.getOrElse(i) { 0L }
        if (x != y) return x.compareTo(y)
    }
    return a.compareTo(b)
}

private val VERSION_NUMBER = Regex("\\d+")
