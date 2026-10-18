package app.mangajisho.audio

import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * Temporary on-disk cache for pronunciation audio, so repeat lookups don't
 * needlessly re-hit the network. Two layers, both under [dir]:
 *
 * - Resolved URLs (`resolved.json`): term+reading+source → URL list with a
 *   timestamp. Hits avoid the expensive step entirely (jisho HTML scrape,
 *   Jotoba search round-trips). Positive hits live
 *   [RESOLVED_TTL_MS]; confirmed misses (no audio anywhere) live
 *   [EMPTY_TTL_MS] so words without recordings don't hammer the APIs.
 * - Audio bytes (`<sha256(url)>.<ext>`): downloaded files shared by playback
 *   and Anki uploads, LRU-evicted past [MAX_BYTES].
 *
 * Everything is temporary: files live in `cacheDir`, which the system may
 * reclaim at any time — every read treats a missing file as a plain miss.
 * An in-memory L1 lives in [AudioManager]; this class is the persistent L2.
 */
class AudioCache(
    private val dir: File,
    private val maxBytes: Long = MAX_BYTES
) {

    data class ResolvedAudio(val sourceId: String, val url: String, val name: String?)

    private val mutex = Mutex()

    /** Resolved URLs for one term+reading+source, or null on miss/expiry. */
    suspend fun getResolved(
        term: String,
        reading: String,
        sourceId: String,
        nowMs: Long = System.currentTimeMillis()
    ): List<ResolvedAudio>? = withContext(Dispatchers.IO) {
        mutex.withLock {
            val store = readStoreLocked()
            val entry = store.optJSONObject(key(term, reading, sourceId)) ?: return@withLock null
            val age = nowMs - entry.optLong("ts", 0)
            val urls = entry.optJSONArray("urls")?.let { arr ->
                (0 until arr.length()).mapNotNull { i ->
                    val o = arr.optJSONObject(i) ?: return@mapNotNull null
                    val url = o.optString("url")
                    if (url.isBlank()) return@mapNotNull null
                    ResolvedAudio(sourceId, url, o.optString("name").ifBlank { null })
                }
            } ?: emptyList()
            val ttl = if (urls.isEmpty()) EMPTY_TTL_MS else RESOLVED_TTL_MS
            if (age < 0 || age > ttl) null else urls
        }
    }

    suspend fun putResolved(
        term: String,
        reading: String,
        sourceId: String,
        infos: List<ResolvedAudio>,
        nowMs: Long = System.currentTimeMillis()
    ) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val store = readStoreLocked()
            val urls = JSONArray()
            infos.forEach { info ->
                urls.put(JSONObject().put("url", info.url).put("name", info.name ?: ""))
            }
            store.put(
                key(term, reading, sourceId),
                JSONObject().put("ts", nowMs).put("urls", urls)
            )
            // Cap entries: drop the oldest timestamps first.
            val keys = store.keys().asSequence().toList()
            if (keys.size > MAX_ENTRIES) {
                keys.sortedBy { store.optJSONObject(it)?.optLong("ts", 0) }
                    .take(keys.size - MAX_ENTRIES)
                    .forEach { store.remove(it) }
            }
            writeStoreLocked(store)
        }
    }

    /** Cached audio bytes for [url], or null on miss. Touches LRU recency. */
    suspend fun getBytes(url: String): ByteArray? = withContext(Dispatchers.IO) {
        mutex.withLock {
            val file = fileFor(url)
            if (!file.isFile || file.length() == 0L) return@withLock null
            runCatching {
                file.setLastModified(System.currentTimeMillis())
                file.readBytes()
            }.getOrNull()
        }
    }

    /** Stores [bytes] for [url] (LRU-evicting past the cap); returns the file. */
    suspend fun putBytes(url: String, bytes: ByteArray): File? = withContext(Dispatchers.IO) {
        mutex.withLock {
            runCatching {
                dir.mkdirs()
                val file = fileFor(url)
                if (!file.isFile || file.length() == 0L) file.writeBytes(bytes)
                evictLocked()
                file
            }.getOrNull()
        }
    }

    // ---- Internals ----

    internal fun key(term: String, reading: String, sourceId: String): String =
        "$sourceId\u0000$term\u0000$reading"

    private fun storeFile(): File = File(dir, "resolved.json")

    /**
     * In-memory mirror of `resolved.json`. Parsing the whole file per lookup
     * (it can hold [MAX_ENTRIES] entries of JSON) was the dominant cost of a
     * cache hit; the mirror is only invalidated when the system clears the
     * `cacheDir`, and a store that mentions URLs whose byte files were
     * reclaimed stays correct — resolved URLs are independent of them.
     */
    private var storeMirror: JSONObject? = null

    private fun readStoreLocked(): JSONObject {
        storeMirror?.let { return it }
        val store = try {
            val file = storeFile()
            if (!file.isFile) JSONObject() else JSONObject(file.readText())
        } catch (_: Exception) {
            JSONObject()
        }
        storeMirror = store
        return store
    }

    private fun writeStoreLocked(store: JSONObject) {
        storeMirror = store
        runCatching {
            dir.mkdirs()
            // Atomic-ish: write temp then rename so readers never see halves.
            val tmp = File(dir, "resolved.json.tmp")
            tmp.writeText(store.toString())
            if (!tmp.renameTo(storeFile())) {
                storeFile().delete()
                tmp.renameTo(storeFile())
            }
        }.onFailure { storeMirror = null }
    }

    /** Cache file backing [url] (may not exist yet). */
    fun fileFor(url: String): File {
        val ext = AudioDownloader.extensionFor(url, null)
        return File(dir, "audio_" + shaHex(url) + "." + ext)
    }

    private fun evictLocked() {
        val files = dir.listFiles { f ->
            f.isFile && f.name.startsWith("audio_") && f.name != "resolved.json"
        }?.sortedBy { it.lastModified() } ?: return
        var total = files.sumOf { it.length() }
        for (file in files) {
            if (total <= maxBytes) break
            total -= file.length()
            runCatching { file.delete() }
        }
    }

    private fun shaHex(value: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }.take(24)
    }

    companion object {
        /** Successful resolutions stay valid for 7 days (upload URLs are stable). */
        const val RESOLVED_TTL_MS = 7L * 24 * 60 * 60 * 1000

        /** Confirmed misses retry after 1 day (recordings may appear). */
        const val EMPTY_TTL_MS = 24L * 60 * 60 * 1000

        const val MAX_ENTRIES = 200

        /** Cap for cached audio bytes (playback + Anki share the files). */
        const val MAX_BYTES = 50L * 1024 * 1024
    }
}
