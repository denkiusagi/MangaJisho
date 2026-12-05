package app.mangajisho.ui.search

import android.content.Context
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.mangajisho.MangaJishoApp
import app.mangajisho.anki.AnkiAddResult
import app.mangajisho.anki.AnkiButtonState
import app.mangajisho.anki.ButtonMode
import app.mangajisho.anki.AnkiDuplicateChecker
import app.mangajisho.anki.AnkiManager
import app.mangajisho.anki.AnkiNoteContext
import app.mangajisho.anki.AnkiRenderContext
import app.mangajisho.anki.DuplicateCardPageBuilder
import app.mangajisho.anki.encodeScreenshot
import app.mangajisho.audio.AudioManager
import app.mangajisho.dictionary.DictionaryImportProgress
import app.mangajisho.dictionary.DictionaryManager
import app.mangajisho.dictionary.ImportedDictionary
import app.mangajisho.dictionary.ResultPageBuilder
import app.mangajisho.ui.theme.DictionaryPageTheme
import app.mangajisho.ui.theme.resolveDictionaryPageTheme
import de.manhhao.hoshi.LookupResult
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class SearchUiState(
    val loadingDictionaries: Boolean = true,
    val dictionaries: List<ImportedDictionary> = emptyList(),
    val searching: Boolean = false,
    val query: String = "",
    val results: List<LookupResult> = emptyList(),
    val html: String? = null,
    val error: String? = null,
    val importProgress: DictionaryImportProgress? = null,
    val canGoBack: Boolean = false,
    /** Audio debug page replacing [html] (null = results showing). */
    val debugHtml: String? = null
)

class SearchViewModel(
    private val context: Context
) : ViewModel() {

    private val manager: DictionaryManager = (context.applicationContext as MangaJishoApp).dictionaryManager
    /** Policy consumed by the result WebView for external dictionary resources. */
    val externalResourcesAllowed: StateFlow<Boolean> = manager.externalResourcesAllowed

    private val ankiManager: AnkiManager = (context.applicationContext as MangaJishoApp).ankiManager

    private val audioManager: app.mangajisho.audio.AudioManager =
        (context.applicationContext as MangaJishoApp).audioManager

    private val appearanceManager =
        (context.applicationContext as MangaJishoApp).appearanceManager

    /** Latest Anki add feedback (toast text); null when nothing to show. */
    val ankiMessage = ankiManager.lastResult

    fun clearAnkiMessage() = ankiManager.clearResult()

    /** Latest audio failure (toast text); null when nothing to show. */
    val audioMessage = audioManager.lastError

    fun clearAudioMessage() = audioManager.clearError()

    private val _uiState = MutableStateFlow(SearchUiState())
    val uiState: StateFlow<SearchUiState> = _uiState.asStateFlow()

    /**
     * Current page theme (dark mode + background). Also used by the screen to
     * paint the WebView canvas so the page never flashes a different colour
     * while loading. Recomputed whenever the appearance settings change.
     */
    private val _pageTheme = MutableStateFlow(currentPageTheme())
    val pageTheme: StateFlow<DictionaryPageTheme> = _pageTheme.asStateFlow()

    private fun currentPageTheme(): DictionaryPageTheme {
        val appearance = appearanceManager.state.value
        return resolveDictionaryPageTheme(context, appearance, appearance.mainUseAppBackground)
    }

    private var searchJob: Job? = null

    /**
     * Last deck-probe result for the shown results (entry index → per-format
     * button states). Reset on every search so UNKNOWN paints first and stale
     * indices never leak into new results; the probe re-renders when done.
     */
    private var ankiStates: Map<Int, List<AnkiButtonState>> = emptyMap()
    private var ankiRefreshJob: Job? = null

    /** Per-entry audio playback states (spinner / crossed speaker). */
    private var audioStates: Map<Int, app.mangajisho.audio.AudioButtonRenderer.AudioPlayState> =
        emptyMap()

    /**
     * Pending in-app screenshot add (Settings → Anki → Screenshot → in-app
     * prompt): non-null while the region-selection overlay is up. The Screen
     * layer renders the overlay from this and reports the captured bitmap (or
     * cancellation) back; meanwhile the pronunciation audio prefetches in
     * [pendingScreenshotAudio].
     */
    private val _screenshotRequest = MutableStateFlow<PendingInAppScreenshot?>(null)
    val screenshotRequest: StateFlow<PendingInAppScreenshot?> = _screenshotRequest.asStateFlow()
    private var pendingScreenshotPatch: ((app.mangajisho.anki.AnkiButtonRenderer.Button) -> Unit)? = null
    private var pendingScreenshotPrior: AnkiButtonState? = null
    private var pendingScreenshotAudio: Deferred<AudioManager.AnkiAudio?>? = null

    /**
     * Source prompt (source step of an add, after the screenshot step):
     * non-null while the dialog is up. The Screen renders it and reports the
     * entered text or a cancellation back through
     * [onSourceSubmitted]/[onSourceCancelled].
     */
    private val _sourceRequest = MutableStateFlow<InAppSourceRequest?>(null)
    val sourceRequest: StateFlow<InAppSourceRequest?> = _sourceRequest.asStateFlow()

    /** The in-flight add waiting on the (optional) source prompt. */
    private var pendingInAppAdd: PendingInAppAdd? = null

    /** Previous queries from followed dictionary links (for the back button). */
    private val queryHistory = ArrayDeque<String>()

    init {
        loadDictionaries()
        // Keep the search page in sync with imports made from the Settings tab.
        viewModelScope.launch {
            manager.dictionaries.collect { dicts ->
                _uiState.value = _uiState.value.copy(dictionaries = dicts)
                if (dicts.isNotEmpty()) search(_uiState.value.query)
            }
        }
        viewModelScope.launch {
            manager.importProgress.collect { progress ->
                _uiState.value = _uiState.value.copy(importProgress = progress)
            }
        }
        viewModelScope.launch {
            // Reload dictionary result pages under the new external-resource
            // policy. Re-render from the current state maps so Anki/audio
            // buttons do not regress to stale server-rendered values.
            manager.externalResourcesAllowed.collect {
                val state = _uiState.value
                if (state.query.isNotBlank() && state.results.isNotEmpty()) {
                    _uiState.value = state.copy(html = buildHtml(state.results))
                    refreshAnkiStates(state.results, state.query)
                }
            }
        }
        viewModelScope.launch {
            // Theme mode / colour theme / background toggle changes repaint the
            // results with the new page colours (no re-lookup). Only the fields
            // the page theme actually consumes are mapped in — animations/-
            // transition/outline settings recolour nothing here, and without
            // this filter every appearance tweak (including ones made while the
            // tab is hidden) rebuilt the whole results HTML.
            appearanceManager.state
                .map {
                    resolveDictionaryPageTheme(
                        context,
                        it,
                        it.mainUseAppBackground
                    )
                }
                .distinctUntilChanged { old, new ->
                    old.dark == new.dark && old.backgroundHex == new.backgroundHex
                }
                .collect { theme ->
                    _pageTheme.value = theme
                    val state = _uiState.value
                    if (state.query.isNotBlank() && state.results.isNotEmpty()) {
                        _uiState.value = state.copy(html = buildHtml(state.results))
                    }
                }
        }
        viewModelScope.launch {
            // Re-render results when Anki enable/formats change (e.g. the user
            // turns Anki on in Settings while results are showing), so the add
            // buttons appear without needing a fresh search. States are
            // re-probed because the formats (and their decks) may differ.
            ankiManager.settings
                .map { it.enable to it.cardFormats }
                .distinctUntilChanged()
                .collect {
                    val state = _uiState.value
                    if (state.query.isNotBlank() && state.results.isNotEmpty()) {
                        ankiStates = emptyMap()
                        _uiState.value = state.copy(html = buildHtml(state.results))
                        refreshAnkiStates(state.results, state.query)
                    }
                }
        }
        viewModelScope.launch {
            // Re-render results when the audio debug-button toggle changes, so
            // it appears/disappears without needing a fresh search.
            // (No distinctUntilChanged: it is a no-op on StateFlow and
            // deprecated.)
            audioManager.debugEnabled
                .collect {
                    val state = _uiState.value
                    if (state.query.isNotBlank() && state.results.isNotEmpty()) {
                        _uiState.value = state.copy(html = buildHtml(state.results))
                    }
                }
        }
    }

fun loadDictionaries() {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(loadingDictionaries = true, error = null)
            try {
                val zipDir = File(
                    context.applicationContext.getExternalFilesDir(null)
                        ?: context.applicationContext.filesDir,
                    "dictionaries"
                )
                val dicts = manager.importFromZipDir(zipDir)
                _uiState.value = _uiState.value.copy(
                    loadingDictionaries = false,
                    dictionaries = dicts
                )
                search(_uiState.value.query)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _uiState.value = _uiState.value.copy(
                    loadingDictionaries = false,
                    error = e.message
                )
            }
        }
    }

    fun onQueryChange(query: String) {
        // Typing starts a fresh search: discard any "see also" link history so
        // a typed query is never stacked on top of link navigation.
        queryHistory.clear()
        _uiState.value = _uiState.value.copy(query = query, canGoBack = false)
        search(query)
    }

    /**
     * Follows an internal dictionary link ("see also"): remembers the current
     * query for the back button (unless it's blank or identical) and searches
     * the linked term. Typing in the field ([onQueryChange]) never touches the
     * history, so back always returns to real previous lookups.
     */
    fun onLinkLookup(term: String) {
        val current = _uiState.value.query
        if (term.trim() == current.trim()) {
            if (current.isNotBlank()) search(current)
            return
        }
        if (current.isNotBlank()) {
            queryHistory.addLast(current)
            if (queryHistory.size > MAX_HISTORY) queryHistory.removeFirst()
        }
        _uiState.value = _uiState.value.copy(query = term, canGoBack = queryHistory.isNotEmpty())
        search(term)
    }

    /** Pops the link-follow history; false when there is nothing to go back to. */
    fun onBack(): Boolean {
        val previous = queryHistory.removeLastOrNull() ?: return false
        _uiState.value = _uiState.value.copy(query = previous, canGoBack = queryHistory.isNotEmpty())
        search(previous)
        return true
    }

    private fun search(query: String) {
        searchJob?.cancel()
        ankiRefreshJob?.cancel()
        ankiStates = emptyMap()
        audioStates = emptyMap()
        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            _uiState.value = _uiState.value.copy(searching = false, results = emptyList(), html = null, debugHtml = null)
            return
        }
        searchJob = viewModelScope.launch {
            _uiState.value = _uiState.value.copy(searching = true)
            try {
                val results = manager.lookup(trimmed)
                val html = buildHtml(results)
                _uiState.value = _uiState.value.copy(
                    searching = false,
                    results = results,
                    html = html,
                    debugHtml = null
                )
                refreshAnkiStates(results, trimmed)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // A dictionary/lookup failure must not crash the app mid-search:
                // show it in the search error field instead.
                _uiState.value = _uiState.value.copy(
                    searching = false,
                    results = emptyList(),
                    html = null,
                    debugHtml = null,
                    error = e.message?.ifBlank { e.toString() } ?: "Lookup failed"
                )
            }
        }
    }

    /**
     * Deck-probe refresh for the shown results: checks every entry against
     * each button's own deck, then re-renders with live states (ADDED check
     * where the expression is already in that deck). Late results from a
     * superseded search are dropped by identity check + job cancellation.
     */
    private fun refreshAnkiStates(results: List<LookupResult>, query: String) {
        ankiRefreshJob?.cancel()
        ankiRefreshJob = viewModelScope.launch {
            try {
                val states = ankiManager.refreshDuplicateStates(
                    results,
                    AnkiNoteContext(fullQuery = query, sentence = query)
                )
                if (_uiState.value.results !== results || states.isEmpty()) return@launch
                ankiStates = states
                _uiState.value = _uiState.value.copy(html = buildHtml(results))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // Probe failure leaves buttons UNKNOWN rather than crashing the
                // results page (the add flow re-checks on tap regardless).
                Log.w(TAG, "Anki probe refresh failed", e)
            }
        }
    }

    private suspend fun buildHtml(results: List<LookupResult>): String {
        val theme = _pageTheme.value
        return withContext(Dispatchers.Default) {
            val styles = manager.getStyles()
            val ankiSettings = ankiManager.settings.value
            val states = ankiStates
            val anki = if (ankiSettings.enable) {
                AnkiRenderContext(
                    enabled = true,
                    buttonsForEntry = { entryIndex ->
                        ankiManager.buttonsForEntry(ankiSettings.cardFormats, states[entryIndex])
                    }
                )
            } else {
                null
            }
            ResultPageBuilder.build(
                results,
                styles,
                manager::getTag,
                manager::getDictionaryMeta,
                theme.dark,
                theme.backgroundHex,
                mediaLoader = { dictName, path ->
                    manager.getMediaFile(dictName, path)
                },
                anki = anki,
                audioEnabled = true,
                audioDebug = audioManager.debugEnabled.value,
                audioStates = audioStates,
                scriptsAllowed = manager::isScriptsAllowed
            )
        }
    }

    /**
     * Handles a play-audio tap from the results WebView (wired through
     * `DictionaryWebViewClient.onAudioAction`). Plays the first available
     * pronunciation across the audio-source priority order; failures surface
     * via [audioMessage].
     */
    fun onAudioPlay(
        entryIndex: Int,
        onPatchAudio: (app.mangajisho.audio.AudioButtonRenderer.AudioPlayState) -> Unit
    ) {
        val entry = _uiState.value.results.getOrNull(entryIndex) ?: return
        val expression = entry.term.expression.ifEmpty { entry.matched }
        val reading = entry.term.reading.ifEmpty { expression }
        viewModelScope.launch {
            setAudioState(
                entry, entryIndex,
                app.mangajisho.audio.AudioButtonRenderer.AudioPlayState.LOADING,
                onPatchAudio
            )
            val ok = audioManager.play(expression, reading)
            setAudioState(
                entry, entryIndex,
                if (ok) {
                    app.mangajisho.audio.AudioButtonRenderer.AudioPlayState.IDLE
                } else {
                    app.mangajisho.audio.AudioButtonRenderer.AudioPlayState.ERROR
                },
                onPatchAudio
            )
        }
    }

    /** Updates one entry's audio state and patches its button in place. */
    private fun setAudioState(
        entry: LookupResult,
        entryIndex: Int,
        state: app.mangajisho.audio.AudioButtonRenderer.AudioPlayState,
        onPatchAudio: (app.mangajisho.audio.AudioButtonRenderer.AudioPlayState) -> Unit
    ) {
        if (_uiState.value.results.getOrNull(entryIndex) !== entry) return
        audioStates = audioStates + (entryIndex to state)
        onPatchAudio(state)
    }

    /**
     * Opens the per-source audio debug view for an entry (replaces results).
     * The debug button throbs via [onPatchDebug] while the page resolves over
     * the network; on success the page swaps (patch moot), on failure the
     * button is restored so no spinner sticks.
     */
    fun onAudioDebugOpen(entryIndex: Int, onPatchDebug: (Boolean) -> Unit) {
        val entry = _uiState.value.results.getOrNull(entryIndex) ?: return
        onPatchDebug(true)
        viewModelScope.launch {
            try {
                _uiState.value = _uiState.value.copy(debugHtml = buildAudioDebugHtml(entry, entryIndex))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (_uiState.value.results.getOrNull(entryIndex) === entry) {
                    onPatchDebug(false)
                }
            }
        }
    }

    /** Plays one debug-view recording (failures surface via [audioMessage]). */
    fun onAudioDebugPlay(entryIndex: Int, sourceId: String, urlIndex: Int) {
        val entry = _uiState.value.results.getOrNull(entryIndex) ?: return
        val type = app.mangajisho.audio.AudioSourceType.fromId(sourceId) ?: return
        val expression = entry.term.expression.ifEmpty { entry.matched }
        val reading = entry.term.reading.ifEmpty { expression }
        viewModelScope.launch {
            val infos = audioManager.getAudioInfos(expression, reading, type)
            val info = infos.getOrNull(urlIndex) ?: return@launch
            audioManager.playInfo(info.url, type)
        }
    }

    /** Returns from the audio debug view to the results. */
    fun clearDebug() {
        _uiState.value = _uiState.value.copy(debugHtml = null)
    }

    /**
     * Shows the Anki card that duplicates the tapped entry (wired through
     * `DictionaryWebViewClient.onAnkiDuplicate`). The card page replaces the
     * results in the same WebView; the search field's back arrow returns via
     * [clearDebug]. Stays on the results (with a toast) when there is no
     * duplicate.
     */
    fun onAnkiDuplicate(entryIndex: Int, formatIndex: Int) {
        val entry = _uiState.value.results.getOrNull(entryIndex) ?: return
        val query = _uiState.value.query
        viewModelScope.launch {
            val card = runCatching {
                ankiManager.findDuplicateCard(
                    entry, formatIndex, AnkiNoteContext(fullQuery = query, sentence = query)
                )
            }.getOrNull()
            if (_uiState.value.results.getOrNull(entryIndex) !== entry) return@launch
            if (card == null) {
                ankiManager.reportMessage("No duplicate card found")
                return@launch
            }
            val theme = _pageTheme.value
            val html = withContext(Dispatchers.Default) {
                val anki = ankiManager.settings.value
                DuplicateCardPageBuilder.build(
                    record = card.record,
                    previewFields = if (anki.previewUseDefault) {
                        emptyList()
                    } else {
                        anki.previewFields
                    },
                    media = card.media,
                    dark = theme.dark,
                    backgroundHex = theme.backgroundHex,
                    textHex = theme.textHex,
                    mutedHex = theme.mutedHex
                )
            }
            if (_uiState.value.results.getOrNull(entryIndex) !== entry) return@launch
            _uiState.value = _uiState.value.copy(debugHtml = html)
        }
    }

    private suspend fun buildAudioDebugHtml(
        entry: LookupResult,
        entryIndex: Int
    ): String = withContext(Dispatchers.Default) {
        val expression = entry.term.expression.ifEmpty { entry.matched }
        val reading = entry.term.reading.ifEmpty { expression }
        val theme = _pageTheme.value
        val startMs = android.os.SystemClock.elapsedRealtime()
        val debugSources = audioManager.getDebugSources(expression, reading)
        val resolvedMs = android.os.SystemClock.elapsedRealtime() - startMs
        app.mangajisho.audio.AudioDebugPageBuilder.build(
            expression, reading, entryIndex, debugSources, theme.dark, theme.backgroundHex,
            resolvedMs = resolvedMs
        )
    }

    /**
     * Handles an Anki add-button tap from the results WebView (wired through
     * `DictionaryWebViewClient.onAnkiAction`). When the in-app screenshot
     * prompt is enabled (and the tapped format uses `{screenshot}`), the
     * button flips to a throbber, the audio prefetch starts, and a
     * [screenshotRequest] is emitted for the Screen layer's selection
     * overlay; otherwise the add goes through directly. Buttons are patched
     * in place through our own page scripts (throbber → final icon, no
     * reload, no scroll jump); failures restore the previous state. Feedback
     * surfaces via [ankiMessage]. A successful add proves presence, so the
     * button flips to ADDED immediately instead of waiting for the next probe.
     */
    fun onAnkiAdd(
        entryIndex: Int,
        formatIndex: Int,
        onPatch: (app.mangajisho.anki.AnkiButtonRenderer.Button) -> Unit
    ) {
        val entry = _uiState.value.results.getOrNull(entryIndex) ?: return
        val query = _uiState.value.query
        val formats = ankiManager.settings.value.cardFormats
        val format = formats.getOrNull(formatIndex) ?: return
        val prior = ankiStates[entryIndex]?.firstOrNull { it.formatIndex == formatIndex }
        if (ankiManager.shouldPromptScreenshot(format, inApp = true)) {
            if (_screenshotRequest.value != null) return
            pendingScreenshotPrior = prior
            pendingScreenshotPatch = onPatch
            pendingScreenshotAudio = viewModelScope.async { ankiManager.fetchAnkiAudio(entry, format) }
            _screenshotRequest.value = PendingInAppScreenshot(entryIndex, formatIndex)
            viewModelScope.launch {
                setAnkiCell(entry, entryIndex, app.mangajisho.anki.AnkiButtonRenderer.Button(
                    formatIndex,
                    AnkiButtonState(formatIndex, ButtonMode.LOADING, false, null),
                    format.name,
                    format.icon,
                    addAnyway = null
                ), onPatch)
            }
            return
        }
        viewModelScope.launch {
            setAnkiCell(entry, entryIndex, app.mangajisho.anki.AnkiButtonRenderer.Button(
                formatIndex,
                AnkiButtonState(formatIndex, ButtonMode.LOADING, false, null),
                format.name,
                format.icon,
                addAnyway = null
            ), onPatch)
            if (pendingInAppAdd != null || _sourceRequest.value != null) return@launch
            val audio = viewModelScope.async { ankiManager.fetchAnkiAudio(entry, format) }
            beginInAppSourceOrAdd(
                PendingInAppAdd(
                    entry, entryIndex, formatIndex, query, prior, onPatch, audio, null
                )
            )
        }
    }

    /**
     * Source step of an in-app add (after the screenshot step): prompts for a
     * source when enabled, otherwise adds straight away. Runs on the main
     * thread (ViewModel scope).
     *
     * This host always passes an empty `detectedSource`, which is why it still
     * prompts exactly as the toggle says. Detection needs the *foreground* app's
     * node tree, and getting here means MangaJisho is in the foreground instead
     * — so there is nothing to read. The popup host, which does run over a
     * reader, is where a detected source skips the prompt.
     */
    private fun beginInAppSourceOrAdd(add: PendingInAppAdd) {
        if (ankiManager.shouldPromptSource(inApp = true, detectedSource = "")) {
            pendingInAppAdd = add
            val initial = if (ankiManager.settings.value.sourceRememberLast) {
                ankiManager.lastSource()
            } else {
                ""
            }
            _sourceRequest.value = InAppSourceRequest(initial)
        } else {
            performInAppAdd(add, "")
        }
    }

    /** The source dialog was confirmed: remember + add. */
    fun onSourceSubmitted(value: String) {
        val add = pendingInAppAdd
        _sourceRequest.value = null
        pendingInAppAdd = null
        if (add == null) return
        if (value.isNotBlank()) ankiManager.rememberLastSource(value)
        performInAppAdd(add, value)
    }

    /** The source dialog was cancelled: abort the add and restore the button. */
    fun onSourceCancelled() {
        val add = pendingInAppAdd
        _sourceRequest.value = null
        pendingInAppAdd = null
        if (add == null) return
        add.audio?.cancel()
        val format = ankiManager.settings.value.cardFormats.getOrNull(add.formatIndex) ?: return
        restoreAnkiCell(add.entry, add.entryIndex, add.formatIndex, format, add.prior, add.onPatch)
    }

    /** Creates the card with the (awaited) audio, screenshot and source. */
    private fun performInAppAdd(add: PendingInAppAdd, source: String) {
        viewModelScope.launch {
            val audio = runCatching { add.audio?.await() }.getOrNull()
            val format = ankiManager.settings.value.cardFormats.getOrNull(add.formatIndex)
                ?: return@launch
            val result = ankiManager.addEntry(
                add.entry,
                add.formatIndex,
                AnkiNoteContext(fullQuery = add.query, sentence = add.query).copy(source = source),
                prefetchedAudio = audio,
                screenshot = add.screenshot
            )
            finishAnkiAdd(
                add.entry, add.entryIndex, add.formatIndex, format,
                add.prior, add.onPatch, result
            )
        }
    }

    /**
     * Region captured for a pending screenshot add: encode it per the Anki
     * screenshot settings, await the prefetched audio (only blocks when the
     * download outlasted the selection UI), then create the card with both.
     * A failed encode still creates the card — flagged "(screenshot
     * unavailable)", like a missing recording.
     */
    fun onScreenshotCaptured(bitmap: android.graphics.Bitmap) {
        completePendingScreenshot(bitmap)
    }

    /** Capture failed: create the card without a screenshot (flagged). */
    fun onScreenshotFailed() {
        completePendingScreenshot(null)
    }

    private fun completePendingScreenshot(bitmap: android.graphics.Bitmap?) {
        val pending = _screenshotRequest.value ?: return
        _screenshotRequest.value = null
        val onPatch = pendingScreenshotPatch
        pendingScreenshotPatch = null
        val prior = pendingScreenshotPrior
        pendingScreenshotPrior = null
        val audioDeferred = pendingScreenshotAudio
        pendingScreenshotAudio = null
        val entry = _uiState.value.results.getOrNull(pending.entryIndex) ?: return
        val query = _uiState.value.query
        if (onPatch == null) return
        viewModelScope.launch {
            val screenshot = if (bitmap != null) {
                withContext(Dispatchers.Default) {
                    val screenshotSettings = ankiManager.settings.value
                    encodeScreenshot(
                        bitmap,
                        screenshotSettings.screenshotFormat,
                        screenshotSettings.screenshotQuality
                    )
                }.also { runCatching { bitmap.recycle() } }
            } else {
                null
            }
            beginInAppSourceOrAdd(
                PendingInAppAdd(
                    entry, pending.entryIndex, pending.formatIndex, query,
                    prior, onPatch, audioDeferred, screenshot
                )
            )
        }
    }

    /** Selection cancelled: drop the flow and restore the pre-tap button. */
    fun onScreenshotCancelled() {
        val pending = _screenshotRequest.value ?: return
        _screenshotRequest.value = null
        pendingScreenshotAudio?.cancel()
        pendingScreenshotAudio = null
        val onPatch = pendingScreenshotPatch
        pendingScreenshotPatch = null
        val prior = pendingScreenshotPrior
        pendingScreenshotPrior = null
        val entry = _uiState.value.results.getOrNull(pending.entryIndex) ?: return
        val format = ankiManager.settings.value.cardFormats.getOrNull(pending.formatIndex)
            ?: return
        if (onPatch == null) return
        restoreAnkiCell(entry, pending.entryIndex, pending.formatIndex, format, prior, onPatch)
    }

    /** Shared tail of [onAnkiAdd] and the screenshot flow: flip/patch + toast. */
    private fun finishAnkiAdd(
        entry: LookupResult,
        entryIndex: Int,
        formatIndex: Int,
        format: app.mangajisho.anki.AnkiCardFormat,
        prior: AnkiButtonState?,
        onPatch: (app.mangajisho.anki.AnkiButtonRenderer.Button) -> Unit,
        result: AnkiAddResult
    ) {
        when (result) {
            is AnkiAddResult.Added,
            is AnkiAddResult.AddedDuplicate,
            is AnkiAddResult.Overwritten,
            AnkiAddResult.DuplicatePrevented -> {
                val current = _uiState.value
                if (current.results.getOrNull(entryIndex) !== entry) return
                val (mode, anyway) = AnkiDuplicateChecker.presentModes(
                    ankiManager.settings.value.duplicateBehavior
                )
                putAnkiButton(entryIndex, app.mangajisho.anki.AnkiButtonRenderer.Button(
                    formatIndex,
                    AnkiButtonState(formatIndex, mode, false, anyway),
                    format.name,
                    format.icon,
                    addAnyway = anyway
                ), onPatch)
            }
            is AnkiAddResult.Error -> {
                // Restore the pre-tap state (or an UNKNOWN button when the
                // probe never produced a cell).
                restoreAnkiCell(entry, entryIndex, formatIndex, format, prior, onPatch)
            }
        }
    }

    /** Restores one button to its pre-tap state (cancel/failure path). */
    private fun restoreAnkiCell(
        entry: LookupResult,
        entryIndex: Int,
        formatIndex: Int,
        format: app.mangajisho.anki.AnkiCardFormat,
        prior: AnkiButtonState?,
        onPatch: (app.mangajisho.anki.AnkiButtonRenderer.Button) -> Unit
    ) {
        val restored = if (prior != null) {
            app.mangajisho.anki.AnkiButtonRenderer.Button(
                formatIndex, prior, format.name, format.icon,
                addAnyway = prior.addAnyway
            )
        } else {
            app.mangajisho.anki.AnkiButtonRenderer.Button(
                formatIndex,
                AnkiButtonState(formatIndex, ButtonMode.UNKNOWN, false, null),
                format.name,
                format.icon,
                addAnyway = null
            )
        }
        viewModelScope.launch {
            setAnkiCell(entry, entryIndex, restored, onPatch)
        }
    }

    /** Puts one button cell (state map) and patches it in place. */
    private fun putAnkiButton(
        entryIndex: Int,
        button: app.mangajisho.anki.AnkiButtonRenderer.Button,
        onPatch: (app.mangajisho.anki.AnkiButtonRenderer.Button) -> Unit
    ) {
        val cells = ankiStates[entryIndex].orEmpty().toMutableList()
        val cell = AnkiButtonState(button.formatIndex, button.state.mode, false, button.state.addAnyway)
        val at = cells.indexOfFirst { it.formatIndex == button.formatIndex }
        if (at >= 0) cells[at] = cell else cells.add(cell)
        ankiStates = ankiStates + (entryIndex to cells)
        onPatch(button)
    }

    /** Sets one button cell and patches it in place (identity-guarded). */
    private suspend fun setAnkiCell(
        entry: LookupResult,
        entryIndex: Int,
        button: app.mangajisho.anki.AnkiButtonRenderer.Button,
        onPatch: (app.mangajisho.anki.AnkiButtonRenderer.Button) -> Unit
    ) {
        if (_uiState.value.results.getOrNull(entryIndex) !== entry) return
        putAnkiButton(entryIndex, button, onPatch)
    }

    companion object {
        private const val MAX_HISTORY = 50
        private const val TAG = "SearchViewModel"
    }
}

/** In-flight in-app screenshot add: the tapped entry/format being added. */
data class PendingInAppScreenshot(
    val entryIndex: Int,
    val formatIndex: Int
)

/** In-app add waiting on the (optional) source prompt / card creation. */
data class PendingInAppAdd(
    val entry: LookupResult,
    val entryIndex: Int,
    val formatIndex: Int,
    val query: String,
    val prior: AnkiButtonState?,
    val onPatch: (app.mangajisho.anki.AnkiButtonRenderer.Button) -> Unit,
    val audio: Deferred<AudioManager.AnkiAudio?>?,
    val screenshot: app.mangajisho.anki.ScreenshotUpload?
)

/** Source prompt request for the in-app add flow. */
data class InAppSourceRequest(val initial: String)
