package com.du.mangajisho.dictionary

import android.content.SharedPreferences
import de.manhhao.hoshi.HoshiDicts
import de.manhhao.hoshi.ImportResult
import de.manhhao.hoshi.LookupResult
import java.io.File
import java.util.zip.ZipFile
import kotlinx.coroutines.Dispatchers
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

    /** Active dictionaries in priority order (index 0 = highest priority). */
    val dictionaries: StateFlow<List<ImportedDictionary>> = _dictionaries.asStateFlow()

    suspend fun ensureInitialized() = mutex.withLock {
        if (initialized) return
        storageDir.mkdirs()
        session = hoshi.createLookupObject()
        initialized = true
    }

    /**
     * Scans [zipDir] for `*.zip` Yomitan dictionaries and imports any that are
     * new. Already-imported dictionaries (materialized output present) are
     * picked up from cache without re-importing. Rebuilds the query afterwards.
     * Returns the imported dictionaries in priority order.
     */
    suspend fun importFromZipDir(zipDir: File): List<ImportedDictionary> = withContext(Dispatchers.Default) {
        mutex.withLock {
            ensureInitializedLocked()
            if (!zipDir.isDirectory) {
                _dictionaries.value = emptyList()
                return@withContext emptyList()
            }

            restorePersistedState()

            val imported = mutableListOf<ImportedDictionary>()
            zipDir.listFiles { f -> f.isFile && f.extension.equals("zip", true) }
                ?.sortedBy { it.name }
                ?.forEach { zip ->
                    val dict = importLocked(zip) ?: return@forEach
                    if (imported.none { it.storagePath == dict.storagePath }) {
                        imported.add(dict)
                    }
                }

            // Keep existing priority order for known dictionaries, append new ones.
            val currentOrder = _dictionaries.value.map { it.storagePath }
            val present = imported.map { it.storagePath }.toSet()
            val orderedPaths = currentOrder.filter { it in present } +
                imported.filter { it.storagePath !in currentOrder }.map { it.storagePath }
            val byPath = imported.associateBy { it.storagePath }
            val finalList = orderedPaths.mapNotNull { byPath[it] }

            _dictionaries.value = finalList
            persistState()
            rebuildLocked()
            finalList
        }
    }

    /** Enable/disable a dictionary. Rebuilds the query immediately. */
    suspend fun setEnabled(storagePath: String, enabled: Boolean) = withContext(Dispatchers.Default) {
        mutex.withLock {
            ensureInitializedLocked()
            _dictionaries.value = _dictionaries.value.map {
                if (it.storagePath == storagePath) it.copy(enabled = enabled) else it
            }
            persistState()
            rebuildLocked()
        }
    }

    /** Move a dictionary up (higher priority). Rebuilds the query immediately. */
    suspend fun moveUp(storagePath: String) = withContext(Dispatchers.Default) {
        mutex.withLock {
            ensureInitializedLocked()
            val list = _dictionaries.value.toMutableList()
            val index = list.indexOfFirst { it.storagePath == storagePath }
            if (index > 0) {
                val tmp = list[index]
                list[index] = list[index - 1]
                list[index - 1] = tmp
                _dictionaries.value = list
                persistState()
                rebuildLocked()
            }
        }
    }

    /** Move a dictionary down (lower priority). Rebuilds the query immediately. */
    suspend fun moveDown(storagePath: String) = withContext(Dispatchers.Default) {
        mutex.withLock {
            ensureInitializedLocked()
            val list = _dictionaries.value.toMutableList()
            val index = list.indexOfFirst { it.storagePath == storagePath }
            if (index in 0 until list.size - 1) {
                val tmp = list[index]
                list[index] = list[index + 1]
                list[index + 1] = tmp
                _dictionaries.value = list
                persistState()
                rebuildLocked()
            }
        }
    }

    private suspend fun ensureInitializedLocked() {
        if (!initialized) {
            storageDir.mkdirs()
            session = hoshi.createLookupObject()
            initialized = true
        }
    }

    /**
     * Imports [zip] unless its materialized output already exists. The storage
     * path is deterministic: `storageDir / index.json title`. If `.hoshidicts_2`
     * (or index.json + blobs.bin + hash.table) is present there, the expensive
     * import is skipped and the cached dictionary is returned instead.
     */
    private fun importLocked(zip: File): ImportedDictionary? {
        val expectedPath = storagePathFor(zip)
        if (expectedPath != null && hasMaterializedOutput(expectedPath)) {
            val known = _dictionaries.value.firstOrNull { it.storagePath == expectedPath }
            return ImportedDictionary(
                name = known?.name ?: zip.nameWithoutExtension,
                storagePath = expectedPath,
                kind = known?.kind ?: classify(expectedPath),
                termCount = known?.termCount ?: 0,
                metaCount = known?.metaCount ?: 0,
                enabled = known?.enabled ?: true
            )
        }

        val imp: ImportResult = try {
            hoshi.importDictionary(zip.absolutePath, storageDir.absolutePath)
        } catch (e: Throwable) {
            return null
        }
        if (!imp.success) return null

        val kind = classify(imp.storagePath)
        return ImportedDictionary(
            name = zip.nameWithoutExtension,
            storagePath = imp.storagePath,
            kind = kind,
            termCount = imp.termCount,
            metaCount = imp.metaCount
        )
    }

    /** Deterministic storage path for a zip: `storageDir/<index.json title>`. */
    private fun storagePathFor(zip: File): String? {
        return try {
            ZipFile(zip).use { zf ->
                val entry = zf.getEntry("index.json") ?: return null
                val content = zf.getInputStream(entry).bufferedReader().use { it.readText() }
                val title = JSONObject(content).optString("title").takeIf { it.isNotBlank() } ?: return null
                File(storageDir, title).normalize().absolutePath
            }
        } catch (e: Exception) {
            null
        }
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
        hoshi.rebuildQuery(
            session,
            termPaths.toTypedArray(),
            freqPaths.toTypedArray(),
            pitchPaths.toTypedArray()
        )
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
    suspend fun getStyles(): Map<String, String> = withContext(Dispatchers.Default) {
        mutex.withLock {
            if (!initialized) return@withLock emptyMap()
            runCatching {
                hoshi.getStyles(session)
                    ?.associate { it.dictName to it.styles }
                    ?: emptyMap()
            }.getOrDefault(emptyMap())
        }
    }

    suspend fun getMediaFile(dictName: String, mediaPath: String): ByteArray? = withContext(Dispatchers.Default) {
        mutex.withLock {
            if (!initialized) return@withLock null
            runCatching { hoshi.getMediaFile(session, dictName, mediaPath) }.getOrNull()
        }
    }

    suspend fun destroy() = withContext(Dispatchers.Default) {
        mutex.withLock {
            if (initialized) {
                runCatching { hoshi.destroyLookupObject(session) }
                initialized = false
                _dictionaries.value = emptyList()
            }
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
        _dictionaries.value = restored
    }

    companion object {
        private const val KEY_ORDER = "dict_order"
        private const val KEY_DISABLED = "dict_disabled"
        private const val KEY_META = "dict_meta"
    }
}