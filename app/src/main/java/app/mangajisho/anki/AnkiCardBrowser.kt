package app.mangajisho.anki

import app.mangajisho.anki.backend.AnkiBackend
import app.mangajisho.anki.backend.buildBrowserQuery
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

/**
 * Anki-as-source-of-truth browser backing the Anki tab.
 *
 * Two-tier load keeps it lean:
 *  1. [refresh] builds an index of every note matching the deck + note-type
 *     pairs configured in the card formats (deduplicated), fetches only the
 *     note **ids** from Anki and sorts them newest-first. No field content is
 *     read — that is what makes a large collection cheap.
 *  2. Card content is lazy: the first [pageSize] (20) are loaded on open, and
 *     [loadMore] streams the next window as the user scrolls. Only the visible
 *     windows ever have their fields in memory.
 *
 * The sort key is the note id, which Anki generates from the note's creation
 * time in epoch milliseconds, so descending id order is true added order with
 * no extra timestamp round-trip. Locally-created cards still contribute their
 * screenshot path (the local store doubles as the screenshot cache), but the
 * list itself always comes from Anki.
 */
class AnkiCardBrowser(
    private val settings: () -> AnkiSettings,
    private val backendProvider: suspend () -> AnkiBackend,
    /**
     * Resolved lazily: the local store parses the whole card history in its
     * constructor, and the Anki tab is the only thing that needs it, so taking
     * the instance eagerly would make opening Settings → Anki pay for it.
     */
    private val localStoreProvider: () -> AnkiCardStore,
    private val pageSize: Int = DEFAULT_PAGE_SIZE
) {
    private val localStore: AnkiCardStore get() = localStoreProvider()
    private val _cards = MutableStateFlow<List<AnkiCardRecord>>(emptyList())
    val cards: StateFlow<List<AnkiCardRecord>> = _cards.asStateFlow()

    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading.asStateFlow()

    private val _hasMore = MutableStateFlow(false)
    val hasMore: StateFlow<Boolean> = _hasMore.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    private val mutex = Mutex()

    @Volatile
    private var initialized = false

    @Volatile
    private var stale = true

    private var backend: AnkiBackend? = null
    private var orderedIds: LongArray = LongArray(0)
    private var nextIndex = 0

    /**
     * Builds the index the first time the tab opens, and again after a card was
     * written or the configured formats changed ([markStale]). Never runs at
     * app launch.
     */
    suspend fun refreshIfNeeded() {
        if (!initialized || stale) refresh()
    }

    /** Rebuilds the id index and reloads the first page. */
    suspend fun refresh() = mutex.withLock {
        _loading.value = true
        _error.value = null
        try {
            orderedIds = buildIndex()
            nextIndex = 0
            _cards.value = emptyList()
            _hasMore.value = orderedIds.isNotEmpty()
            loadNextPageLocked()
            stale = false
            initialized = true
        } catch (e: Exception) {
            orderedIds = LongArray(0)
            _cards.value = emptyList()
            _hasMore.value = false
            _error.value = e.message ?: "Anki error"
            initialized = true
        } finally {
            _loading.value = false
        }
    }

    /** Loads the next window of [pageSize] cards. No-op while loading or done. */
    suspend fun loadMore() = mutex.withLock {
        if (!_hasMore.value || _loading.value) return@withLock
        _loading.value = true
        _error.value = null
        try {
            loadNextPageLocked()
        } catch (e: Exception) {
            _error.value = e.message ?: "Anki error"
        } finally {
            _loading.value = false
        }
    }

    /** Forces the next [refreshIfNeeded] to rebuild (card written / formats changed). */
    fun markStale() {
        stale = true
    }

    /**
     * Loads a single note by id — fields plus a resolved local image path —
     * without touching the tab's loaded list. Used to preview the card a
     * dictionary button matched as a duplicate. Null when Anki has no such
     * note or the backend cannot answer.
     */
    suspend fun loadCard(noteId: Long): AnkiCardRecord? {
        val backend = this.backend ?: backendProvider().also { this.backend = it }
        val json = runCatching { backend.notesInfo(listOf(noteId)).firstOrNull() }
            .getOrNull() ?: return null
        var record = noteJsonToRecord(json) ?: return null
        // notesInfo never reports the deck; resolve it so the duplicate-card
        // preview can name it (locally-created cards already carry it).
        if (record.deck.isBlank()) {
            val deck = runCatching { backend.noteDeckName(noteId) }.getOrNull()
            if (!deck.isNullOrBlank()) record = record.copy(deck = deck)
        }
        return resolveMissingMedia(backend, record)
    }

    /**
     * Discards every cache — the local record/screenshot/media store and the
     * in-memory index — then reloads straight from Anki. Used by the Anki tab's
     * refresh button so a manual action always shows what Anki currently has,
     * with no stale fields or images.
     */
    suspend fun hardRefresh() {
        localStore.clearCache()
        refresh()
    }

    /** Prepends [record] as the newest entry when the list is already loaded. */
    suspend fun prepend(record: AnkiCardRecord) = mutex.withLock {
        prependLocked(record)
    }

    /**
     * Prepend without locking; callers already holding [mutex] (the suspend
     * path itself) share one lock with refresh/loadMore so a mutating patch
     * can never interleave with a page load that is resetting the list.
     */
    fun prependLocked(record: AnkiCardRecord) {
        if (!initialized) {
            stale = true
            return
        }
        _cards.value = listOf(record) + _cards.value.filterNot { it.noteId == record.noteId }
    }

    suspend fun remove(noteId: Long) = mutex.withLock {
        _cards.value = _cards.value.filterNot { it.noteId == noteId }
    }

    suspend fun patchFields(noteId: Long, fields: Map<String, String>) = mutex.withLock {
        _cards.value = _cards.value.map { record ->
            if (record.noteId != noteId) {
                record
            } else {
                record.copy(fields = fields, expression = expressionOf(fields, record.expression))
            }
        }
    }

    suspend fun patchScreenshot(noteId: Long, path: String?) = mutex.withLock {
        _cards.value = _cards.value.map { record ->
            if (record.noteId == noteId) record.copy(screenshotPath = path) else record
        }
    }

    private suspend fun buildIndex(): LongArray {
        val pairs = uniqueDeckModelPairs(settings().cardFormats)
        val backend = backendProvider()
        this.backend = backend
        if (pairs.isEmpty()) return LongArray(0)
        val queries = pairs.map { buildBrowserQuery(it.first, it.second) }
        val ids = LinkedHashSet<Long>()
        backend.findNotesMulti(queries).forEach { ids.addAll(it) }
        // Note ids are epoch-ms creation timestamps -> descending = newest first.
        return ids.sortedDescending().toLongArray()
    }

    private suspend fun loadNextPageLocked() {
        val backend = this.backend ?: backendProvider().also { this.backend = it }
        if (nextIndex >= orderedIds.size) {
            _hasMore.value = false
            return
        }
        val end = minOf(nextIndex + pageSize, orderedIds.size)
        val window = orderedIds.copyOfRange(nextIndex, end).toList()
        nextIndex = end
        val records = backend.notesInfo(window)
            .mapNotNull { noteJsonToRecord(it) }
            .map { resolveMissingMedia(backend, it) }
        _cards.value += records
        _hasMore.value = nextIndex < orderedIds.size
    }

    /**
     * When a card references an image we don't have cached (a card created
     * elsewhere, or a lost cache), fetch it from Anki and cache it so the
     * WebView can load it. No-op for backends that can't retrieve media
     * (AnkiDroid) or cards without an image reference.
     */
    private suspend fun resolveMissingMedia(
        backend: AnkiBackend,
        record: AnkiCardRecord
    ): AnkiCardRecord {
        if (record.screenshotPath != null) return record
        if (!backend.capabilities.canRetrieveMedia) return record
        val name = imageFileNames(record.fields.values).firstOrNull() ?: return record
        val bytes = runCatching { backend.retrieveMediaFile(name) }.getOrNull() ?: return record
        val path = localStore.cacheMedia(name, bytes) ?: return record
        return record.copy(screenshotPath = path)
    }

    private fun noteJsonToRecord(json: JSONObject): AnkiCardRecord? {
        val noteId = json.optLong("noteId").takeIf { it > 0 } ?: return null
        val fields = orderedFields(json.optJSONObject("fields"))
        val local = localStore.get(noteId)
        return AnkiCardRecord(
            noteId = noteId,
            expression = expressionOf(fields, ""),
            reading = AnkiCardStore.stripHtml(
                pickField(fields, *READING_KEYS.toTypedArray()) ?: ""
            ),
            sentence = AnkiCardStore.stripHtml(
                pickField(fields, *SENTENCE_KEYS.toTypedArray()) ?: ""
            ),
            deck = local?.deck ?: "",
            model = json.optString("modelName", "").ifBlank { local?.model ?: "" },
            formatName = local?.formatName ?: "",
            fields = fields,
            screenshotPath = resolveScreenshotPath(fields),
            dateAdded = noteId,
            source = local?.source ?: AnkiCardSource.IMPORTED
        )
    }

    /**
     * Local path of the card's screenshot, if we have it. Resolved from the
     * media filenames the card currently references in its `<img>` tags (Anki
     * is the source of truth for which image a card uses), looked up in the
     * local media cache. The local record's own screenshot path is deliberately
     * not consulted: after an image is changed in Anki the stale local copy
     * would otherwise win and keep showing the old picture.
     */
    private fun resolveScreenshotPath(fields: Map<String, String>): String? {
        for (name in imageFileNames(fields.values)) {
            val file = File(localStore.mediaDirPath, name)
            if (file.isFile) return file.absolutePath
        }
        return null
    }

    companion object {
        const val DEFAULT_PAGE_SIZE = 20

        private val EXPRESSION_KEYS =
            listOf("expression", "term", "word", "front", "vocab", "vocabulary")
        private val SENTENCE_KEYS = listOf("sentence", "context", "example")
        private val READING_KEYS = listOf("reading", "kana", "furigana")

        /**
         * Distinct configured (deck, model) pairs, preserving first-seen order
         * so several formats that share a deck+note-type collapse to one query.
         * Formats switched off in Card setup are skipped entirely, so the
         * browser never fetches their notes.
         */
        internal fun uniqueDeckModelPairs(formats: List<AnkiCardFormat>): List<Pair<String, String>> {
            val seen = LinkedHashSet<Pair<String, String>>()
            formats.forEach { format ->
                if (!format.enabledInBrowser) return@forEach
                val deck = format.deck.trim()
                val model = format.model.trim()
                if (deck.isNotEmpty() && model.isNotEmpty()) seen.add(deck to model)
            }
            return seen.toList()
        }

        /** First field whose name matches one of [candidates] (case-insensitive). */
        internal fun pickField(fields: Map<String, String>, vararg candidates: String): String? {
            for (candidate in candidates) {
                fields.entries.firstOrNull { it.key.equals(candidate, ignoreCase = true) }
                    ?.let { return it.value }
            }
            return null
        }

        /** The expression/headword to show for a note: a known field, else the first. */
        internal fun expressionOf(fields: Map<String, String>, fallback: String): String {
            val raw = pickField(fields, *EXPRESSION_KEYS.toTypedArray())
                ?: fields.values.firstOrNull()
                ?: return fallback
            return AnkiCardStore.stripHtml(raw).ifBlank { fallback }
        }

        /**
         * Fields in model order. `notesInfo` returns each field as
         * `{value, order}`; the map's iteration order isn't guaranteed, so we
         * sort by `order` to keep the first field (headword) first.
         */
        internal fun orderedFields(fieldsObj: JSONObject?): LinkedHashMap<String, String> {
            val out = LinkedHashMap<String, String>()
            if (fieldsObj == null) return out
            val ordered = mutableListOf<Triple<String, String, Int>>()
            val keys = fieldsObj.keys()
            while (keys.hasNext()) {
                val name = keys.next()
                val obj = fieldsObj.optJSONObject(name)
                val value = obj?.optString("value", "") ?: fieldsObj.optString(name, "")
                val order = obj?.optInt("order", Int.MAX_VALUE) ?: Int.MAX_VALUE
                ordered.add(Triple(name, value, order))
            }
            ordered.sortBy { it.third }
            ordered.forEach { out[it.first] = it.second }
            return out
        }
    }
}
