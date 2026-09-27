package com.du.mangajisho.audio

import android.content.Context
import android.content.SharedPreferences
import android.media.MediaPlayer
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray

/**
 * Owns pronunciation audio: source priority settings, URL resolution,
 * playback, and Anki-bound downloads.
 *
 * Priority order (index 0 = highest) and enabled flags persist in
 * [prefs] (`audio_order` / `audio_disabled`), mirroring how
 * `DictionaryManager` persists dictionary priority. Playback and Anki both
 * walk the enabled sources in order and take the first hit — Yomitan's
 * `DisplayAudio._createTermAudio` behavior.
 */
class AudioManager(
    private val context: Context,
    private val prefs: SharedPreferences
) {
    private val mutex = Mutex()
    private var player: MediaPlayer? = null

    /** Persistent L2 cache (resolution URLs + audio bytes) under `cacheDir/audio`. */
    private val diskCache by lazy { AudioCache(File(context.cacheDir, "audio")) }

    private val _sources =
        MutableStateFlow(restoreOrder().map { (type, enabled) -> AudioSourceState(type, enabled) })
    /** Audio sources in priority order (index 0 = highest priority). */
    val sources: StateFlow<List<AudioSourceState>> = _sources.asStateFlow()

    /** Latest playback/download failure for toast feedback; null when clear. */
    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    fun clearError() {
        _lastError.value = null
    }

    /** Enable/disable a source (order unchanged). */
    suspend fun setEnabled(type: AudioSourceType, enabled: Boolean) =
        withContext(Dispatchers.Default) {
            mutex.withLock {
                val list = _sources.value.toMutableList()
                val index = list.indexOfFirst { it.type == type }
                if (index < 0 || list[index].enabled == enabled) return@withContext
                list[index] = list[index].copy(enabled = enabled)
                _sources.value = list
                persist()
            }
        }

    /** Drag-reorder: move the source at [fromIndex] to [toIndex]. */
    suspend fun move(fromIndex: Int, toIndex: Int) = withContext(Dispatchers.Default) {
        mutex.withLock {
            val list = _sources.value.toMutableList()
            if (fromIndex !in list.indices || toIndex !in list.indices || fromIndex == toIndex) {
                return@withContext
            }
            val item = list.removeAt(fromIndex)
            list.add(toIndex, item)
            _sources.value = list
            persist()
        }
    }

    /** Enabled sources in priority order. */
    fun enabledOrdered(): List<AudioSourceType> =
        _sources.value.filter { it.enabled }.map { it.type }

    // ---- URL resolution (memory-cached per term+reading+source) ----

    private val infoCache = object : LinkedHashMap<String, List<AudioDownloader.AudioInfo>>(128, 0.75f, true) {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<String, List<AudioDownloader.AudioInfo>>
        ): Boolean = size > 128
    }
    private val cacheMutex = Mutex()

    suspend fun getAudioInfos(
        term: String,
        reading: String,
        type: AudioSourceType
    ): List<AudioDownloader.AudioInfo> =
        getAudioInfosDetailed(term, reading, type).getOrDefault(emptyList())

    /**
     * Resolution with errors preserved instead of folded to empty (the debug
     * view surfaces them per source, so "no recordings" vs "request failed"
     * is distinguishable).
     */
    suspend fun getAudioInfosDetailed(
        term: String,
        reading: String,
        type: AudioSourceType
    ): Result<List<AudioDownloader.AudioInfo>> {
        val key = "${type.id}\u0000$term\u0000$reading"
        // L1: session memory.
        cacheMutex.withLock { infoCache[key]?.let { return Result.success(it) } }
        // L2: disk (temporary; avoids re-hitting the APIs after restarts).
        diskCache.getResolved(term, reading, type.id)?.let { cached ->
            val infos = cached.map { AudioDownloader.AudioInfo(it.url, it.name) }
            cacheMutex.withLock { infoCache[key] = infos }
            return Result.success(infos)
        }
        // L3: network.
        return runCatching {
            val infos = resolveInfos(term, reading, type)
            cacheMutex.withLock { infoCache[key] = infos }
            runCatching {
                diskCache.putResolved(
                    term, reading, type.id,
                    infos.map { AudioCache.ResolvedAudio(type.id, it.url, it.name) }
                )
            }
            infos
        }
    }

    private suspend fun resolveInfos(
        term: String,
        reading: String,
        type: AudioSourceType
    ): List<AudioDownloader.AudioInfo> =
        AudioDownloader.resolveSourceInfos(term, reading, type, AudioDownloader::fetchText)

    // ---- Playback ----

    /**
     * Plays the first available audio across the enabled sources in priority
     * order. Returns true on success; posts [lastError] and returns false
     * when nothing playable was found.
     */
    suspend fun play(term: String, reading: String): Boolean =
        withContext(Dispatchers.Default) {
            val ordered = enabledOrdered()
            if (ordered.isEmpty()) {
                _lastError.value = "No audio sources enabled"
                return@withContext false
            }
            for (type in ordered) {
                val infos = getAudioInfos(term, reading, type)
                for (info in infos) {
                    if (playInfo(info.url, type, quiet = true)) return@withContext true
                }
            }
            _lastError.value = "No audio found for $term"
            false
        }

    /**
     * Plays one resolved URL (debug view, single-item playback). Posts
     * [lastError] on failure unless [quiet].
     */
    suspend fun playInfo(url: String, type: AudioSourceType, quiet: Boolean = false): Boolean =
        withContext(Dispatchers.Default) {
            val file = runCatching { downloadToCache(url, type) }.getOrNull()
            if (file == null) {
                if (!quiet) _lastError.value = "Audio download failed"
                return@withContext false
            }
            if (!playFile(file)) {
                if (!quiet) _lastError.value = "Audio playback failed"
                return@withContext false
            }
            true
        }

    /**
     * Audio bytes for [url], from the disk cache when present, otherwise
     * downloaded and cached. Null when neither works. JapanesePod101's
     * "not found" placeholder is rejected like a miss.
     */
    private suspend fun bytesFor(url: String, type: AudioSourceType): ByteArray? {
        diskCache.getBytes(url)?.let { return it }
        val bytes = runCatching { AudioDownloader.downloadBytes(url) }.getOrNull()
            ?: return null
        if (type == AudioSourceType.JPOD101 && AudioDownloader.isJpod101Placeholder(bytes)) {
            return null
        }
        runCatching { diskCache.putBytes(url, bytes) }
        return bytes
    }

    private suspend fun downloadToCache(url: String, type: AudioSourceType): File? {
        val bytes = bytesFor(url, type) ?: return null
        // The byte cache owns the file; resolve its path the same way.
        return withContext(Dispatchers.IO) {
            runCatching {
                val file = diskCache.fileFor(url)
                if (!file.isFile || file.length() == 0L) file.writeBytes(bytes)
                file.setLastModified(System.currentTimeMillis())
                file
            }.getOrNull()
        }
    }

    private suspend fun playFile(file: File): Boolean = withContext(Dispatchers.IO) {
        mutex.withLock {
            runCatching { player?.release() }
            player = null
            try {
                val mp = MediaPlayer().apply {
                    setDataSource(file.absolutePath)
                    prepare()
                    start()
                }
                mp.setOnCompletionListener { runCatching { it.release() } }
                mp.setOnErrorListener { errored, _, _ -> runCatching { errored.release() }; true }
                player = mp
                true
            } catch (_: Exception) {
                false
            }
        }
    }

    /** Stops any in-flight playback. */
    suspend fun stop() = withContext(Dispatchers.IO) {
        mutex.withLock {
            runCatching {
                player?.stop()
                player?.release()
            }
            player = null
        }
    }

    // ---- Anki-bound download ----

    /** Downloaded audio ready to hand to Anki's media store. */
    data class AnkiAudio(
        val fileName: String,
        val bytes: ByteArray,
        val mimeType: String,
        /** Source the audio came from (for `mangajisho_audio_<service>_` names). */
        val source: AudioSourceType
    )

    /**
     * Downloads the first playable audio across the priority order for
     * `{audio}` template markers / Anki uploads. Null when none found.
     * Bytes come from the shared disk cache when already downloaded.
     */
    suspend fun fetchForAnki(term: String, reading: String): AnkiAudio? =
        withContext(Dispatchers.IO) {
            for (type in enabledOrdered()) {
                val infos = getAudioInfos(term, reading, type)
                for (info in infos) {
                    val bytes = bytesFor(info.url, type) ?: continue
                    val ext = AudioDownloader.extensionFor(info.url, null)
                    val mime = when (ext) {
                        "wav" -> "audio/wav"
                        "ogg" -> "audio/ogg"
                        else -> "audio/mpeg"
                    }
                    val fileName = "${audioBaseName(type.id)}.$ext"
                    return@withContext AnkiAudio(fileName, bytes, mime, type)
                }
            }
            null
        }

    // ---- Persistence ----

    private fun persist() {
        val order = JSONArray()
        val disabled = JSONArray()
        _sources.value.forEach { source ->
            order.put(source.type.id)
            if (!source.enabled) disabled.put(source.type.id)
        }
        prefs.edit()
            .putString(KEY_ORDER, order.toString())
            .putString(KEY_DISABLED, disabled.toString())
            .apply()
    }

    private fun restoreOrder(): List<Pair<AudioSourceType, Boolean>> {
        val disabled = try {
            prefs.getString(KEY_DISABLED, null)?.let { raw ->
                JSONArray(raw).let { arr -> (0 until arr.length()).map { arr.getString(it) }.toSet() }
            } ?: emptySet()
        } catch (_: Exception) {
            emptySet()
        }
        val order = try {
            prefs.getString(KEY_ORDER, null)?.let { raw ->
                JSONArray(raw).let { arr ->
                    (0 until arr.length()).mapNotNull { AudioSourceType.fromId(arr.optString(it)) }
                }
            }
        } catch (_: Exception) {
            null
        }
        val ordered = if (order.isNullOrEmpty()) {
            AudioSourceType.DEFAULT_ORDER
        } else {
            // Drop unknown ids, append any new sources missing from storage.
            (order + AudioSourceType.entries.filter { it !in order }).distinct()
        }
        return ordered.map { it to (it.id !in disabled) }
    }

    companion object {
        const val PREFS_NAME = "mangajisho_audio"
        private const val KEY_ORDER = "audio_order"
        private const val KEY_DISABLED = "audio_disabled"

        /** True when any card-format field value uses the `{audio}` marker. */
        fun usesAudioMarker(fieldValues: Collection<String>): Boolean =
            fieldValues.any { AUDIO_MARKER_REGEX.containsMatchIn(it) }

        private val AUDIO_MARKER_REGEX = Regex("\\{audio\\}")
    }
}

/**
 * Yomitan-style media basename: service-stamped and timestamped, never
 * word-named (`mangajisho_audio_<service>_<yyyyMMdd_HHmmss_SSS>`, UTC, no
 * extension — AnkiDroid's provider derives the extension from the MIME type
 * and appends its own suffix, so passing an extension here would double it).
 * Top-level so JVM unit tests can call it without an Android `Context`.
 */
internal fun audioBaseName(serviceId: String, nowMs: Long = System.currentTimeMillis()): String {
    val stamp = java.text.SimpleDateFormat("yyyyMMdd_HHmmss_SSS", java.util.Locale.US).apply {
        timeZone = java.util.TimeZone.getTimeZone("UTC")
    }.format(java.util.Date(nowMs))
    return "mangajisho_audio_${serviceId}_${stamp}"
}
