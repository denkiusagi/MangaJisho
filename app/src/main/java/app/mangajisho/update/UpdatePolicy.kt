package app.mangajisho.update

object UpdatePolicy {

    const val AUTO_CHECK_INTERVAL_MS = 7L * 24L * 60L * 60L * 1000L

    fun shouldAutoCheck(lastCheckMs: Long?, nowMs: Long, intervalMs: Long = AUTO_CHECK_INTERVAL_MS): Boolean =
        lastCheckMs == null || nowMs - lastCheckMs >= intervalMs || lastCheckMs > nowMs

    fun shouldPrompt(
        installed: AppVersion?,
        latest: AppVersion?,
        skipped: AppVersion?,
        dismissedThisSession: Boolean = false
    ): Boolean {
        if (installed == null || latest == null) return false
        if (latest <= installed) return false
        if (skipped != null && latest <= skipped) return false
        return !dismissedThisSession
    }

    fun whatsNewBetween(
        releases: List<ReleaseEntry>,
        fromExclusive: AppVersion?,
        toInclusive: AppVersion
    ): List<ChangelogEntry> = releases
        .filter { release ->
            release.version <= toInclusive &&
                (fromExclusive == null || release.version > fromExclusive)
        }
        .sortedByDescending { it.version }
        .map { it.toChangelogEntry() }

    fun versionsBetween(
        releases: List<ReleaseEntry>,
        fromExclusive: AppVersion,
        toInclusive: AppVersion
    ): List<ReleaseEntry> = releases
        .filter { it.version > fromExclusive && it.version <= toInclusive }
        .sortedByDescending { it.version }

    fun combinedNotesBetween(
        releases: List<ReleaseEntry>,
        installed: AppVersion,
        latest: AppVersion
    ): String {
        val between = versionsBetween(releases, installed, latest)
        return between.joinToString(separator = "\n\n---\n\n") { entry ->
            "## ${entry.displayVersion}\n\n" +
                entry.notes.ifBlank { "No release notes available." }
        }
    }

    fun isNewerSince(lastSeen: AppVersion?, current: AppVersion): Boolean =
        lastSeen != null && current > lastSeen
}
