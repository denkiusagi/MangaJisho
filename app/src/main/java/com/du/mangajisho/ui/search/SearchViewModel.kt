package com.du.mangajisho.ui.search

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.du.mangajisho.MangaJishoApp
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
    val importProgress: DictionaryImportProgress? = null
)

class SearchViewModel(
    private val context: Context
) : ViewModel() {

    private val manager: DictionaryManager = (context.applicationContext as MangaJishoApp).dictionaryManager

    private val _uiState = MutableStateFlow(SearchUiState())
    val uiState: StateFlow<SearchUiState> = _uiState.asStateFlow()

    // Matches the app theme's background so the dictionary page blends in with
    // the rest of the UI instead of flashing a different color on load.
    private var backgroundColor: String = "#141218"

    private var searchJob: Job? = null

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
        _uiState.value = _uiState.value.copy(query = query)
        search(query)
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
            ResultPageBuilder.build(
                results,
                styles,
                manager::getTag,
                manager::getDictionaryMeta,
                darkMode,
                backgroundColor
            ) { dictName, path ->
                manager.getMediaFile(dictName, path)
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
    }
}