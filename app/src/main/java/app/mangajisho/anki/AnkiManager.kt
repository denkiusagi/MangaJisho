package app.mangajisho.anki

import android.content.Context
import android.content.SharedPreferences
import app.mangajisho.MangaJishoApp
import app.mangajisho.anki.backend.AnkiBackend
import app.mangajisho.anki.backend.AnkiConnectBackend
import app.mangajisho.anki.backend.AnkiDroidBackend
import app.mangajisho.anki.backend.AnkiDroidMediaAccess
import app.mangajisho.anki.backend.AnkiException
import app.mangajisho.anki.backend.BackendSelector
import app.mangajisho.anki.backend.ContentResolverDroidProvider
import app.mangajisho.anki.template.AnkiFieldMarkers
import app.mangajisho.anki.template.AnkiTemplateEngine
import app.mangajisho.anki.template.SentenceFuriganaResolver
import app.mangajisho.anki.template.buildTemplateData
import app.mangajisho.audio.AudioManager
import app.mangajisho.dictionary.DictionaryManager
import de.manhhao.hoshi.LookupResult
import java.io.File
import java.util.Collections
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Singleton owner of Anki state (held by `MangaJishoApp`): settings +
 * connection status + the high-level API the UI calls.
 *
 * Button states:
 * - First paint is always UNKNOWN (green, enabled) — no backend round-trips.
 * - Hosts then call [refreshDuplicateStates], which probes every shown entry
 *   against each button's own deck and re-renders: ADDED checkmark when the
 *   expression is already in that deck (duplicates prevented), purple/orange
 *   when the duplicate behavior still allows adding, green otherwise.
 * - Media upload (`storeMediaFile`) is implemented for pronunciation audio on
 *   both backends (AnkiConnect API / AnkiDroid `media` provider path via our
 *   FileProvider); dictionary-image upload still lands in Phase 2, and the
 *   note is added with inlined HTML as rendered.
 */
class AnkiManager(
    private val context: Context,
    private val dictionaryManager: DictionaryManager,
    private val prefs: SharedPreferences
) {
    /**
     * On-disk mirror of the settings JSON, independent of SharedPreferences,
     * so a corrupt/cleared pref no longer means losing decks, models, card
     * fields and Handlebars templates.
     */
    private val settingsMirror = File(File(context.filesDir, "anki"), "anki_settings.json")

    private val apiKeyStore = AnkiApiKeyStore(context.applicationContext)

    /** Last key successfully committed to Android Keystore-backed storage. */
    @Volatile
    private var persistedApiKey: String? = null

    private val _settings = MutableStateFlow(loadSettingsAndMigrateApiKey())
    val settings: StateFlow<AnkiSettings> = _settings.asStateFlow()

    private val _status = MutableStateFlow(AnkiConnectionStatus())
    val status: StateFlow<AnkiConnectionStatus> = _status.asStateFlow()

    private val _lastResult = MutableStateFlow<String?>(null)
    val lastResult: StateFlow<String?> = _lastResult.asStateFlow()

    /** For maintenance that must not run on the caller's (often UI) thread. */
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * Coalescing settings-write queue. Typing in a settings text field calls
     * [updateSettings] once per keystroke, and each write serializes the whole
     * blob (which embeds the Handlebars template), re-parses the previous blob,
     * `commit()`s prefs synchronously and rewrites the disk mirror. Doing that
     * on the UI thread between keystrokes was visible lag, so writes are handed
     * to a single background drain that always writes the newest snapshot.
     */
    private val saveLock = Any()
    private var pendingSave: AnkiSettings? = null
    private var saveJob: Job? = null

    private fun persistAsync(snapshot: AnkiSettings) {
        synchronized(saveLock) {
            pendingSave = snapshot
            if (saveJob?.isActive == true) return
            saveJob = ioScope.launch {
                while (true) {
                    val next = synchronized(saveLock) {
                        pendingSave.also { pendingSave = null }
                    } ?: break
                    try {
                        if (persistedApiKey != next.apiKey) {
                            apiKeyStore.write(next.apiKey)
                            persistedApiKey = next.apiKey
                        }
                        next.save(prefs, settingsMirror)
                    } catch (e: Exception) {
                        // Never write the ordinary settings copy if the new key
                        // could not be committed securely. This preserves an
                        // existing legacy copy during a failed migration rather
                        // than silently losing the user's connection setting.
                        AnkiLog.w(TAG, "secure AnkiConnect key/settings save failed", e)
                    }
                }
            }
        }
    }

    /**
     * Migrates legacy plaintext keys before normal settings writes begin. The
     * secure value wins if one already exists; all old JSON copies are scrubbed
     * only after a usable secure copy is in place.
     */
    private fun loadSettingsAndMigrateApiKey(): AnkiSettings {
        val loaded = AnkiSettings.load(prefs, settingsMirror)
        val migrationComplete = prefs.getBoolean(KEY_API_KEY_MIGRATION_COMPLETE, false)
        val secureKey = runCatching { apiKeyStore.read() }
            .onFailure { AnkiLog.w(TAG, "could not read secure AnkiConnect key", it) }
            .getOrNull()
        val legacyKey = loaded.apiKey.ifBlank {
            if (!migrationComplete) {
                AnkiSettings.readPersistedApiKey(prefs, settingsMirror).orEmpty()
            } else {
                ""
            }
        }
        val apiKey = secureKey ?: legacyKey

        var secureCopyAvailable = secureKey != null || apiKey.isEmpty()
        if (!secureCopyAvailable && apiKey.isNotEmpty()) {
            secureCopyAvailable = runCatching {
                apiKeyStore.write(apiKey)
                true
            }.onFailure {
                AnkiLog.w(TAG, "could not migrate AnkiConnect key to secure storage", it)
            }.getOrDefault(false)
        }
        persistedApiKey = if (secureCopyAvailable) apiKey else null

        val shouldInspectLegacy = !migrationComplete || loaded.apiKey.isNotBlank()
        val hasLegacyCopy = shouldInspectLegacy &&
            AnkiSettings.hasPersistedApiKey(prefs, settingsMirror)
        var migrationClean = true
        if (secureCopyAvailable && hasLegacyCopy) {
            migrationClean = AnkiSettings.scrubPersistedApiKey(prefs, settingsMirror, loaded)
            if (!migrationClean) AnkiLog.w(TAG, "legacy AnkiConnect key copies could not all be scrubbed")
        }
        if (!migrationComplete && secureCopyAvailable && migrationClean) {
            if (!prefs.edit().putBoolean(KEY_API_KEY_MIGRATION_COMPLETE, true).commit()) {
                AnkiLog.w(TAG, "could not persist the secure API-key migration marker")
            }
        }
        return loaded.copy(apiKey = apiKey)
    }

    /**
     * Flushes any queued settings write and waits for it to land on disk.
     * Called when the app is stopped so a queued edit cannot be lost if the
     * process is killed; normal edits never wait.
     */
    suspend fun awaitSettingsPersisted() {
        persistAsync(_settings.value)
        synchronized(saveLock) { saveJob }?.join()
    }

    /**
     * Shared template engine (compiled templates are cached inside).
     *
     * Lazy on purpose: constructing it instantiates Handlebars and registers 29
     * helpers, and [AnkiManager] itself is built the first time any screen or the
     * accessibility service touches Anki. Opening Settings → Anki does not render
     * a single field, so paying for the engine there was pure jank.
     */
    val templateEngine: AnkiTemplateEngine by lazy { AnkiTemplateEngine() }

    /**
     * Bounded per-note metadata plus the screenshot/media cache. Anki remains
     * the source of truth for note fields; this stores no rendered card HTML.
     * Lazy because only the Anki browser needs its small metadata index.
     */
    val cardStore: AnkiCardStore by lazy {
        AnkiCardStore(
            cardsFile = File(File(context.filesDir, "anki"), "created_cards.json"),
            mediaDir = File(File(context.filesDir, "anki"), "cards")
        )
    }

    /**
     * Anki-as-source-of-truth browser for the Anki tab: lists every note that
     * matches the configured deck+note-type pairs, newest-first, loaded lazily.
     * The local [cardStore] is still written on add/edit so screenshots stay
     * available, but the tab no longer lists from it.
     */
    val browser = AnkiCardBrowser(
        settings = { _settings.value },
        backendProvider = { backendFor(_settings.value).first },
        localStoreProvider = { cardStore }
    )

    private val audioManager: AudioManager by lazy {
        (context.applicationContext as MangaJishoApp).audioManager
    }

    /**
     * Session cache for the duplicate probe (deck+model+field+value →
     * present), under the current duplicate scope. Makes repeated lookups
     * instant; written by the probe and by successful adds (which prove
     * presence). Cleared when the scope changes, since the answer depends on it.
     */
    private val probeCache: MutableMap<AnkiDuplicateChecker.ProbeKey, Boolean> =
        Collections.synchronizedMap(
            object : LinkedHashMap<AnkiDuplicateChecker.ProbeKey, Boolean>(64, 0.75f, true) {
                override fun removeEldestEntry(
                    eldest: MutableMap.MutableEntry<AnkiDuplicateChecker.ProbeKey, Boolean>
                ): Boolean = size > 300
            }
        )

    /** Records a proven-present note so the probe (and button) shows ADDED. */
    private fun markPresent(note: AnkiNote) {
        AnkiDuplicateChecker.probeKeyFor(note)?.let { probeCache[it] = true }
    }

    @Volatile
    private var defaultTemplateCache: String? = null

    /**
     * Effective field-template source: the user's custom source when set,
     * otherwise the bundled Yomitan default.
     *
     * Takes the settings it should resolve against so a *new* settings object
     * can be priced before it is published (the marker catalogue is derived
     * from the template, and the template may have just changed).
     */
    fun fieldTemplateSource(settings: AnkiSettings = _settings.value): String {
        val custom = settings.fieldTemplate
        if (custom.isNotBlank()) return custom
        defaultTemplateCache?.let { return it }
        val bundled = runCatching {
            context.assets.open(DEFAULT_TEMPLATE_ASSET).bufferedReader().use { it.readText() }
        }.getOrDefault("")
        defaultTemplateCache = bundled
        return bundled
    }

    /** Validates a template source; null = OK, otherwise the error message. */
    fun validateTemplate(source: String): String? = templateEngine.validate(source)

    /**
     * Re-reads the `{marker}` catalogue out of [next]'s template.
     *
     * This is the only input that can change the list, so this is the only
     * place it is recomputed — deriving it at read time would either scan the
     * template on every composition of the field picker or hand the picker a
     * catalogue that has quietly drifted from the template it came from.
     */
    private fun withFreshMarkers(next: AnkiSettings): AnkiSettings =
        next.copy(availableMarkers = AnkiFieldMarkers.available(fieldTemplateSource(next)))

    init {
        // Installs that predate the stored catalogue (and an interrupted save)
        // would otherwise offer an empty picker until the next edit. Reading
        // the bundled asset is disk I/O, so it happens off the main thread and
        // re-checks first: a settings edit that landed in the meantime already
        // refreshed the list.
        if (_settings.value.availableMarkers.isEmpty()) {
            ioScope.launch {
                val current = _settings.value
                if (current.availableMarkers.isNotEmpty()) return@launch
                val refreshed = withFreshMarkers(current)
                _settings.value = refreshed
                persistAsync(refreshed)
            }
        }
    }

    fun updateSettings(next: AnkiSettings) {
        var updated = next.copy(cardFormats = next.cardFormats.take(5))
        if (updated.fieldTemplate != _settings.value.fieldTemplate ||
            updated.availableMarkers.isEmpty()
        ) {
            updated = withFreshMarkers(updated)
        }
        val scopeChanged = updated.duplicateScope != _settings.value.duplicateScope
        _settings.value = updated
        // A probe answer is scope-dependent (DECK / DECK_ROOT / COLLECTION can
        // disagree for the same note), so a scope change must drop the cache or
        // the next lookup serves stale button states.
        if (scopeChanged) probeCache.clear()
        persistAsync(updated)
        browser.markStale()
    }

    /**
     * Discards every cache (local records, screenshots, media and the in-memory
     * list) and reloads the Anki tab straight from Anki. Backs the Anki tab's
     * refresh button.
     */
    suspend fun hardRefresh() {
        browser.hardRefresh()
    }

    /** Serialized settings JSON for the Backup & restore flow. */
    fun exportSettingsJson(): String = _settings.value.toJson().toString()

    /**
     * Replaces all settings from [raw] (as produced by [exportSettingsJson]).
     * Returns null when the payload is not valid settings, so the UI can show
     * an error instead of silently wiping the current configuration.
     */
    fun importSettingsJson(raw: String): AnkiSettings? {
        val parsed = AnkiSettings.parseOrNull(raw) ?: return null
        // New exports deliberately omit the API key. Importing ordinary Anki
        // settings therefore keeps the device's current secure key; a legacy
        // file that explicitly contains a key migrates that value instead.
        val imported = parsed.copy(apiKey = parsed.apiKey.ifBlank { _settings.value.apiKey })
        updateSettings(imported)
        return imported
    }

    fun clearResult() {
        _lastResult.value = null
    }

    /**
     * Surfaces a one-off message through the same channel as add feedback
     * (the hosts' toast). Used when showing a duplicate card fails.
     */
    fun reportMessage(message: String) {
        _lastResult.value = message
    }

    /** Reports an add failure through the same channel and returns its result. */
    private fun failAdd(message: String): AnkiAddResult.Error {
        _lastResult.value = message
        return AnkiAddResult.Error(message)
    }

    companion object {
        const val DEFAULT_TEMPLATE_ASSET = "anki/default-field-templates.handlebars"
        private const val KEY_LAST_SOURCE = "anki_last_source"
        private const val KEY_API_KEY_MIGRATION_COMPLETE = "anki_api_key_secure_migration_v1"
        private const val TAG = "AnkiProbe"

        /** How long a fetched deck/model list is reused before a background refetch. */
        private const val LISTS_CACHE_TTL_MS = 30_000L
    }

    private fun backendFor(settings: AnkiSettings): Pair<AnkiBackend, AnkiBackendKind> {
        val selection = BackendSelector.select(
            context,
            settings,
            connectBackend = AnkiConnectBackend(
                server = { settings.server },
                apiKey = { settings.apiKey },
                allowInsecureHttp = { settings.allowInsecureHttp }
            ),
            droidBackend = AnkiDroidBackend(
                provider = ContentResolverDroidProvider(context),
                mediaReader = { name -> AnkiDroidMediaAccess.read(context, name) }
            )
        )
        return selection.backend to selection.kind
    }

    suspend fun testConnection(): AnkiConnectionStatus = withContext(Dispatchers.IO) {
        val settings = _settings.value
        _status.value = _status.value.copy(checking = true, message = null)
        // backendFor is outside the try's *main* body on purpose, but a throw
        // from it (e.g. a bad ContentResolver read) used to skip the whole
        // status update and leave the row in "checking" forever.
        val next = try {
            val (backend, kind) = backendFor(settings)
            val label = if (kind == AnkiBackendKind.ANKIDROID) "AnkiDroid" else "AnkiConnect"
            val version = backend.version()
            AnkiConnectionStatus(true, kind, version, "Connected ($label v$version)", false)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val kind = runCatching { backendFor(settings).second }
                .getOrDefault(AnkiBackendKind.ANKICONNECT)
            val message = if (kind == AnkiBackendKind.ANKIDROID) {
                // A raw provider exception is meaningless to the user; the
                // overwhelmingly common cause is the missing runtime grant.
                "AnkiDroid is installed but needs permission"
            } else {
                e.message ?: e.toString()
            }
            AnkiConnectionStatus(false, kind, null, message, false)
        }
        _status.value = next
        next
    }

    /**
     * Deck + model names for the settings pickers, fetched **in parallel** and
     * cached per backend. Opening Settings → Anki used to fire the two requests
     * back-to-back on every entry (up to 5 s + 15 s of AnkiConnect timeouts
     * with nothing on screen). Both lists only change when the user edits their
     * collection, so a cache younger than [LISTS_CACHE_TTL_MS] is returned
     * without touching the backend at all. Pass `force = true` to always
     * re-fetch (the picker's retry button).
     */
    suspend fun deckAndModelLists(force: Boolean = false): Pair<List<String>, List<String>> {
        val requestedKind = _settings.value.backend
        listsCache[requestedKind]?.let { cached ->
            if (!force && System.currentTimeMillis() - cached.fetchedAtMs < LISTS_CACHE_TTL_MS) {
                return cached.decks to cached.models
            }
        }
        val (backend, kind) = backendFor(_settings.value)
        val fetched = coroutineScope {
            val decks = async(Dispatchers.IO) { backend.deckNames() }
            val models = async(Dispatchers.IO) { backend.modelNames() }
            DeckModelLists(decks.await(), models.await(), System.currentTimeMillis())
        }
        listsCache = listsCache + (kind to fetched)
        return fetched.decks to fetched.models
    }

    /** Last fetched deck/model names for the current backend, or null. */
    fun cachedDeckAndModelLists(): Pair<List<String>, List<String>>? =
        listsCache[_settings.value.backend]?.let { it.decks to it.models }

    private data class DeckModelLists(
        val decks: List<String>,
        val models: List<String>,
        val fetchedAtMs: Long
    )

    @Volatile
    private var listsCache: Map<AnkiBackendKind, DeckModelLists> = emptyMap()

    suspend fun getModelFields(model: String): List<String> = withContext(Dispatchers.IO) {
        backendFor(_settings.value).first.modelFieldNames(model)
    }

    /**
     * Builds buttons for one entry: one per configured card format.
     * Without [states] every button renders UNKNOWN (fast first paint); hosts
     * pass the per-format states from [refreshDuplicateStates] to re-render
     * with live duplicate states once the deck probe completes.
     */
    fun buttonsForEntry(
        formats: List<AnkiCardFormat>,
        states: List<AnkiButtonState>? = null
    ): List<AnkiButtonRenderer.Button> =
        AnkiButtonRenderer.buttonsForEntry(formats, states)

    /**
     * Duplicate probe for every (entry, configured format): true when the
     * expression is a duplicate **under the user's configured scope**
     * (`AnkiSettings.duplicateScope`) — the exact same query the add will run
     * ([addEntry]), so the button and the tap can never disagree. Under
     * `DECK_ROOT`, for instance, a `test::test2` format counts a note in its
     * root deck `test` as a duplicate, because Anki's `deck:test` search covers
     * child decks and the add would overwrite that note. Returns entry index →
     * per-format button states (indices align with [AnkiCardFormat] order);
     * entries/formats that fail to probe are omitted (hosts render UNKNOWN).
     *
     * Fast by construction (hosts render UNKNOWN first anyway, so this never
     * blocks first paint):
     * - one template-data build per entry (shared across its formats) with
     *   media loading disabled — the duplicate query only needs the first
     *   field value, so remaining fields and dictionary media are skipped;
     * - one backend round-trip for AnkiConnect (`multi` batch), concurrent
     *   queries for AnkiDroid (local SQLite);
     * - an LRU session cache keyed by deck+model+field+value, so repeated
     *   lookups (back navigation, re-renders) never re-query.
     *
     * Empty when Anki is off, duplicate checking is off, or the backend
     * cannot answer.
     */
    suspend fun refreshDuplicateStates(
        entries: List<LookupResult>,
        noteContext: AnkiNoteContext
    ): Map<Int, List<AnkiButtonState>> = withContext(Dispatchers.Default) {
        val settings = _settings.value
        if (!settings.enable || !settings.checkForDuplicates || entries.isEmpty()) {
            AnkiLog.d(TAG, "probe skipped (enable=${settings.enable} " +
                "checkForDuplicates=${settings.checkForDuplicates} " +
                "entries=${entries.size})")
            return@withContext emptyMap()
        }
        val indexedFormats = settings.cardFormats.mapIndexedNotNull { index, format ->
            // NONE renders no button, so there is nothing to probe for it.
            if (format.isConfigured() && format.icon != AddNoteIcon.NONE) index to format else null
        }
        if (indexedFormats.isEmpty()) return@withContext emptyMap()
        val (backend, kind) = runCatching { backendFor(settings) }.getOrNull()
            ?: run {
                AnkiLog.w(TAG, "probe skipped: no backend")
                return@withContext emptyMap()
            }
        if (!backend.capabilities.canCheckDuplicates) {
            AnkiLog.w(TAG, "probe skipped: backend cannot check duplicates")
            return@withContext emptyMap()
        }
        val startedNs = System.nanoTime()
        AnkiLog.d(TAG, "probe start: entries=${entries.size} " +
            "formats=${indexedFormats.size} backend=$kind")

        // 1. Probe notes: template data once per entry, first field only.
        val probes = buildProbeNotes(entries, indexedFormats, noteContext)
        if (probes.isEmpty()) return@withContext emptyMap()

        // 2. Cache split (known = no query needed).
        val (known, uncached) = probes.partition { probeCache[it.key] != null }
        AnkiLog.d(TAG, "probe cache: ${known.size} hit, ${uncached.size} miss")

        // 3. One round-trip (batched) or concurrent queries for the misses.
        val fresh: Map<AnkiDuplicateChecker.ProbeKey, Boolean?> = try {
            queryDuplicates(backend, uncached, settings.duplicateScope)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AnkiLog.w(TAG, "probe query failed", e)
            emptyMap()
        }
        fresh.forEach { (key, duplicate) ->
            if (duplicate != null) probeCache[key] = duplicate
        }

        // 4. States: known + fresh hits; failures stay UNKNOWN (omitted).
        val (presentMode, anywayMode) =
            AnkiDuplicateChecker.presentModes(settings.duplicateBehavior)
        val decided = known.map { it to (probeCache[it.key] == true) } +
            uncached.mapNotNull { probe -> fresh[probe.key]?.let { probe to it } }
        val out = LinkedHashMap<Int, List<AnkiButtonState>>()
        decided.groupBy({ it.first.entryIndex }, { it }).forEach { (entryIndex, cells) ->
            val states = cells.map { (probe, duplicate) ->
                if (duplicate) {
                    AnkiLog.d(TAG, "probe e$entryIndex f${probe.formatIndex} " +
                        "deck='${probe.note.deckName}' duplicate")
                    AnkiButtonState(probe.formatIndex, presentMode, false, anywayMode)
                } else {
                    AnkiButtonState(probe.formatIndex, ButtonMode.ADD, false, null)
                }
            }
            if (states.isNotEmpty()) out[entryIndex] = states
        }
        AnkiLog.d(TAG, "probe done: states for ${out.size} entries " +
            "in ${(System.nanoTime() - startedNs) / 1_000_000}ms")
        out
    }

    /** One probe per (entry, configured format): first field only, no media. */
    private data class Probe(
        val entryIndex: Int,
        val formatIndex: Int,
        val key: AnkiDuplicateChecker.ProbeKey,
        val note: AnkiNote
    )

    private suspend fun buildProbeNotes(
        entries: List<LookupResult>,
        indexedFormats: List<Pair<Int, AnkiCardFormat>>,
        noteContext: AnkiNoteContext
    ): List<Probe> {
        val styles = dictionaryManager.getStyles()
        val templateSource = fieldTemplateSource()
        val out = ArrayList<Probe>()
        // One resolver shared across entries: sentence segmentation is cached
        // per sentence, so the probe pays the dictionary tokenization once.
        // It matters for correctness, not just speed — a `{sentence-furigana}`
        // first field must probe the same furigana HTML the add flow stores.
        val furiganaResolver = SentenceFuriganaResolver { text ->
            dictionaryManager.lookup(text, 1).firstOrNull()
        }
        entries.forEachIndexed { entryIndex, entry ->
            // Template data once per entry; the duplicate query only needs
            // the first field, so media loading stays disabled (default
            // no-op loader) and remaining fields are never rendered.
            val build = try {
                buildTemplateData(
                    entry,
                    noteContext,
                    styles,
                    dictionaryManager::getTag,
                    furiganaResolver = furiganaResolver
                )
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            } ?: return@forEachIndexed
            indexedFormats.forEach { (formatIndex, format) ->
                val (fieldName, field) = format.fields.entries.firstOrNull()
                    ?: return@forEach
                val value = runCatching {
                    templateEngine.renderField(
                        field.value, templateSource, build, mutableListOf()
                    )
                }.getOrDefault("")
                if (value.isBlank()) return@forEach
                val note = AnkiNote(
                    mapOf(fieldName to value),
                    emptyList(),
                    format.deck,
                    format.model
                )
                val key = AnkiDuplicateChecker.probeKeyFor(note) ?: return@forEach
                out.add(Probe(entryIndex, formatIndex, key, note))
            }
        }
        return out
    }

    /**
     * Loads the card Anki currently holds for the duplicate of [entry]'s
     * tapped [formatIndex] — the exact first-field/deck query the probe and the
     * add use, so the card shown is the one the button flagged. Null when there
     * is no duplicate, Anki is off, or the backend cannot answer.
     */
    suspend fun findDuplicateCard(
        entry: LookupResult,
        formatIndex: Int,
        noteContext: AnkiNoteContext
    ): DuplicateCard? = withContext(Dispatchers.Default) {
        val settings = _settings.value
        if (!settings.enable || !settings.checkForDuplicates) return@withContext null
        val format = settings.cardFormats.getOrNull(formatIndex)
            ?.takeIf { it.isConfigured() } ?: return@withContext null
        val (backend, _) = runCatching { backendFor(settings) }.getOrNull()
            ?: return@withContext null
        if (!backend.capabilities.canCheckDuplicates) return@withContext null
        // First field only, no media: the duplicate query needs nothing more
        // (the same light probe [refreshDuplicateStates] runs).
        val probe = buildProbeNotes(listOf(entry), listOf(formatIndex to format), noteContext)
            .firstOrNull() ?: return@withContext null
        val noteId = try {
            backend.findDuplicates(probe.note, settings.duplicateScope).firstOrNull()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        } ?: return@withContext null
        val record = browser.loadCard(noteId) ?: return@withContext null
        DuplicateCard(record, inlineCardMedia(backend, record))
    }

    /**
     * Data URIs for every image the card's fields reference, keyed by the media
     * filename as it appears in the `<img src>`.
     *
     * The preview WebView has an `https://mangajisho.local` origin, so a bare
     * Anki filename cannot resolve and the field would render the browser's
     * broken-image glyph. Bytes already in the local media cache are read from
     * disk; anything missing is pulled from the backend and cached, which is
     * the same path the Anki tab's thumbnails use.
     */
    private suspend fun inlineCardMedia(
        backend: AnkiBackend,
        record: AnkiCardRecord
    ): Map<String, String> = withContext(Dispatchers.IO) {
        val names = imageFileNames(record.fields.values).distinct()
        if (names.isEmpty()) return@withContext emptyMap()
        val dir = cardStore.mediaDirPath
        val canFetch = backend.capabilities.canRetrieveMedia
        val out = LinkedHashMap<String, String>()
        names.forEach { name ->
            var path = File(dir, name).absolutePath
            if (!File(path).isFile && canFetch) {
                val bytes = try {
                    backend.retrieveMediaFile(name)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
                if (bytes != null) {
                    path = runCatching { cardStore.cacheMedia(name, bytes) }.getOrNull() ?: path
                }
            }
            DuplicateCardPageBuilder.imageDataUri(path)?.let { out[name] = it }
        }
        out
    }

    /**
     * Existence probe for every [probes] entry, using [scope] — the same
     * [AnkiSettings.duplicateScope] the add flow uses: a single `multi`
     * round-trip on AnkiConnect, concurrent queries elsewhere. Null value =
     * query failed (stays UNKNOWN); never throws.
     */
    private suspend fun queryDuplicates(
        backend: AnkiBackend,
        probes: List<Probe>,
        scope: DuplicateScope
    ): Map<AnkiDuplicateChecker.ProbeKey, Boolean?> {
        if (probes.isEmpty()) return emptyMap()
        if (backend is AnkiConnectBackend) {
            val queried = probes.mapNotNull { probe ->
                AnkiDuplicateChecker.duplicateQueryFor(probe.note, scope)
                    ?.let { probe to it }
            }
            if (queried.isEmpty()) {
                return probes.associate { it.key to false }
            }
            val hits = backend.findNotesMulti(queried.map { it.second })
            val out = LinkedHashMap<AnkiDuplicateChecker.ProbeKey, Boolean?>()
            queried.forEachIndexed { i, (probe, _) ->
                out[probe.key] = hits.getOrNull(i)?.isNotEmpty()
            }
            probes.forEach { probe ->
                if (queried.none { it.first === probe }) out[probe.key] = false
            }
            return out
        }
        return coroutineScope {
            probes.map { probe ->
                async {
                    probe.key to try {
                        backend.findDuplicates(probe.note, scope).isNotEmpty()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        // Query failed: stays UNKNOWN, never "no duplicate".
                        null
                    }
                }
            }.awaitAll().toMap()
        }
    }

    /**
     * Downloads an entry's pronunciation audio (bytes only, no upload).
     * Exposed so hosts can prefetch while the user picks a screenshot region,
     * then hand the result to [addEntry]'s `prefetchedAudio` — the network
     * download (the slow part) overlaps the selection UI instead of
     * serializing after it. Null when no audio was found.
     *
     * Returns null immediately — without touching the network — when [format]
     * has no `{audio}` field. [addEntry] drops the prefetch in that case
     * anyway, so downloading it anyway was pure waste: up to five HTTP
     * round-trips (one per source in priority order) plus a `cacheDir/audio`
     * write, on every single card add, for audio that was then discarded.
     * The check lives here rather than at each call site because the three
     * hosts all forgot it.
     */
    suspend fun fetchAnkiAudio(
        entry: LookupResult,
        format: AnkiCardFormat
    ): AudioManager.AnkiAudio? {
        if (!wantsAnkiAudio(format)) return null
        return withContext(Dispatchers.IO) {
            val expression = entry.term.expression.ifEmpty { entry.matched }
            val reading = entry.term.reading.ifEmpty { expression }
            audioManager.fetchForAnki(expression, reading)
        }
    }

    /**
     * True when [format] actually renders an `{audio}` marker, i.e. the only
     * case where a download is worth starting. Mirrors the marker half of
     * [addEntry]'s `audioRequested`; the backend-capability half cannot be
     * checked without suspending for a connection, and downloading for a
     * backend that cannot store media is a miss the add already tolerates.
     */
    fun wantsAnkiAudio(format: AnkiCardFormat): Boolean = format.usesAudioField()

    /**
     * True when tapping an add button for [format] should first prompt for a
     * screen-region screenshot: the toggle for this host ([inApp] = in-app
     * dictionary page, else floating popup) is on AND the format actually
     * uses the `{screenshot}` marker.
     */
    fun shouldPromptScreenshot(format: AnkiCardFormat, inApp: Boolean): Boolean {
        val settings = _settings.value
        val toggle = if (inApp) settings.screenshotPromptInApp else settings.screenshotPromptInPopup
        return toggle && usesScreenshotMarker(format.fields.values.map { it.value })
    }

    /**
     * True when tapping an add button from [inApp] (in-app dictionary page) or
     * not (floating popup) should first prompt for a free-text source. Unlike
     * the screenshot prompt this is not gated on a marker, so a format can use
     * `{source}` freely.
     */
    fun shouldPromptSource(inApp: Boolean): Boolean = _settings.value.shouldPromptSource(inApp)

    /**
     * The host's real question: can the lookup answer `{source}` by itself?
     *
     * [detectedSource] is `MangaSourceInfo.sourceLabel` for the lookup in
     * flight, so a card added over a reader page that named the series and
     * chapter never opens the prompt — the same `{source}` field fills itself
     * in from the detection. Blank (nothing detected, wrong app in the
     * foreground, integration off) falls back to asking the user, so the
     * toggle still does what it says everywhere else.
     */
    fun shouldPromptSource(inApp: Boolean, detectedSource: String): Boolean =
        _settings.value.shouldPromptSource(inApp, detectedSource)

    /**
     * Last source the user accepted in the add prompt (pre-fills the field
     * when [AnkiSettings.sourceRememberLast] is on). Stored outside the
     * settings blob so writing it never re-renders live dictionary results
     * (which the settings flow does).
     */
    fun lastSource(): String = prefs.getString(KEY_LAST_SOURCE, "").orEmpty()

    fun rememberLastSource(value: String) {
        prefs.edit().putString(KEY_LAST_SOURCE, value).apply()
    }

    /**
     * Stores already-downloaded audio in Anki's media collection, returning
     * the stored filename (or null when the upload failed).
     */
    private suspend fun storeAudio(
        audio: AudioManager.AnkiAudio,
        backend: AnkiBackend
    ): String? {
        return try {
            backend.storeMediaFile(
                audio.fileName,
                android.util.Base64.encodeToString(audio.bytes, android.util.Base64.NO_WRAP)
            ).also {
                AnkiLog.d(TAG, "audio stored: requested=${audio.fileName} (${audio.bytes.size}b) effective=$it")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AnkiLog.w(TAG, "audio store failed for ${audio.fileName}", e)
            null
        }
    }

    /**
     * Downloads an entry's pronunciation audio and stores it in Anki's media
     * collection, returning the stored filename (or null when no audio was
     * found or the upload failed).
     */
    private suspend fun resolveAndStoreAudio(
        entry: LookupResult,
        backend: AnkiBackend
    ): String? {
        val expression = entry.term.expression.ifEmpty { entry.matched }
        val reading = entry.term.reading.ifEmpty { expression }
        val audio = audioManager.fetchForAnki(expression, reading)
        if (audio == null) {
            AnkiLog.d(TAG, "audio miss for $expression [$reading]")
            return null
        }
        return storeAudio(audio, backend)
    }

    /**
     * Stores a screenshot crop in Anki's media collection (Yomitan's
     * `injectAnkiNoteScreenshot` path), returning the stored filename (or
     * null when the upload failed).
     */
    private suspend fun storeScreenshot(
        screenshot: ScreenshotUpload,
        backend: AnkiBackend
    ): String? {
        return try {
            backend.storeMediaFile(
                screenshot.fileName,
                android.util.Base64.encodeToString(screenshot.bytes, android.util.Base64.NO_WRAP)
            ).also {
                AnkiLog.d(TAG, "screenshot stored: requested=${screenshot.fileName} (${screenshot.bytes.size}b) effective=$it")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AnkiLog.w(TAG, "screenshot store failed for ${screenshot.fileName}", e)
            null
        }
    }

    /**
     * Builds the exact note the add flow would send (same fields/tags), or
     * null when it would be rejected as empty. Shared by [addEntry] and the
     * duplicate probe so the indicator always matches what tapping does.
     */
    private suspend fun buildProbeNote(
        entry: LookupResult,
        format: AnkiCardFormat,
        noteContext: AnkiNoteContext,
        settings: AnkiSettings,
        audioFileName: String? = null,
        screenshotFileName: String? = null
    ): AnkiNote? {
        val styles = dictionaryManager.getStyles()
        val built = AnkiNoteBuilder.createNote(
            entry = entry,
            format = format,
            context = noteContext,
            extraTags = settings.tags,
            dictionaryCss = styles,
            tagResolver = dictionaryManager::getTag,
            mediaLoader = dictionaryManager::getMediaFile,
            templateSource = fieldTemplateSource(),
            engine = templateEngine,
            audioFileName = audioFileName,
            screenshotFileName = screenshotFileName,
            furiganaResolver = SentenceFuriganaResolver { text ->
                dictionaryManager.lookup(text, 1).firstOrNull()
            }
        )
        return built.note.takeIf { AnkiNoteBuilder.isNoteValid(it) }
    }

    /**
     * Full add flow for one (entry, format): media → build → duplicate check →
     * add/overwrite per settings → optional suspend + sync.
     *
     * @param prefetchedAudio audio bytes downloaded while the user was picking
     *   a screenshot region ([fetchAnkiAudio]); used instead of downloading
     *   again when non-null (a null value means "no prefetch", not "no
     *   audio" — the flow still downloads when `{audio}` is requested).
     * @param screenshot screenshot crop to store for `{screenshot}` fields;
     *   null = no screenshot (marker renders empty).
     */
    suspend fun addEntry(
        entry: LookupResult,
        formatIndex: Int,
        noteContext: AnkiNoteContext,
        prefetchedAudio: AudioManager.AnkiAudio? = null,
        screenshot: ScreenshotUpload? = null
    ): AnkiAddResult = withContext(Dispatchers.Default) {
        val settings = _settings.value
        if (!settings.enable) return@withContext failAdd("Anki integration is disabled")
        val format = settings.cardFormats.getOrNull(formatIndex)
            ?: return@withContext failAdd("Unknown card format")
        if (!format.isConfigured()) {
            return@withContext failAdd("Card format \"${format.name}\" has no deck/model")
        }
        val (backend, _) = backendFor(settings)
        try {
            // `{audio}` fields need pronunciation audio stored in Anki's media
            // collection first (Yomitan's injectAnkiNoteMedia audio path):
            // download across the audio-source priority order, upload via
            // `storeMediaFile`, then render fields with the filename so the
            // marker becomes `[sound:<file>]`. Missing audio is non-fatal —
            // the note still goes through without it (flagged in feedback).
            val audioRequested = backend.capabilities.canStoreMedia && format.usesAudioField()
            val audioFileName = if (audioRequested) {
                if (prefetchedAudio != null) {
                    storeAudio(prefetchedAudio, backend)
                } else {
                    resolveAndStoreAudio(entry, backend)
                }
            } else {
                null
            }
            // Flags a requested-but-missing `{audio}` in the toast instead of
            // silently dropping it (previously the AnkiDroid path did this).
            fun withAudioNote(message: String): String =
                if (audioRequested && audioFileName == null) "$message (audio unavailable)" else message
            // `{screenshot}` fields need the user-picked crop stored the same
            // way (Yomitan's injectAnkiNoteScreenshot path). A missing upload
            // is non-fatal like audio — the note still goes through, flagged.
            val screenshotRequested = backend.capabilities.canStoreMedia &&
                screenshot != null &&
                usesScreenshotMarker(format.fields.values.map { it.value })
            val screenshotFileName = if (screenshotRequested) {
                storeScreenshot(screenshot, backend)
            } else {
                null
            }
            fun withMediaNote(message: String): String {
                var out = withAudioNote(message)
                if (screenshotRequested && screenshotFileName == null) {
                    out += " (screenshot unavailable)"
                }
                return out
            }
            val note = buildProbeNote(entry, format, noteContext, settings, audioFileName, screenshotFileName)
                ?: return@withContext failAdd("Empty note (deck/model/fields missing)")

            var duplicateIds: List<Long> = emptyList()
            if (settings.checkForDuplicates) {
                // A failed query must abort, not continue as "no duplicates":
                // defaulting to empty would let a broken connection overwrite
                // a note the user never consented to touching (OVERWRITE) or
                // add past a PREVENT rule. Surfacing as an add error is what
                // Yomitan does too (its add ends with an error dialog).
                duplicateIds = try {
                    backend.findDuplicates(note, settings.duplicateScope)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    throw AnkiException.ankiError("Duplicate check failed: ${e.message ?: e}")
                }
                if (duplicateIds.isNotEmpty() && settings.duplicateBehavior == DuplicateBehavior.PREVENT) {
                    _lastResult.value = "Already in Anki"
                    markPresent(note)
                    return@withContext AnkiAddResult.DuplicatePrevented
                }
            }

            var effectiveFields = note.fields
            val result = if (duplicateIds.isNotEmpty() &&
                settings.duplicateBehavior == DuplicateBehavior.OVERWRITE
            ) {
                val target = duplicateIds.first()
                val existing = try {
                    backend.notesInfo(listOf(target)).firstOrNull()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
                val merged = LinkedHashMap<String, String>()
                note.fields.forEach { (name, newValue) ->
                    val existingValue = existing?.optJSONObject("fields")
                        ?.optJSONObject(name)?.optString("value", "") ?: ""
                    merged[name] = AnkiNoteBuilder.getOverwrittenField(
                        existingValue,
                        newValue,
                        settings.effectiveOverwriteMode(format, name)
                    )
                }
                backend.updateNoteFields(target, merged)
                effectiveFields = merged
                _lastResult.value = withMediaNote("Overwrote Anki note")
                AnkiAddResult.Overwritten(target)
            } else {
                val id = backend.addNote(note)
                if (settings.suspendNewCards && backend.capabilities.canSuspend) {
                    // AnkiConnect suspends cards; note->cards resolution is
                    // server-side via the note id query path. Best effort.
                    try {
                        backend.suspend(listOf(id))
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                    }
                }
                if (settings.forceSync && backend.capabilities.canSync) {
                    try {
                        backend.sync()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                    }
                }
                _lastResult.value = withMediaNote(
                    if (duplicateIds.isNotEmpty()) {
                        "Added duplicate to Anki"
                    } else {
                        "Added to Anki"
                    }
                )
                if (duplicateIds.isNotEmpty()) AnkiAddResult.AddedDuplicate(id) else AnkiAddResult.Added(id)
            }
            markPresent(note)
            recordCard(entry, noteContext, format, note.copy(fields = effectiveFields), result, screenshotFileName, screenshot)
            result
        } catch (e: AnkiException) {
            // A blank message must surface as *something*: hosts toast/detail
            // on these strings and an empty message meant total silence.
            failAdd((e.message ?: "").ifBlank { "Anki error" })
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failAdd(e.message?.ifBlank { "Anki error" } ?: "Anki error")
        }
    }

    /**
     * Persists a successfully created/overwritten card to the local history
     * (the Anki tab). Duplicate-prevented adds never reach here. The screenshot
     * is copied into the store's media dir under the effective Anki filename so
     * the detail preview and list thumbnail can render it without Anki.
     */
    private suspend fun recordCard(
        entry: LookupResult,
        noteContext: AnkiNoteContext,
        format: AnkiCardFormat,
        note: AnkiNote,
        result: AnkiAddResult,
        screenshotFileName: String?,
        screenshot: ScreenshotUpload?
    ) {
        val noteId = when (result) {
            is AnkiAddResult.Added -> result.noteId
            is AnkiAddResult.AddedDuplicate -> result.noteId
            is AnkiAddResult.Overwritten -> result.noteId
            else -> return
        }
        val record = AnkiCardRecord(
            noteId = noteId,
            expression = entry.term.expression.ifEmpty { entry.matched },
            reading = entry.term.reading,
            sentence = noteContext.sentence,
            deck = note.deckName,
            model = note.modelName,
            formatName = format.name,
            fields = note.fields,
            dateAdded = System.currentTimeMillis(),
            source = AnkiCardSource.APP
        )
        val localScreenshot = screenshot?.let {
            it.copy(fileName = screenshotFileName ?: it.fileName)
        }
        runCatching { cardStore.upsert(record, localScreenshot) }
            .onSuccess { browser.prepend(it) }
            .onFailure { AnkiLog.w(TAG, "card history save failed", it) }    }

    /**
     * Edits an existing note's fields from the Anki tab. Writes through the
     * active backend, then updates the local history so the list/preview
     * reflect the change. Returns null on success, otherwise an error message.
     */
    suspend fun updateCardFields(noteId: Long, fields: Map<String, String>): String? =
        withContext(Dispatchers.IO) {
            try {
                val (backend, _) = backendFor(_settings.value)
                backend.updateNoteFields(noteId, fields)
                browser.patchFields(noteId, fields)
                null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                e.message?.ifBlank { "Anki error" }
            }
        }

    /**
     * Deletes a card from Anki (the Anki tab delete actions) and from the
     * local history. Returns null on success, otherwise an error message.
     */
    suspend fun deleteCard(noteId: Long): String? = withContext(Dispatchers.IO) {
        try {
            val (backend, _) = backendFor(_settings.value)
            if (!backend.capabilities.canDeleteNotes) {
                throw AnkiException.unsupported("This backend can't delete notes")
            }
            backend.deleteNotes(listOf(noteId))
            cardStore.remove(noteId)
            browser.remove(noteId)
            null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            e.message?.ifBlank { "Anki error" }
        }
    }

    /**
     * Sets a card's `{screenshot}` image from the Anki tab. Uploads the crop,
     * then either rewrites every field reference from the old media filename to
     * the effective new one (an existing screenshot) or writes a fresh
     * `<img src=...>` into the card's screenshot field (a card that had none).
     * Updates the note in Anki, caches the media locally and patches the loaded
     * browser list. Returns null on success, else an error message.
     */
    suspend fun replaceCardScreenshot(
        noteId: Long,
        screenshot: ScreenshotUpload
    ): String? = withContext(Dispatchers.IO) {
        try {
            val (backend, _) = backendFor(_settings.value)
            if (!backend.capabilities.canStoreMedia) {
                throw AnkiException.unsupported("This backend can't store media")
            }
            // Prefer the loaded browser record (freshest, from Anki) over the
            // local metadata cache. Note content is never persisted locally.
            val record = browser.cards.value.firstOrNull { it.noteId == noteId }
                ?: browser.loadCard(noteId)
                ?: throw AnkiException.ankiError("Card not found")
            // The old filename is whatever the card's own `<img>` field
            // references — not just the local cache path, which may be absent
            // for cards created elsewhere.
            val oldName = record.screenshotPath?.let { File(it).name }
                ?: imageFileNames(record.fields.values).firstOrNull()
            val base64 = android.util.Base64.encodeToString(
                screenshot.bytes, android.util.Base64.NO_WRAP
            )
            val effective = backend.storeMediaFile(screenshot.fileName, base64)
            val target = screenshotFieldFor(record, _settings.value.cardFormats)
                ?: throw AnkiException.ankiError("No screenshot field on this note type")
            val newFields = record.fields.toMutableMap().apply {
                put(target, setScreenshotValue(this[target].orEmpty(), effective, oldName))
            }
            backend.updateNoteFields(noteId, newFields)
            val stored = cardStore.upsert(
                record.copy(fields = newFields),
                screenshot.copy(fileName = effective)
            )
            browser.patchFields(noteId, newFields)
            browser.patchScreenshot(noteId, stored.screenshotPath)
            AnkiLog.d(TAG, "screenshot set: note=$noteId field=$target old=$oldName effective=$effective")
            null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AnkiLog.w(TAG, "screenshot set failed", e)
            e.message?.ifBlank { "Anki error" }
        }
    }
}
