package app.mangajisho.update

data class ReleaseAsset(
    val name: String,
    val url: String,
    val sizeBytes: Long,
    val sha256: String?
)

data class ReleaseEntry(
    val version: AppVersion,
    val tagName: String,
    val title: String,
    val publishedAt: String?,
    val notes: String,
    val assets: List<ReleaseAsset>,
    val releaseBody: String = ""
) {
    val displayVersion: String get() = version.tag
}

data class ChangelogEntry(
    val version: AppVersion,
    val notes: String,
    val publishedAt: String? = null
) {
    val displayVersion: String get() = version.tag
}

data class UpdateFeed(
    val releases: List<ReleaseEntry>,
    val fetchedAtMs: Long,
    val etag: String? = null,
    val sourceTag: String? = null
) {
    val latest: ReleaseEntry? get() = releases.firstOrNull()
}

data class PendingUpdate(
    val targetVersion: AppVersion,
    val entries: List<ChangelogEntry>
)

fun ReleaseEntry.toChangelogEntry(): ChangelogEntry =
    ChangelogEntry(version = version, notes = notes, publishedAt = publishedAt)

fun formatReleaseDate(iso: String?): String? {
    val text = iso?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    return runCatching {
        val instant = java.time.Instant.parse(text)
        java.time.format.DateTimeFormatter
            .ofPattern("yyyy-MM-dd", java.util.Locale.US)
            .withZone(java.time.ZoneOffset.UTC)
            .format(instant)
    }.getOrNull()
}
