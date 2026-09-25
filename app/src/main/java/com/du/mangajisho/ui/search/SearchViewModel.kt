package com.du.mangajisho.ui.search

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.du.mangajisho.MangaJishoApp
import com.du.mangajisho.anki.AnkiManager
import com.du.mangajisho.anki.AnkiNoteContext
import com.du.mangajisho.anki.AnkiRenderContext
import com.du.mangajisho.dictionary.DictionaryImportProgress
import com.du.mangajisho.dictionary.DictionaryManager
import com.du.mangajisho.dictionary.ImportedDictionary
import com.du.mangajisho.dictionary.ResultPageBuilder
import de.manhhao.hoshi.LookupResult
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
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
    val canGoBack: Boolean = false
)

class SearchViewModel(
    private val context: Context
) : ViewModel() {

    private val manager: DictionaryManager = (context.applicationContext as MangaJishoApp).dictionaryManager

    private val ankiManager: AnkiManager = (context.applicationContext as MangaJishoApp).ankiManager

    /** Latest Anki add feedback (toast text); null when nothing to show. */
    val ankiMessage = ankiManager.lastResult

    fun clearAnkiMessage() = ankiManager.clearResult()

    private val _uiState = MutableStateFlow(SearchUiState())
    val uiState: StateFlow<SearchUiState> = _uiState.asStateFlow()

    // Matches the app theme's background so the dictionary page blends in with
    // the rest of the UI instead of flashing a different color on load.
    private var backgroundColor: String = "#141218"

    private var searchJob: Job? = null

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
            // Re-render results when Anki enable/formats change (e.g. the user
            // turns Anki on in Settings while results are showing), so the add
            // buttons appear without needing a fresh search.
            ankiManager.settings
                .map { it.enable to it.cardFormats }
                .distinctUntilChanged()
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
                val zipDir = File(context.applicationContext.getExternalFilesDir(null), "dictionaries")
                val dicts = manager.importFromZipDir(zipDir)
                _uiState.value = _uiState.value.copy(
                    loadingDictionaries = false,
                    dictionaries = dicts
                )
                search(_uiState.value.query)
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

    fun setBackgroundColor(color: String) {
        if (backgroundColor == color) return
        backgroundColor = color
        val state = _uiState.value
        if (state.query.isNotBlank() && state.results.isNotEmpty()) {
            viewModelScope.launch {
                _uiState.value = _uiState.value.copy(html = buildHtml(state.results))
            }
        }
    }

    private fun search(query: String) {
        searchJob?.cancel()
        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            _uiState.value = _uiState.value.copy(searching = false, results = emptyList(), html = null)
            return
        }
        searchJob = viewModelScope.launch {
            _uiState.value = _uiState.value.copy(searching = true)
            val results = manager.lookup(trimmed)
            val html = buildHtml(results)
            _uiState.value = _uiState.value.copy(
                searching = false,
                results = results,
                html = html
            )
        }
    }

    private suspend fun buildHtml(results: List<LookupResult>): String {
        val darkMode = (context.resources.configuration.uiMode and
            android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
        return withContext(Dispatchers.Default) {
            val styles = manager.getStyles()
            val ankiSettings = ankiManager.settings.value
            val anki = if (ankiSettings.enable) {
                AnkiRenderContext(
                    enabled = true,
                    buttonsForEntry = { ankiManager.buttonsForEntry(ankiSettings.cardFormats) }
                )
            } else {
                null
            }
            ResultPageBuilder.build(
                results,
                styles,
                manager::getTag,
                manager::getDictionaryMeta,
                darkMode,
                backgroundColor,
                mediaLoader = { dictName, path ->
                    manager.getMediaFile(dictName, path)
                },
                anki = anki
            )
        }
    }

    /**
     * Handles an Anki add-button tap from the results WebView (wired through
     * `DictionaryWebViewClient.onAnkiAction`). Feedback surfaces via
     * [ankiMessage]; buttons stay as-is (duplicate pre-checks are Phase 2).
     */
    fun onAnkiAdd(entryIndex: Int, formatIndex: Int) {
        val entry = _uiState.value.results.getOrNull(entryIndex) ?: return
        val query = _uiState.value.query
        viewModelScope.launch {
            ankiManager.addEntry(
                entry,
                formatIndex,
                AnkiNoteContext(fullQuery = query, sentence = query)
            )
        }
    }

    companion object {
        private const val MAX_HISTORY = 50
    }

    override fun onCleared() {
        super.onCleared()
    }
}