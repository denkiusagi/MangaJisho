package com.du.mangajisho.ui.settings

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.du.mangajisho.MangaJishoApp
import com.du.mangajisho.dictionary.DictionaryManager
import com.du.mangajisho.dictionary.ImportedDictionary
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class DictionarySettingsUiState(
    val loading: Boolean = false,
    val importing: Boolean = false,
    val error: String? = null,
    val dictionaries: List<ImportedDictionary> = emptyList()
)

class SettingsViewModel(
    private val context: Context
) : ViewModel() {

    private val manager: DictionaryManager = (context.applicationContext as MangaJishoApp).dictionaryManager

    private val _uiState = MutableStateFlow(DictionarySettingsUiState())
    val uiState: StateFlow<DictionarySettingsUiState> = _uiState.asStateFlow()

    init {
        refresh()
    }

    fun refresh() {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(loading = true, error = null)
            try {
                val zipDir = zipDir()
                val dicts = manager.importFromZipDir(zipDir)
                _uiState.value = _uiState.value.copy(
                    loading = false,
                    dictionaries = dicts
                )
            } catch (e: Throwable) {
                _uiState.value = _uiState.value.copy(
                    loading = false,
                    error = e.message
                )
            }
        }
    }

    /** Copies the picked zip into the dictionaries dir and imports it. */
    fun importZip(uri: Uri) {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(importing = true, error = null)
            try {
                val fileName = queryDisplayName(uri) ?: "dictionary.zip"
                val safeName = fileName.ifBlank { "dictionary.zip" }
                val dir = zipDir().apply { mkdirs() }
                val dest = File(dir, safeName)
                withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        dest.outputStream().use { output -> input.copyTo(output) }
                    } ?: error("Could not read the selected file")
                }
                refresh()
            } catch (e: Throwable) {
                _uiState.value = _uiState.value.copy(
                    importing = false,
                    error = e.message
                )
            }
        }
    }

    fun setEnabled(storagePath: String, enabled: Boolean) {
        viewModelScope.launch {
            manager.setEnabled(storagePath, enabled)
            _uiState.value = _uiState.value.copy(dictionaries = manager.dictionaries.value)
        }
    }

    fun moveUp(storagePath: String) {
        viewModelScope.launch {
            manager.moveUp(storagePath)
            _uiState.value = _uiState.value.copy(dictionaries = manager.dictionaries.value)
        }
    }

    fun moveDown(storagePath: String) {
        viewModelScope.launch {
            manager.moveDown(storagePath)
            _uiState.value = _uiState.value.copy(dictionaries = manager.dictionaries.value)
        }
    }

    private fun zipDir(): File =
        File(context.applicationContext.getExternalFilesDir(null), "dictionaries")

    private fun queryDisplayName(uri: Uri): String? {
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (index >= 0) cursor.getString(index) else null
                    } else {
                        null
                    }
                }
        }.getOrNull()
    }

    override fun onCleared() {
        super.onCleared()
    }
}

class SettingsViewModelFactory(private val context: Context) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        return SettingsViewModel(context) as T
    }
}