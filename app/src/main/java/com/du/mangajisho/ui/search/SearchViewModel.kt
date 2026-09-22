package com.du.mangajisho.ui.search

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.du.mangajisho.MangaJishoApp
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
    val error: String? = null
)

class SearchViewModel(
    private val context: Context
) : ViewModel() {

    private val manager: DictionaryManager = (context.applicationContext as MangaJishoApp).dictionaryManager

    private val _uiState = MutableStateFlow(SearchUiState())
    val uiState: StateFlow<SearchUiState> = _uiState.asStateFlow()

    private var searchJob: Job? = null

    init {
        loadDictionaries()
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
            val darkMode = (context.resources.configuration.uiMode and
                android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
                android.content.res.Configuration.UI_MODE_NIGHT_YES
            val html = withContext(Dispatchers.Default) {
                val styles = manager.getStyles()
                ResultPageBuilder.build(results, styles, darkMode) { dictName, path ->
                    manager.getMediaFile(dictName, path)
                }
            }
            _uiState.value = _uiState.value.copy(
                searching = false,
                results = results,
                html = html
            )
        }
    }

    override fun onCleared() {
        super.onCleared()
    }
}