package app.mangajisho.dictionary

import android.content.SharedPreferences
import app.mangajisho.net.BoundedStreams
import de.manhhao.hoshi.HoshiDicts
import de.manhhao.hoshi.ImportResult
import de.manhhao.hoshi.LookupResult
import java.io.File
import java.util.zip.ZipFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

data class ImportedDictionary(
    val name: String,
    val storagePath: String,
    val kind: DictionaryKind,
    val termCount: Long,
    val metaCount: Long,
    val enabled: Boolean = true
)

enum class DictionaryKind { TERM, FREQUENCY, PITCH }

/**
 * Tag metadata from a dictionary's `tag_bank_*.json` files:
 * `[name, category, order, notes, score]`.
 *
 * hoshidicts drops tag banks at import (only the tag *names* referenced by
 * term entries survive in [de.manhhao.hoshi.GlossaryEntry]), so the manager
 * parses them app-side straight from the source zips. This mirrors Yomitan,
 * which resolves every definition/headword tag against the tag bank for its
 * display name, category (tag color), notes (tooltip) and sort order.
 */
data class DictionaryTagInfo(
    val name: String,
    val category: String,
    val order: Int,
    val notes: String,
    val score: Int
)

/** Live progress of a `importFromZipDir` run, or null when idle. */
data class DictionaryImportProgress(
    val currentZip: String? = null,
    val completed: Int = 0,
    val total: Int = 0,
    val fraction: Float = 0f,
    /** Bytes of the zips before [currentZip] (fully done). */
    val completedBytes: Long = 0L,
    /** Total bytes across all zips in this run. 0 = unknown, fall back to count. */
    val totalBytes: Long = 0L,
    /** Size of [currentZip] in bytes. */
    val currentBytes: Long = 0L
) {
    /**
     * Overall 0..1 progress, weighted by zip size when sizes are known
     * (a 500 MB dictionary moves the bar far more than a 5 MB one).
     * Falls back to equal per-dictionary weighting when [totalBytes] is 0.
     */
    fun overallFraction(): Float {
        if (totalBytes > 0) {
            return ((completedBytes + fraction * currentBytes).toDouble() / totalBytes)
                .toFloat().coerceIn(0f, 1f)
        }
        if (total <= 0) return 0f
        return ((completed + fraction) / total).coerceIn(0f, 1f)
    }
}

/** A zip that could not be imported. */
data class DictionaryImportFailure(
    val fileName: String,
    val reason: String
)

/**
 * Live progress of a "download recommended dictionaries" run, or null when
 * idle. Distinct from [DictionaryImportProgress], which covers the blocking
 * import that follows once the zips are on disk.
 */
data class DictionaryDownloadProgress(
    val currentName: String? = null,
    val completed: Int = 0,
    val total: Int = 0,
    val fraction: Float = 0f,
    /** Bytes of the specs before [currentName] (fully downloaded). */
    val bytesDownloaded: Long = 0L,
    /** Total bytes across all specs in this run. */
    val totalBytes: Long = 0L
)

/**
 * Manages Yomitan dictionaries via hoshidicts.
 *
 * Dictionaries are loaded from a directory of Yomitan `.zip` files on disk.
 * Imports into hoshidicts' custom storage under [storageDir], then rebuilds the
 * query so [lookup] returns Yomitan-style results.
 *
 * Imported dictionaries are cached: once the materialized output (marked by
 * hoshidicts' `.hoshidicts_2` file) exists under the deterministic storage path
 * (`storageDir/<index.json title>`), subsequent launches skip the expensive
 * re-import and only re-mmap the existing output. The active set, priority
 * order and enabled flags are persisted in [prefs].
 *
 * All calls are blocking; use [withContext(Dispatchers.Default/IO)] around them.
 */
class DictionaryManager(
    private val hoshi: HoshiDicts = HoshiDicts(),
    private val storageDir: File,
    private val prefs: SharedPreferences
) {
    private var session: Long = 0
    private val mutex = Mutex()

    @Volatile
    private var initialized = false

    private val _dictionaries = MutableStateFlow<List<ImportedDictionary>>(emptyList())

    /**
     * Dictionary titles whose scripts are trusted (their glossary hrefs are
     * kept verbatim instead of sanitized). Default off; persisted in [prefs].
     * Keyed by title because the renderer resolves tags/links by title.
     */
    private val _scriptsAllowed = MutableStateFlow(readScriptsAllowed(prefs))
    val scriptsAllowed: StateFlow<Set<String>> = _scriptsAllowed.asStateFlow()

    /**
     * Whether result WebViews may fetch external HTTP(S) subresources referenced
     * by imported dictionary stylesheets. Disabled by default; inline dictionary
     * media and the app's own local result origin remain available.
     */
    private val _externalResourcesAllowed =
        MutableStateFlow(prefs.getBoolean(KEY_EXTERNAL_RESOURCES, false))
    val externalResourcesAllowed: StateFlow<Boolean> = _externalResourcesAllowed.asStateFlow()

    private val _importProgress = MutableStateFlow<DictionaryImportProgress?>(null)
    private val _importFailures = MutableStateFlow<List<DictionaryImportFailure>>(emptyList())
    private val _downloadProgress = MutableStateFlow<DictionaryDownloadProgress?>(null)

    /** Active dictionaries in priority order (index 0 = highest priority). */
    val dictionaries: StateFlow<List<ImportedDictionary>> = _dictionaries.asStateFlow()

    /**
     * Tag metadata by dictionary title, then tag name. Replaced atomically
     * whenever tags are (re)loaded so readers never need the mutex.
     */
    @Volatile
    private var tagSnapshot: Map<String, Map<String, DictionaryTagInfo>> = emptyMap()

    /**
     * Parsed `index.json` title + `tag_bank_*.json` per source zip, keyed by
     * absolute path and validated by the zip's size/mtime. Cache check, parse
     * and write share one lock, so two concurrent callers never parse the same
     * zip twice (previously the check and the fill were separate `synchronized`
     * blocks).
     */
    private data class ZipMeta(val title: String?, val tags: Map<String, DictionaryTagInfo>)

    private val zipMetaCache = HashMap<String, Pair<String, ZipMeta>>()

    /** Paths last registered with hoshidicts, so a no-op rebuild can be skipped. */
    private var lastQueryTerms: List<String>? = null
    private var lastQueryFreqs: List<String>? = null
    private var lastQueryPitches: List<String>? = null

    private fun zipMeta(zip: File): ZipMeta = synchronized(zipMetaCache) {
        val key = zip.absolutePath
        // A plain "mtime:length" pair, not a mixed numeric stamp: the old
        // `(mtime shl 20) xor length` could collide two different files onto
        // the same stamp, which makes a stale parse a permanent cache hit.
        val stamp = "${zip.lastModified()}:${zip.length()}"
        zipMetaCache[key]?.let { (cachedStamp, meta) -> if (cachedStamp == stamp) return meta }
        val meta = parseZipMeta(zip)
        if (zipMetaCache.size > 64) zipMetaCache.clear()
        zipMetaCache[key] = stamp to meta
        meta
    }

    private fun parseZipMeta(zip: File): ZipMeta = try {
        ZipFile(zip).use { zf ->
            // Some dictionaries nest banks under a subfolder; index.json is at root.
            val title = zf.getEntry("index.json")?.let { entry ->
                val content = zf.getInputStream(entry).use {
                    BoundedStreams.readText(
                        it,
                        minOf(entry.size, DictionaryArchiveLimits.MAX_INDEX_BYTES),
                        entry.size
                    )
                }
                JSONObject(content).optString("title").takeIf { it.isNotBlank() }
            }
            val tags = HashMap<String, DictionaryTagInfo>()
            var tagBanks = 0
            var tagBytes = 0L
            var tagEntries = 0
            val entries = zf.entries()
            while (entries.hasMoreElements()) {
                val bank = entries.nextElement()
                if (bank.isDirectory) continue
                val base = bank.name.substringAfterLast('/')
                if (!base.startsWith("tag_bank_") || !base.endsWith(".json")) continue
                tagBanks++
                if (tagBanks > DictionaryArchiveLimits.MAX_TAG_BANKS) {
                    throw DictionaryArchiveLimits.LimitException(
                        "Dictionary has more than ${DictionaryArchiveLimits.MAX_TAG_BANKS} tag banks"
                    )
                }
                if (bank.size < 0L || bank.size > DictionaryArchiveLimits.MAX_TAG_BANK_BYTES ||
                    bank.size > DictionaryArchiveLimits.MAX_TAG_TOTAL_BYTES - tagBytes
                ) {
                    throw DictionaryArchiveLimits.LimitException("Tag banks exceed the supported size limits")
                }
                tagBytes += bank.size
                val content = zf.getInputStream(bank).use {
                    BoundedStreams.readText(
                        it,
                        minOf(bank.size, DictionaryArchiveLimits.MAX_TAG_BANK_BYTES),
                        bank.size
                    )
                }
                val arr = JSONArray(content)
                if (arr.length() > DictionaryArchiveLimits.MAX_TAGS - tagEntries) {
                    throw DictionaryArchiveLimits.LimitException(
                        "Dictionary has more than ${DictionaryArchiveLimits.MAX_TAGS} tags"
                    )
                }
                tagEntries += arr.length()
                for (i in 0 until arr.length()) {
                    val entry = arr.optJSONArray(i) ?: continue
                    val name = entry.optString(0).takeIf { it.isNotEmpty() } ?: continue
                    tags[name] = DictionaryTagInfo(
                        name = name,
                        category = entry.optString(1),
                        order = entry.optInt(2),
                        notes = entry.optString(3),
                        score = entry.optInt(4)
                    )
                }
            }
            ZipMeta(title, tags)
        }
    } catch (e: DictionaryArchiveLimits.LimitException) {
        throw e
    } catch (e: Exception) {
        // A missing/invalid index.json or unreadable bank yields null/empty.
        ZipMeta(null, emptyMap())
    }

    /** Live import progress, or null when no import is running. */
    val importProgress: StateFlow<DictionaryImportProgress?> = _importProgress.asStateFlow()

    /** Zips that failed to import during the last scan. */
    val importFailures: StateFlow<List<DictionaryImportFailure>> = _importFailures.asStateFlow()

    /** Live progress of a recommended-dictionary download, or null when idle. */
    val downloadProgress: StateFlow<DictionaryDownloadProgress?> = _downloadProgress.asStateFlow()

    /** Resolves a tag name against a dictionary's tag bank (null when unknown). */
    fun getTag(dictName: String, tagName: String): DictionaryTagInfo? =
        tagSnapshot[dictName]?.get(tagName)

    /** Whether [title]'s dictionary scripts are trusted (default false). */
    fun isScriptsAllowed(title: String): Boolean = _scriptsAllowed.value.contains(title)

    /**
     * Trusts or untrusts a dictionary's scripts. Takes effect on the next
     * render (open results re-render on the next search/lookup).
     */
    fun setScriptsAllowed(title: String, allowed: Boolean) {
        val next = if (allowed) {
            _scriptsAllowed.value + title
        } else {
            _scriptsAllowed.value - title
        }
        if (next == _scriptsAllowed.value) return
        _scriptsAllowed.value = next
        persistScriptsAllowed(next)
    }

    /** Enables/disables external stylesheet resources in dictionary result pages. */
    fun setExternalResourcesAllowed(allowed: Boolean) {
        if (_externalResourcesAllowed.value == allowed) return
        _externalResourcesAllowed.value = allowed
        prefs.edit().putBoolean(KEY_EXTERNAL_RESOURCES, allowed).apply()
    }

    /**
     * Lines for a dictionary tag's tooltip, mirroring Yomitan's
     * `dictionaryTag.content` (title, revision, author, description, URL).
     * Read from the imported `index.json` under the storage dir. Cached per
     * file (mtime+length validates) so a page build with N entries parses it
     * once per dictionary, not once per entry.
     */
    private data class DictionaryMeta(val stamp: String, val lines: List<String>)
    private val metaCache = HashMap<String, DictionaryMeta>()

    fun getDictionaryMeta(title: String): List<String> {
        val fallback = listOf(title)
        val dir = DictionaryStoragePath.resolve(storageDir, title) ?: return fallback
        val file = File(dir, "index.json")
        if (!file.isFile) return fallback
        val stamp = "${file.lastModified()}:${file.length()}"
        synchronized(metaCache) {
            metaCache[file.absolutePath]?.let { cached -> if (cached.stamp == stamp) return cached.lines }
        }
        val lines = try {
            val o = JSONObject(file.readText())
            buildList {
                add(o.optString("title", title).ifBlank { title })
                o.optString("revision").takeIf { it.isNotBlank() }?.let { add("rev.$it") }
                o.optString("author").takeIf { it.isNotBlank() }?.let { add("Author: $it") }
                o.optString("description").takeIf { it.isNotBlank() }?.let { add("Description: $it") }
                o.optString("url").takeIf { it.isNotBlank() }?.let { add("URL: $it") }
            }
        } catch (e: Exception) {
            fallback
        }
        synchronized(metaCache) {
            if (metaCache.size > 64) metaCache.clear()
            metaCache[file.absolutePath] = DictionaryMeta(stamp, lines)
        }
        return lines
    }

    /**
     * Scans [zipDir] for `*.zip` Yomitan dictionaries and imports any that are
     * new. Already-imported dictionaries (materialized output present) are
     * picked up from cache without re-importing, and a dictionary whose source
     * `.zip` has since been removed is kept as long as its materialized output
     * survives — dropping it would silently remove it from every lookup.
     * Rebuilds the query afterwards. Returns the imported dictionaries in
     * priority order. Progress is reported through [importProgress]; failed zips
     * through [importFailures].
     */
    suspend fun importFromZipDir(zipDir: File): List<ImportedDictionary> = withContext(Dispatchers.Default) {
        mutex.withLock {
            ensureInitializedLocked()
            if (!zipDir.isDirectory) {
                _dictionaries.value = emptyList()
                _importProgress.value = null
                _importFailures.value = emptyList()
                return@withContext emptyList()
            }

            restorePersistedState()

            val zips = zipDir.listFiles { f -> f.isFile && f.extension.equals("zip", true) }
                ?.sortedBy { it.name }
                ?: emptyList()
            val failures = mutableListOf<DictionaryImportFailure>()
            _importFailures.value = emptyList()

            val imported = mutableListOf<ImportedDictionary>()
            // Size-weighted progress: a 500 MB zip moves the bar far more
            // than a 5 MB one (previously every zip had equal weight).
            val zipSizes = zips.map { runCatching { it.length() }.getOrDefault(0L) }
            val totalBytes = zipSizes.sum()
            var doneBytes = 0L
            zips.forEachIndexed { index, zip ->
                _importProgress.value = DictionaryImportProgress(
                    currentZip = zip.name,
                    completed = index,
                    total = zips.size,
                    completedBytes = doneBytes,
                    totalBytes = totalBytes,
                    currentBytes = zipSizes[index]
                )
                when (val outcome = importLocked(
                    zip, index, zips.size, doneBytes, totalBytes, zipSizes[index]
                )) {
                    is ImportOutcome.Success -> {
                        val dict = outcome.dictionary
                        if (imported.none { it.storagePath == dict.storagePath }) {
                            imported.add(dict)
                        }
                    }
                    is ImportOutcome.Failed -> {
                        failures.add(DictionaryImportFailure(zip.name, outcome.reason))
                        // Failed zips are deleted so no data lingers and they are
                        // not re-attempted on the next scan.
                        runCatching { zip.delete() }
                    }
                }
                doneBytes += zipSizes[index]
                _importProgress.value = DictionaryImportProgress(
                    currentZip = zip.name,
                    completed = index + 1,
                    total = zips.size,
                    fraction = 1f,
                    completedBytes = doneBytes,
                    totalBytes = totalBytes,
                    currentBytes = zipSizes[index]
                )
            }
            _importProgress.value = null

            // Keep existing priority order for known dictionaries, append new
            // ones; then sink disabled entries to the bottom (enabled flags
            // survive via importLocked, fresh imports default to enabled).
            //
            // `restorePersistedState` loaded the previous list, so anything the
            // zip scan did not mention is a dictionary whose **source zip is
            // gone but whose materialized output is still on disk** — the
            // normal state after a user reclaims ~1 GB by deleting the zips
            // they imported from. Filtering those out (only paths seen in
            // `imported` survive) silently emptied the list and
            // `rebuildLocked` then registered nothing: every lookup returned
            // empty and the furigana segmenter could not split a single run,
            // with no error anywhere. Keep them, as long as the data is still
            // actually there.
            val currentOrder = _dictionaries.value.map { it.storagePath }
            val present = (imported.map { it.storagePath } + currentOrder).toSet()
            val byPath = imported.associateBy { it.storagePath }
            val carriedOver = _dictionaries.value.filter {
                it.storagePath !in byPath && hasMaterializedOutput(it.storagePath)
            }
            val orderedPaths = currentOrder.filter { it in present } +
                imported.filter { it.storagePath !in currentOrder }.map { it.storagePath }
            val byPathOrCarried = byPath + carriedOver.associateBy { it.storagePath }
            val scanned = orderedPaths.mapNotNull { byPathOrCarried[it] }
            val merged = scanned.filter { it.enabled } + scanned.filterNot { it.enabled }

            _dictionaries.value = replaceSupersededUpdatableVersions(merged, zipDir)
            _importFailures.value = failures
            persistState()
            rebuildLocked()
            merged
        }
    }

    /**
     * Imports [zips] (files just picked by the user) without re-scanning the
     * whole [zipDir], so other dictionaries in the folder are not re-attempted.
     * Each successfully imported dictionary is merged into the active list in
     * priority order. Progress is reported through [importProgress]; failures
     * through [importFailures]. Failed zips are deleted so no data lingers.
     */
    suspend fun importZipFiles(zipDir: File, zips: List<File>): List<ImportedDictionary> =
        withContext(Dispatchers.Default) {
            mutex.withLock {
                ensureInitializedLocked()
                restorePersistedState()

                val failures = mutableListOf<DictionaryImportFailure>()
                _importFailures.value = emptyList()

                val imported = mutableListOf<ImportedDictionary>()
                val zipSizes = zips.map { runCatching { it.length() }.getOrDefault(0L) }
                val totalBytes = zipSizes.sum()
                var doneBytes = 0L
                zips.forEachIndexed { index, zip ->
                    _importProgress.value = DictionaryImportProgress(
                        currentZip = zip.name,
                        completed = index,
                        total = zips.size,
                        completedBytes = doneBytes,
                        totalBytes = totalBytes,
                        currentBytes = zipSizes[index]
                    )
                    when (val outcome = importLocked(
                        zip, index, zips.size, doneBytes, totalBytes, zipSizes[index]
                    )) {
                        is ImportOutcome.Success -> {
                            val dict = outcome.dictionary
                            if (imported.none { it.storagePath == dict.storagePath } &&
                                _dictionaries.value.none { it.storagePath == dict.storagePath }
                            ) {
                                imported.add(dict)
                            }
                        }
                        is ImportOutcome.Failed -> {
                            failures.add(DictionaryImportFailure(zip.name, outcome.reason))
                            runCatching { zip.delete() }
                        }
                    }
                    doneBytes += zipSizes[index]
                    _importProgress.value = DictionaryImportProgress(
                        currentZip = zip.name,
                        completed = index + 1,
                        total = zips.size,
                        fraction = 1f,
                        completedBytes = doneBytes,
                        totalBytes = totalBytes,
                        currentBytes = zipSizes[index]
                    )
                }
                _importProgress.value = null
                _importFailures.value = failures

                // Fresh imports are enabled: slot them at the end of the
                // enabled block so disabled entries stay at the bottom.
                val current = _dictionaries.value.toMutableList()
                imported.forEach { current.add(firstDisabledIndex(current), it) }
                _dictionaries.value = replaceSupersededUpdatableVersions(current, zipDir)
                persistState()
                rebuildLocked()
                _dictionaries.value
            }
        }

    /**
     * Downloads [specs] into [zipDir] (verifying each against its pinned
     * SHA-256) and imports them like any user-picked zip. Progress is reported
     * through [downloadProgress] while fetching and [importProgress] while
     * importing. A failure in any download aborts the run and propagates to the
     * caller; already-verified zips stay on disk for a later retry.
     */
    suspend fun downloadRecommended(
        zipDir: File,
        specs: List<RecommendedDictionary>
    ): List<ImportedDictionary> {
        if (specs.isEmpty()) return _dictionaries.value
        zipDir.mkdirs()
        val total = specs.sumOf { it.sizeBytes }
        val dests = mutableListOf<File>()
        try {
            var done = 0L
            specs.forEachIndexed { index, spec ->
                val dest = File(zipDir, spec.fileName)
                fun publish(bytes: Long) {
                    _downloadProgress.value = DictionaryDownloadProgress(
                        currentName = spec.name,
                        completed = index,
                        total = specs.size,
                        fraction = if (total > 0) {
                            (bytes.toFloat() / total).coerceIn(0f, 1f)
                        } else {
                            0f
                        },
                        bytesDownloaded = done + bytes,
                        totalBytes = total
                    )
                }
                publish(0L)
                DictionaryDownloader.download(spec, dest) { written -> publish(written) }
                done += spec.sizeBytes
                dests.add(dest)
            }
        } finally {
            _downloadProgress.value = null
        }
        return importZipFiles(zipDir, dests)
    }

    /** Removes a reported import failure for [fileName] from the UI. */
    fun dismissImportFailure(fileName: String) {
        _importFailures.value = _importFailures.value.filterNot { it.fileName == fileName }
    }

    /**
     * Enable/disable a dictionary. Rebuilds the query immediately. Disabled
     * dictionaries sink to the bottom of the list automatically; re-enabling
     * lifts one back to the end of the enabled (priority) block.
     */
    suspend fun setEnabled(storagePath: String, enabled: Boolean) = withContext(Dispatchers.Default) {
        mutex.withLock {
            ensureInitializedLocked()
            val list = _dictionaries.value.toMutableList()
            val index = list.indexOfFirst { it.storagePath == storagePath }
            if (index < 0 || list[index].enabled == enabled) return@withContext
            val dict = list.removeAt(index).copy(enabled = enabled)
            if (enabled) {
                list.add(firstDisabledIndex(list), dict)
            } else {
                list.add(dict)
            }
            _dictionaries.value = list
            persistState()
            rebuildLocked()
        }
    }

    /**
     * Moves the item at [fromIndex] to [toIndex] (drag-reorder): a single
     * persist + query rebuild per gesture.
     */
    suspend fun move(fromIndex: Int, toIndex: Int) = withContext(Dispatchers.Default) {
        mutex.withLock {
            ensureInitializedLocked()
            val list = _dictionaries.value.toMutableList()
            if (fromIndex !in list.indices || toIndex !in list.indices || fromIndex == toIndex) return@withContext
            val dict = list.removeAt(fromIndex)
            list.add(toIndex, dict)
            _dictionaries.value = list
            persistState()
            rebuildLocked()
        }
    }

    /**
     * Renames a dictionary for the list view only. Only the display [name]
     * changes — the storage path, dictionary title keys (scripts trust,
     * tag banks) and query setup are untouched. Blank names are ignored.
     * Persisted via the existing meta blob, so the alias survives restarts.
     */
    suspend fun rename(storagePath: String, newName: String) = withContext(Dispatchers.Default) {
        mutex.withLock {
            ensureInitializedLocked()
            val trimmed = newName.trim()
            if (trimmed.isEmpty()) return@withContext
            val list = _dictionaries.value.toMutableList()
            val index = list.indexOfFirst { it.storagePath == storagePath }
            if (index < 0 || list[index].name == trimmed) return@withContext
            list[index] = list[index].copy(name = trimmed)
            _dictionaries.value = list
            persistState()
        }
    }

    /**
     * Removes a dictionary completely: drops it from the active list, persists
     * the new state, rebuilds the query, deletes the source zip from [zipDir],
     * and deletes its materialized output under [storageDir] (hoshidicts data).
     */
    suspend fun removeDictionary(zipDir: File, storagePath: String) = withContext(Dispatchers.Default) {
        mutex.withLock {
            ensureInitializedLocked()
            _dictionaries.value = _dictionaries.value.filterNot { it.storagePath == storagePath }
            persistState()
            rebuildLocked()

            // Delete the source zip(s) that produced this dictionary so it is
            // not re-imported on the next scan.
            val removedNames = zipDir.listFiles { f -> f.isFile && f.extension.equals("zip", true) }
                ?.filter { storagePathFor(it) == storagePath }
                ?.onEach { runCatching { it.delete() } }
                ?.map { it.name }
                ?.toSet() ?: emptySet()

            // Delete hoshidicts' materialized output for this dictionary. Guarded:
            // a path persisted by a build predating DictionaryStoragePath could
            // point outside storageDir, and this is the one destructive call.
            if (DictionaryStoragePath.isDirectChild(storageDir, File(storagePath))) {
                runCatching { File(storagePath).deleteRecursively() }
                forgetTags(File(storagePath).name)
            }

            // Forget any recorded failure for the removed zip(s).
            if (removedNames.isNotEmpty()) {
                _importFailures.value = _importFailures.value.filterNot { it.fileName in removedNames }
            }
        }
    }

    private suspend fun ensureInitializedLocked() {
        if (!initialized) {
            storageDir.mkdirs()
            session = hoshi.createLookupObject()
            initialized = true
            stylesCache = null
        }
    }

    private sealed interface ImportOutcome {
        data class Success(val dictionary: ImportedDictionary) : ImportOutcome
        data class Failed(val reason: String) : ImportOutcome
    }

    /**
     * Imports [zip] unless its materialized output already exists. The storage
     * path is deterministic: `storageDir / index.json title`. If `.hoshidicts_2`
     * (or index.json + blobs.bin + hash.table) is present there, the expensive
     * import is skipped and the cached dictionary is returned instead.
     * Non-Yomitan or unreadable zips fail with a descriptive reason.
     * Native progress (0..1) is reported through [DictionaryImportProgress.fraction].
     */
    private suspend fun importLocked(
        zip: File,
        zipIndex: Int,
        total: Int,
        doneBytes: Long = 0L,
        totalBytes: Long = 0L,
        currentBytes: Long = runCatching { zip.length() }.getOrDefault(0L)
    ): ImportOutcome {
        try {
            DictionaryArchiveLimits.validate(zip)
        } catch (e: Exception) {
            return ImportOutcome.Failed(e.message ?: "Dictionary archive exceeds the supported limits")
        }
        val title = try {
            readIndexTitle(zip)
        } catch (e: DictionaryArchiveLimits.LimitException) {
            return ImportOutcome.Failed(e.message ?: "Dictionary metadata exceeds the supported limits")
        }
        if (title == null) {
            return ImportOutcome.Failed(
                "Not a valid Yomitan dictionary (missing or invalid index.json)"
            )
        }
        // The title is untrusted (it ships in the zip) and hoshidicts derives its
        // own storage directory from the same raw string, so it has to be a safe
        // single path segment before the native import runs at all. A title such
        // as `../..` would otherwise make the import write outside storageDir and
        // register a path that removeDictionary later deletes recursively.
        val expectedDir = DictionaryStoragePath.resolve(storageDir, title)
            ?: return ImportOutcome.Failed(
                "Dictionary title is not a valid folder name: \"${title.take(64)}\""
            )
        val expectedPath = expectedDir.absolutePath
        // Tag banks are tiny; (re)load them on every scan so the renderer can
        // resolve definition/headword tags exactly like Yomitan does.
        loadTagBanks(zip, title)
        if (hasMaterializedOutput(expectedPath)) {
            val known = _dictionaries.value.firstOrNull { it.storagePath == expectedPath }
            return ImportOutcome.Success(
                ImportedDictionary(
                    name = known?.name ?: zip.nameWithoutExtension,
                    storagePath = expectedPath,
                    kind = known?.kind ?: classify(expectedPath),
                    termCount = known?.termCount ?: 0,
                    metaCount = known?.metaCount ?: 0,
                    enabled = known?.enabled ?: true
                )
            )
        }

        val imp: ImportResult = try {
            // Run the blocking native import off this coroutine, polling the
            // native progress counter so the UI bar actually moves.
            val job = coroutineScope {
                val blocking = async(Dispatchers.IO) {
                    hoshi.importDictionary(zip.absolutePath, storageDir.absolutePath)
                }
                while (blocking.isActive) {
                    val frac = runCatching { hoshi.getImportProgress() }.getOrDefault(0.0)
                    _importProgress.value = DictionaryImportProgress(
                        currentZip = zip.name,
                        completed = zipIndex,
                        total = total,
                        fraction = frac.toFloat(),
                        completedBytes = doneBytes,
                        totalBytes = totalBytes,
                        currentBytes = currentBytes
                    )
                    delay(50)
                }
                blocking.await()
            }
            job
        } catch (e: CancellationException) {
            // Let cancellation propagate: it must not become an "import failed"
            // outcome, which deletes the user's source zip below.
            throw e
        } catch (e: Exception) {
            // `Exception`, not `Throwable`: an OutOfMemoryError/StackOverflowError
            // is a system condition, and downgrading it to a normal failure made
            // the caller delete the user's only copy of the dictionary.
            return ImportOutcome.Failed("Import failed: ${e.message ?: "unknown error"}")
        }
        if (!imp.success) {
            return ImportOutcome.Failed(
                imp.errorMessage.takeIf { it.isNotBlank() }
                    ?: "Import failed (dictionary could not be parsed)"
            )
        }

        val kind = classify(imp.storagePath)
        return ImportOutcome.Success(
            ImportedDictionary(
                name = zip.nameWithoutExtension,
                storagePath = imp.storagePath,
                kind = kind,
                termCount = imp.termCount,
                metaCount = imp.metaCount
            )
        )
    }

    /** Deterministic storage path for a zip: `storageDir/<index.json title>`. */
    private fun storagePathFor(zip: File): String? {
        return runCatching {
            val title = readIndexTitle(zip) ?: return null
            DictionaryStoragePath.resolve(storageDir, title)?.absolutePath
        }.getOrNull()
    }

    /** Reads the dictionary title from a zip's `index.json` (null when invalid). */
    private fun readIndexTitle(zip: File): String? = zipMeta(zip).title

    /**
     * Parses a zip's `tag_bank_*.json` files into [tagSnapshot] under [title].
     * Entry format is Yomitan's `[name, category, order, notes, score]`.
     *
     * Always replaces the entry for this title — including with an empty map —
     * so a re-import that no longer yields tags (banks dropped, zip replaced
     * with a build that parses empty) cannot leave the stale set behind for
     * the renderer to resolve against.
     */
    private fun loadTagBanks(zip: File, title: String) {
        val tags = zipMeta(zip).tags
        tagSnapshot = tagSnapshot + (title to tags)
    }

    /** Drops cached tag metadata for a removed dictionary title. */
    private fun forgetTags(title: String) {
        if (tagSnapshot.containsKey(title)) {
            tagSnapshot = tagSnapshot - title
        }
    }

    private data class UpdateInfoCacheEntry(
        val stamp: String,
        val info: DictionaryUpdateInfo?
    )
    private val updateInfoCache = HashMap<String, UpdateInfoCacheEntry>()

    /** Reads the update lineage from an imported dictionary's `index.json`. */
    private fun updateInfo(dict: ImportedDictionary): DictionaryUpdateInfo? {
        val file = File(dict.storagePath, "index.json")
        if (!file.isFile) return null
        val stamp = "${file.lastModified()}:${file.length()}"
        synchronized(updateInfoCache) {
            updateInfoCache[file.absolutePath]?.let { cached ->
                if (cached.stamp == stamp) return cached.info
            }
        }
        val info = runCatching {
            val o = JSONObject(file.readText())
            val source = o.optString("downloadUrl").trim()
                .ifBlank { o.optString("indexUrl").trim() }
            if (source.isEmpty()) return@runCatching null
            val title = o.optString("title").trim()
                .ifBlank { File(dict.storagePath).name }
            DictionaryUpdateInfo(
                sourceKey = source,
                version = o.optString("revision").trim().ifBlank { title }
            )
        }.getOrNull()
        synchronized(updateInfoCache) {
            if (updateInfoCache.size > 64) updateInfoCache.clear()
            updateInfoCache[file.absolutePath] = UpdateInfoCacheEntry(stamp, info)
        }
        return info
    }

    /**
     * Overwrites older installed versions of an updatable dictionary with the
     * newest enabled one (for example two Jitendex revisions). The newer entry
     * takes the older entry's priority slot; the older entry is removed along
     * with its materialized data and matching source zip so a later scan cannot
     * bring the duplicate back. Dictionaries from different sources are never
     * compared.
     */
    private fun replaceSupersededUpdatableVersions(
        list: List<ImportedDictionary>,
        zipDir: File
    ): List<ImportedDictionary> {
        if (list.size < 2) return list
        val entries = list.mapNotNull { dict ->
            updateInfo(dict)?.let { info ->
                UpdatableVersionEntry(dict.storagePath, info, dict.enabled)
            }
        }
        if (entries.size < 2) return list
        val superseded = supersededDictionaryVersions(entries)
        if (superseded.isEmpty()) return list

        val sourceByPath = entries.associate { it.id to it.info.sourceKey }
        val losers = superseded.map { it.oldId }.toSet()
        val winnerBySource = superseded.associate {
            sourceByPath.getValue(it.oldId) to it.replacementId
        }

        val ordered = list.toMutableList()
        for ((source, winnerId) in winnerBySource) {
            val winner = list.firstOrNull { it.storagePath == winnerId } ?: continue
            val sourceLosers = losers.filter { sourceByPath[it] == source }.toSet()
            val firstSlot = ordered.indexOfFirst {
                it.storagePath == winnerId || it.storagePath in sourceLosers
            }
            ordered.removeAll { it.storagePath == winnerId || it.storagePath in sourceLosers }
            if (firstSlot >= 0) {
                ordered.add(firstSlot.coerceAtMost(ordered.size), winner)
            } else {
                ordered.add(winner)
            }
        }

        val sourceZips = zipDir.listFiles { f -> f.isFile && f.extension.equals("zip", true) }
            ?: emptyArray()
        for (loser in losers) {
            sourceZips.filter { storagePathFor(it) == loser }.forEach { zip ->
                runCatching { zip.delete() }
            }
            if (DictionaryStoragePath.isDirectChild(storageDir, File(loser))) {
                runCatching { File(loser).deleteRecursively() }
                forgetTags(File(loser).name)
            }
        }
        return ordered
    }

    /** Mirrors hoshidicts' `has_materialized_output`: marker or output files present. */
    private fun hasMaterializedOutput(path: String): Boolean {
        val dir = File(path)
        return File(dir, ".hoshidicts_2").isFile ||
            (File(dir, "index.json").isFile &&
                File(dir, "blobs.bin").isFile &&
                File(dir, "hash.table").isFile)
    }

    private fun classify(storagePath: String): DictionaryKind {
        return when {
            hoshi.isFrequencyDictionary(storagePath) -> DictionaryKind.FREQUENCY
            hoshi.hasMetaModeEntries(storagePath, "pitch", 1) -> DictionaryKind.PITCH
            else -> DictionaryKind.TERM
        }
    }

    private fun rebuildLocked() {
        val termPaths = mutableListOf<String>()
        val freqPaths = mutableListOf<String>()
        val pitchPaths = mutableListOf<String>()
        _dictionaries.value.filter { it.enabled }.forEach { d ->
            when (d.kind) {
                DictionaryKind.TERM -> termPaths.add(d.storagePath)
                DictionaryKind.FREQUENCY -> freqPaths.add(d.storagePath)
                DictionaryKind.PITCH -> pitchPaths.add(d.storagePath)
            }
        }
        // Re-registering is a native call that re-opens the dictionaries. Every
        // Settings visit triggers a scan and therefore a rebuild, even when
        // nothing changed, so skip it when the enabled paths are identical —
        // otherwise this competes with the screen the user just opened.
        val terms = termPaths.toList()
        val freqs = freqPaths.toList()
        val pitches = pitchPaths.toList()
        if (terms == lastQueryTerms && freqs == lastQueryFreqs && pitches == lastQueryPitches) return
        hoshi.rebuildQuery(
            session,
            terms.toTypedArray(),
            freqs.toTypedArray(),
            pitches.toTypedArray()
        )
        lastQueryTerms = terms
        lastQueryFreqs = freqs
        lastQueryPitches = pitches
        stylesCache = null
    }

    /** Yomitan-style lookup (deinflection, substring scan). */
    suspend fun lookup(text: String, maxResults: Int = 16): List<LookupResult> = withContext(Dispatchers.Default) {
        mutex.withLock {
            if (!initialized) return@withLock emptyList()
            runCatching { hoshi.lookup(session, text, maxResults)?.toList() ?: emptyList() }
                .getOrDefault(emptyList())
        }
    }

    /** Exact match on the given expression. */
    suspend fun queryExact(expression: String): List<de.manhhao.hoshi.TermResult> = withContext(Dispatchers.Default) {
        mutex.withLock {
            if (!initialized) return@withLock emptyList()
            runCatching { hoshi.queryExact(session, expression)?.toList() ?: emptyList() }
                .getOrDefault(emptyList())
        }
    }

    /** CSS styles shipped by each imported dictionary (dictName -> css). */
    /**
     * Dictionary CSS keyed by title. JNI-backed and called once per page build
     * (and once per add-flow probe build), so the result is memoized and
     * invalidated on every import/remove/rebuild — the underlying styles only
     * change when a dictionary set changes.
     */
    @Volatile
    private var stylesCache: Map<String, String>? = null

    suspend fun getStyles(): Map<String, String> = withContext(Dispatchers.Default) {
        mutex.withLock {
            if (!initialized) return@withLock emptyMap()
            stylesCache?.let { return@withLock it }
            val styles = runCatching {
                hoshi.getStyles(session)
                    ?.associate { it.dictName to it.styles }
                    ?: emptyMap()
            }.getOrDefault(emptyMap())
            stylesCache = styles
            styles
        }
    }

    suspend fun getMediaFile(dictName: String, mediaPath: String): ByteArray? = withContext(Dispatchers.Default) {
        mutex.withLock {
            if (!initialized) return@withLock null
            runCatching { hoshi.getMediaFile(session, dictName, mediaPath) }.getOrNull()
        }
    }

    private fun persistState() {
        val order = JSONArray()
        val disabled = JSONArray()
        val meta = JSONObject()
        _dictionaries.value.forEach { d ->
            order.put(d.storagePath)
            if (!d.enabled) disabled.put(d.storagePath)
            meta.put(
                d.storagePath,
                JSONObject().apply {
                    put("name", d.name)
                    put("kind", d.kind.name)
                    put("termCount", d.termCount)
                    put("metaCount", d.metaCount)
                }
            )
        }
        prefs.edit()
            .putString(KEY_ORDER, order.toString())
            .putString(KEY_DISABLED, disabled.toString())
            .putString(KEY_META, meta.toString())
            .apply()
    }

    private fun restorePersistedState() {
        if (_dictionaries.value.isNotEmpty()) return
        val orderRaw = prefs.getString(KEY_ORDER, null) ?: return

        val disabled = try {
            prefs.getString(KEY_DISABLED, null)?.let { raw ->
                JSONArray(raw).let { arr -> (0 until arr.length()).map { arr.getString(it) }.toSet() }
            } ?: emptySet()
        } catch (e: Exception) {
            emptySet()
        }

        val meta = try {
            prefs.getString(KEY_META, null)?.let { JSONObject(it) } ?: JSONObject()
        } catch (e: Exception) {
            JSONObject()
        }

        val restored = try {
            JSONArray(orderRaw).let { arr ->
                (0 until arr.length()).mapNotNull { i ->
                    val path = arr.getString(i)
                    val m = meta.optJSONObject(path) ?: return@mapNotNull null
                    val kind = runCatching { DictionaryKind.valueOf(m.optString("kind", "TERM")) }
                        .getOrDefault(DictionaryKind.TERM)
                    ImportedDictionary(
                        name = m.optString("name", File(path).name),
                        storagePath = path,
                        kind = kind,
                        termCount = m.optLong("termCount", 0),
                        metaCount = m.optLong("metaCount", 0),
                        enabled = path !in disabled
                    )
                }
            }
        } catch (e: Exception) {
            emptyList()
        }
        // Invariant: enabled dictionaries first (priority order), disabled
        // ones at the bottom. Older persisted states may interleave them.
        _dictionaries.value = restored.filter { it.enabled } + restored.filterNot { it.enabled }
    }

    /**
     * Index where a newly enabled/imported dictionary belongs: just before the
     * first disabled entry (end of the enabled priority block).
     */
    private fun firstDisabledIndex(list: List<ImportedDictionary>): Int {
        val index = list.indexOfFirst { !it.enabled }
        return if (index < 0) list.size else index
    }

    companion object {
        private const val KEY_ORDER = "dict_order"
        private const val KEY_DISABLED = "dict_disabled"
        private const val KEY_META = "dict_meta"
        private const val KEY_SCRIPTS = "dict_scripts"
        private const val KEY_EXTERNAL_RESOURCES = "dict_external_resources"

        private fun readScriptsAllowed(prefs: SharedPreferences): Set<String> {
            return try {
                prefs.getString(KEY_SCRIPTS, null)?.let { raw ->
                    JSONArray(raw).let { arr ->
                        (0 until arr.length()).map { arr.getString(it) }.toSet()
                    }
                } ?: emptySet()
            } catch (e: Exception) {
                emptySet()
            }
        }
    }

    private fun persistScriptsAllowed(titles: Set<String>) {
        prefs.edit()
            .putString(KEY_SCRIPTS, JSONArray(titles.toList()).toString())
            .apply()
    }
}
