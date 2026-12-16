package app.mangajisho.update

import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

interface UpdateKeyValue {
    fun getString(key: String): String?
    fun putString(key: String, value: String?)
    fun getLong(key: String): Long?
    fun putLong(key: String, value: Long?)
}

class UpdateCacheFile(private val file: File) {

    fun read(): UpdateFeed? {
        if (!file.isFile) return null
        return runCatching { UpdateJson.feedFromJson(file.readText(Charsets.UTF_8)) }.getOrNull()
    }

    fun write(feed: UpdateFeed): Boolean = runCatching {
        val parent = file.parentFile
        if (parent != null && !parent.isDirectory) parent.mkdirs()
        val temp = File(file.parentFile, file.name + ".tmp")
        FileOutputStream(temp).use { out ->
            out.write(UpdateJson.feedToJson(feed).toByteArray(Charsets.UTF_8))
            out.fd.sync()
        }
        try {
            Files.move(
                temp.toPath(),
                file.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE
            )
        } catch (_: Exception) {
            Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
        true
    }.getOrElse { false }
}

class UpdateStore(
    private val kv: UpdateKeyValue,
    private val cacheFile: UpdateCacheFile
) {

    fun skippedVersion(): AppVersion? = AppVersion.parse(kv.getString(KEY_SKIPPED_VERSION))

    fun setSkippedVersion(version: AppVersion?) {
        kv.putString(KEY_SKIPPED_VERSION, version?.toString())
    }

    fun lastSeenVersion(): AppVersion? = AppVersion.parse(kv.getString(KEY_LAST_SEEN_VERSION))

    fun setLastSeenVersion(version: AppVersion?) {
        kv.putString(KEY_LAST_SEEN_VERSION, version?.toString())
    }

    fun lastCheckMs(): Long? = kv.getLong(KEY_LAST_CHECK_MS)

    fun setLastCheckMs(ms: Long?) {
        kv.putLong(KEY_LAST_CHECK_MS, ms)
    }

    fun pendingUpdate(): PendingUpdate? {
        val raw = kv.getString(KEY_PENDING_UPDATE) ?: return null
        return UpdateJson.pendingFromJson(raw)
    }

    fun savePendingUpdate(pending: PendingUpdate?) {
        kv.putString(KEY_PENDING_UPDATE, pending?.let { UpdateJson.pendingToJson(it) })
    }

    fun cachedFeed(): UpdateFeed? = cacheFile.read()

    fun saveFeedCache(feed: UpdateFeed): Boolean = cacheFile.write(feed)

    private companion object {
        const val KEY_SKIPPED_VERSION = "skipped_version"
        const val KEY_LAST_SEEN_VERSION = "last_seen_version"
        const val KEY_LAST_CHECK_MS = "last_check_ms"
        const val KEY_PENDING_UPDATE = "pending_update"
    }
}
