package app.mangajisho.audio

import android.content.Context
import android.content.SharedPreferences
import android.media.MediaPlayer
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.supervisorScope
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

    private val _timeoutMs = MutableStateFlow(restoreTimeoutMs())
    /** Network timeout (connect + read) for audio resolution and downloads. */
    val timeoutMs: StateFlow<Int> = _timeoutMs.asStateFlow()

    /** Sets the audio network timeout (clamped to [MIN_TIMEOUT_MS]..[MAX_TIMEOUT_MS]). */
    suspend fun setTimeoutMs(ms: Int) = withContext(Dispatchers.Default) {
        val coerced = coerceAudioTimeoutMs(ms)
        mutex.withLock {
            if (_timeoutMs.value == coerced) return@withContext
            _timeoutMs.value = coerced
            prefs.edit().putInt(KEY_TIMEOUT_MS, coerced).apply()
        }
    }

    private val _debugEnabled = MutableStateFlow(restoreDebugEnabled())
    /** Whether entries show the per-source audio debug button. */
    val debugEnabled: StateFlow<Boolean> = _debugEnabled.asStateFlow()

    /** Shows/hides the per-source audio debug button on dictionary entries. */
    suspend fun setDebugEnabled(enabled: Boolean) = withContext(Dispatchers.Default) {
        mutex.withLock {
            if (_debugEnabled.value == enabled) return@withContext
            _debugEnabled.value = enabled
            prefs.edit().putBoolean(KEY_DEBUG_ENABLED, enabled).apply()
        }
    }

    private val _parallel = MutableStateFlow(restoreParallel())
    /**
     * Resolve audio sources concurrently instead of one by one. Off by
     * default (sequential priority-order lookup, as before).
     */
    val parallel: StateFlow<Boolean> = _parallel.asStateFlow()

    /** Resolves sources at the same time (on) or one by one (off). */
    suspend fun setParallel(enabled: Boolean) = withContext(Dispatchers.Default) {
        mutex.withLock {
            if (_parallel.value == enabled) return@withContext
            _parallel.value = enabled
            prefs.edit().putBoolean(KEY_PARALLEL, enabled).apply()
        }
    }

    private val _parallelPreferPriority = MutableStateFlow(restoreParallelPreferPriority())
    /**
     * Parallel mode only: true waits for the highest-priority source that has
     * audio (same result as sequential, but as fast as the slowest source);
     * false plays the fastest source that has audio.
     */
    val parallelPreferPriority: StateFlow<Boolean> = _parallelPreferPriority.asStateFlow()

    /** In parallel mode, wait for priority order (on) or race (off). */
    suspend fun setParallelPreferPriority(prefer: Boolean) = withContext(Dispatchers.Default) {
        mutex.withLock {
            if (_parallelPreferPriority.value == prefer) return@withContext
            _parallelPreferPriority.value = prefer
            prefs.edit().putBoolean(KEY_PARALLEL_PREFER_PRIORITY, prefer).apply()
        }
    }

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
    ): List<AudioDownloader.AudioInfo> {
        val timeout = _timeoutMs.value
        return AudioDownloader.resolveSourceInfos(
            term, reading, type,
            fetch = { url -> AudioDownloader.fetchText(url, timeout) },
            post = { url, body -> AudioDownloader.postJson(url, body, timeout) }
        )
    }

    /**
     * Every source's resolution outcome for the debug view, in priority
     * order. Sources resolve concurrently (total time is the slowest source,
     * not the sum); the returned list still matches [_sources] order. Each
     * source carries its own resolve time, and the total is logged, so a
     * slow debug open can be attributed on-device (logcat `AudioParallel`).
     */
    suspend fun getDebugSources(
        term: String,
        reading: String
    ): List<AudioDebugPageBuilder.DebugSource> {
        val startMs = android.os.SystemClock.elapsedRealtime()
        return mapParallel(_sources.value) { state ->
            val sourceStartMs = android.os.SystemClock.elapsedRealtime()
            getAudioInfosDetailed(term, reading, state.type).fold(
                onSuccess = { infos ->
                    AudioDebugPageBuilder.DebugSource(
                        state.type, state.enabled, infos, null,
                        elapsedMs = android.os.SystemClock.elapsedRealtime() - sourceStartMs
                    )
                },
                onFailure = { e ->
                    AudioDebugPageBuilder.DebugSource(
                        state.type, state.enabled, null, e.message ?: e.toString(),
                        elapsedMs = android.os.SystemClock.elapsedRealtime() - sourceStartMs
                    )
                }
            ).also { source ->
                android.util.Log.d(
                    TAG,
                    "debug ${state.type.id} resolved in ${source.elapsedMs}ms " +
                        "(${source.infos?.size?.toString() ?: "error"})"
                )
            }
        }.also { sources ->
            android.util.Log.d(
                TAG,
                "debug ${sources.size} sources resolved in " +
                    "${android.os.SystemClock.elapsedRealtime() - startMs}ms (parallel)"
            )
        }
    }

    // ---- Playback ----

    /**
     * Plays the first available audio across the enabled sources. Returns true
     * on success; posts [lastError] and returns false when nothing playable
     * was found.
     *
     * Lookup mode (see [parallel]/[parallelPreferPriority]): sequential walks
     * sources in priority order and stops at the first hit; parallel resolves
     * them at the same time and either still takes the highest-priority hit
     * (same result, as fast as the slowest source) or races and plays the
     * fastest hit.
     */
    suspend fun play(term: String, reading: String): Boolean =
        withContext(Dispatchers.Default) {
            val ordered = enabledOrdered()
            if (ordered.isEmpty()) {
                _lastError.value = "No audio sources enabled"
                return@withContext false
            }
            for ((type, infos) in preferredHits(term, reading, ordered)) {
                for (info in infos) {
                    if (playInfo(info.url, type, quiet = true)) return@withContext true
                }
            }
            _lastError.value = "No audio found for $term"
            false
        }

    /**
     * Per-source infos in the order they should be tried: sequential and
     * priority-parallel return every source in priority order (hits and
     * misses — callers skip empties); fastest-parallel returns only the
     * winning source's infos (or empty when every source missed).
     */
    private suspend fun preferredHits(
        term: String,
        reading: String,
        ordered: List<AudioSourceType>
    ): List<Pair<AudioSourceType, List<AudioDownloader.AudioInfo>>> {
        if (!_parallel.value) {
            return ordered.map { type -> type to getAudioInfos(term, reading, type) }
        }
        if (_parallelPreferPriority.value) {
            return mapParallel(ordered) { type -> type to getAudioInfos(term, reading, type) }
        }
        return fastestHit(term, reading, ordered)?.let { listOf(it) } ?: emptyList()
    }

    /**
     * Races the sources: returns the first source that resolves to a
     * non-empty info list (losers are cancelled); null when every source
     * missed. A miss never wins the race — only a hit does.
     */
    private suspend fun fastestHit(
        term: String,
        reading: String,
        ordered: List<AudioSourceType>
    ): Pair<AudioSourceType, List<AudioDownloader.AudioInfo>>? = supervisorScope {
        val channel = Channel<Pair<AudioSourceType, List<AudioDownloader.AudioInfo>>>(Channel.UNLIMITED)
        val jobs = ordered.map { type ->
            async {
                val infos = runCatching { getAudioInfos(term, reading, type) }.getOrDefault(emptyList())
                channel.send(type to infos)
            }
        }
        try {
            var remaining = jobs.size
            while (remaining > 0) {
                val result = channel.receive()
                remaining--
                if (result.second.isNotEmpty()) return@supervisorScope result
            }
            null
        } finally {
            jobs.forEach { it.cancel() }
            channel.close()
        }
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
        val timeout = _timeoutMs.value
        val bytes = runCatching { AudioDownloader.downloadBytes(url, timeout) }.getOrNull()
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
                val mp = MediaPlayer()
                try {
                    mp.setDataSource(file.absolutePath)
                    mp.prepare()
                    mp.start()
                } catch (e: Exception) {
                    // setDataSource/prepare can throw on a corrupt or
                    // unsupported cached file; release before propagating so a
                    // failed playback does not leak a native MediaPlayer.
                    runCatching { mp.release() }
                    throw e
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
     * Downloads the first playable audio for `{audio}` template markers /
     * Anki uploads. Null when none found. Bytes come from the shared disk
     * cache when already downloaded. Follows the same lookup mode as [play].
     */
    suspend fun fetchForAnki(term: String, reading: String): AnkiAudio? =
        withContext(Dispatchers.IO) {
            for ((type, infos) in preferredHits(term, reading, enabledOrdered())) {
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

    private fun restoreTimeoutMs(): Int {
        return try {
            coerceAudioTimeoutMs(prefs.getInt(KEY_TIMEOUT_MS, DEFAULT_TIMEOUT_MS))
        } catch (_: Exception) {
            DEFAULT_TIMEOUT_MS
        }
    }

    private fun restoreDebugEnabled(): Boolean {
        return try {
            prefs.getBoolean(KEY_DEBUG_ENABLED, DEFAULT_DEBUG_ENABLED)
        } catch (_: Exception) {
            DEFAULT_DEBUG_ENABLED
        }
    }

    private fun restoreParallel(): Boolean {
        return try {
            prefs.getBoolean(KEY_PARALLEL, DEFAULT_PARALLEL)
        } catch (_: Exception) {
            DEFAULT_PARALLEL
        }
    }

    private fun restoreParallelPreferPriority(): Boolean {
        return try {
            prefs.getBoolean(KEY_PARALLEL_PREFER_PRIORITY, DEFAULT_PARALLEL_PREFER_PRIORITY)
        } catch (_: Exception) {
            DEFAULT_PARALLEL_PREFER_PRIORITY
        }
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
        private const val TAG = "AudioParallel"
        private const val KEY_ORDER = "audio_order"
        private const val KEY_DISABLED = "audio_disabled"
        private const val KEY_TIMEOUT_MS = "audio_timeout_ms"
        private const val KEY_DEBUG_ENABLED = "audio_debug_enabled"
        private const val KEY_PARALLEL = "audio_parallel"
        private const val KEY_PARALLEL_PREFER_PRIORITY = "audio_parallel_prefer_priority"

        /** Default network timeout for audio resolution/downloads. */
        const val DEFAULT_TIMEOUT_MS = 15_000

        /** Bounds for the user-configurable audio network timeout. */
        const val MIN_TIMEOUT_MS = 5_000
        const val MAX_TIMEOUT_MS = 60_000

        /** Default for the per-entry audio debug button (on, as before). */
        const val DEFAULT_DEBUG_ENABLED = true

        /** Default lookup mode: sequential priority-order (as before). */
        const val DEFAULT_PARALLEL = false

        /** Default parallel mode: wait for the highest-priority hit. */
        const val DEFAULT_PARALLEL_PREFER_PRIORITY = true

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

/**
 * Clamps a user-supplied audio network timeout into
 * [AudioManager.MIN_TIMEOUT_MS]..[AudioManager.MAX_TIMEOUT_MS].
 * Top-level so JVM unit tests can call it without an Android `Context`.
 */
internal fun coerceAudioTimeoutMs(ms: Int): Int =
    ms.coerceIn(AudioManager.MIN_TIMEOUT_MS, AudioManager.MAX_TIMEOUT_MS)

/**
 * Runs [block] for every item concurrently and returns the results in input
 * order. Failures are isolated per item (supervisor scope), so one
 * slow/failing source never takes down the others.
 * Top-level so JVM unit tests can call it without an Android `Context`.
 */
internal suspend fun <T, R> mapParallel(items: List<T>, block: suspend (T) -> R): List<R> =
    supervisorScope {
        items.map { item -> async { block(item) } }.awaitAll()
    }
