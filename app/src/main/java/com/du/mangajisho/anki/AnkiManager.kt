package com.du.mangajisho.anki

import android.content.Context
import android.content.SharedPreferences
import com.du.mangajisho.anki.backend.AnkiBackend
import com.du.mangajisho.anki.backend.AnkiConnectBackend
import com.du.mangajisho.anki.backend.AnkiDroidBackend
import com.du.mangajisho.anki.backend.AnkiException
import com.du.mangajisho.anki.backend.BackendSelector
import com.du.mangajisho.anki.backend.ContentResolverDroidProvider
import com.du.mangajisho.anki.template.AnkiTemplateEngine
import com.du.mangajisho.dictionary.DictionaryManager
import de.manhhao.hoshi.LookupResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/**
 * Singleton owner of Anki state (held by `MangaJishoApp`): settings +
 * connection status + the high-level API the UI calls.
 *
 * Phase 1 behavior notes:
 * - Buttons render in UNKNOWN (green, enabled) state without pre-checking
 *   duplicates (avoids N×M backend queries per search); the full
 *   duplicate flow runs on the add click.
 * - Dictionary media upload (`storeMediaFile`) lands in Phase 2; the note is
 *   added with inlined HTML as rendered.
 */
class AnkiManager(
    private val context: Context,
    private val dictionaryManager: DictionaryManager,
    private val prefs: SharedPreferences
) {
    private val _settings = MutableStateFlow(AnkiSettings.load(prefs))
    val settings: StateFlow<AnkiSettings> = _settings.asStateFlow()

    private val _status = MutableStateFlow(AnkiConnectionStatus())
    val status: StateFlow<AnkiConnectionStatus> = _status.asStateFlow()

    private val _lastResult = MutableStateFlow<String?>(null)
    val lastResult: StateFlow<String?> = _lastResult.asStateFlow()

    /** Shared template engine (compiled templates are cached inside). */
    val templateEngine = AnkiTemplateEngine()

    @Volatile
    private var defaultTemplateCache: String? = null

    /**
     * Effective field-template source: the user's custom source when set,
     * otherwise the bundled Yomitan default.
     */
    fun fieldTemplateSource(): String {
        val custom = _settings.value.fieldTemplate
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

    fun updateSettings(next: AnkiSettings) {
        _settings.value = next.copy(cardFormats = next.cardFormats.take(5))
        _settings.value.save(prefs)
    }

    fun clearResult() {
        _lastResult.value = null
    }

    companion object {
        const val DEFAULT_TEMPLATE_ASSET = "anki/default-field-templates.handlebars"
    }

    private fun backendFor(settings: AnkiSettings): Pair<AnkiBackend, AnkiBackendKind> {
        val selection = BackendSelector.select(
            context,
            settings,
            connectBackend = AnkiConnectBackend(
                server = { settings.server },
                apiKey = { settings.apiKey }
            ),
            droidBackend = AnkiDroidBackend(ContentResolverDroidProvider(context))
        )
        return selection.backend to selection.kind
    }

    suspend fun testConnection(): AnkiConnectionStatus = withContext(Dispatchers.IO) {
        val settings = _settings.value
        _status.value = _status.value.copy(checking = true, message = null)
        val (_, kind) = backendFor(settings)
        val next = try {
            val (backend, _) = backendFor(settings)
            val version = backend.version()
            AnkiConnectionStatus(true, kind, version, "Connected (AnkiConnect v$version)", false)
        } catch (e: AnkiException) {
            AnkiConnectionStatus(false, kind, null, e.message, false)
        } catch (e: Exception) {
            AnkiConnectionStatus(false, kind, null, e.message, false)
        }
        _status.value = next
        next
    }

    suspend fun getDecks(): List<String> = withContext(Dispatchers.IO) {
        backendFor(_settings.value).first.deckNames()
    }

    suspend fun getModels(): List<String> = withContext(Dispatchers.IO) {
        backendFor(_settings.value).first.modelNames()
    }

    suspend fun getModelFields(model: String): List<String> = withContext(Dispatchers.IO) {
        backendFor(_settings.value).first.modelFieldNames(model)
    }

    /** Builds buttons for one entry: one per configured card format, UNKNOWN state. */
    fun buttonsForEntry(formats: List<AnkiCardFormat>): List<AnkiButtonRenderer.Button> =
        formats.mapIndexedNotNull { index, format ->
            if (!format.isConfigured()) return@mapIndexedNotNull null
            AnkiButtonRenderer.Button(
                formatIndex = index,
                state = AnkiButtonState(index, ButtonMode.UNKNOWN, disabled = false),
                formatName = format.name,
                icon = format.icon
            )
        }

    /**
     * Full add flow for one (entry, format): build → duplicate check →
     * add/overwrite per settings → optional suspend + sync.
     */
    suspend fun addEntry(
        entry: LookupResult,
        formatIndex: Int,
        noteContext: AnkiNoteContext
    ): AnkiAddResult = withContext(Dispatchers.Default) {
        val settings = _settings.value
        if (!settings.enable) return@withContext AnkiAddResult.Error("Anki integration is disabled")
        val format = settings.cardFormats.getOrNull(formatIndex)
            ?: return@withContext AnkiAddResult.Error("Unknown card format")
        if (!format.isConfigured()) {
            return@withContext AnkiAddResult.Error("Card format \"${format.name}\" has no deck/model")
        }
        val (backend, _) = backendFor(settings)
        try {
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
                engine = templateEngine
            )
            if (!AnkiNoteBuilder.isNoteValid(built.note)) {
                return@withContext AnkiAddResult.Error("Empty note (deck/model/fields missing)")
            }

            var duplicateIds: List<Long> = emptyList()
            if (settings.checkForDuplicates) {
                duplicateIds = runCatching {
                    backend.findDuplicates(built.note, settings.duplicateScope)
                }.getOrDefault(emptyList())
                if (duplicateIds.isNotEmpty() && settings.duplicateBehavior == DuplicateBehavior.PREVENT) {
                    _lastResult.value = "Already in Anki"
                    return@withContext AnkiAddResult.DuplicatePrevented
                }
            }

            val noteId = if (duplicateIds.isNotEmpty() &&
                settings.duplicateBehavior == DuplicateBehavior.OVERWRITE
            ) {
                val target = duplicateIds.first()
                val existing = runCatching { backend.notesInfo(listOf(target)).firstOrNull() }
                    .getOrNull()
                val merged = LinkedHashMap<String, String>()
                built.note.fields.forEach { (name, newValue) ->
                    val existingValue = existing?.optJSONObject("fields")
                        ?.optJSONObject(name)?.optString("value", "") ?: ""
                    merged[name] = AnkiNoteBuilder.getOverwrittenField(
                        existingValue,
                        newValue,
                        settings.effectiveOverwriteMode(format, name)
                    )
                }
                backend.updateNoteFields(target, merged)
                _lastResult.value = "Overwrote Anki note"
                AnkiAddResult.Overwritten(target)
            } else {
                val id = backend.addNote(built.note)
                if (settings.suspendNewCards && backend.capabilities.canSuspend) {
                    // AnkiConnect suspends cards; note->cards resolution is
                    // server-side via the note id query path. Best effort.
                    runCatching { backend.suspend(listOf(id)) }
                }
                if (settings.forceSync && backend.capabilities.canSync) {
                    runCatching { backend.sync() }
                }
                _lastResult.value = if (duplicateIds.isNotEmpty()) {
                    "Added duplicate to Anki"
                } else {
                    "Added to Anki"
                }
                if (duplicateIds.isNotEmpty()) AnkiAddResult.AddedDuplicate(id) else AnkiAddResult.Added(id)
            }
            noteId
        } catch (e: AnkiException) {
            _lastResult.value = e.message
            AnkiAddResult.Error(e.message ?: "Anki error")
        } catch (e: Exception) {
            _lastResult.value = e.message
            AnkiAddResult.Error(e.message ?: "Anki error")
        }
    }
}
