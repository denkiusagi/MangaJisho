package com.du.mangajisho.ui.settings

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.du.mangajisho.MangaJishoApp
import com.du.mangajisho.dictionary.DictionaryCatalogue
import com.du.mangajisho.dictionary.DictionaryDownloadProgress
import com.du.mangajisho.dictionary.DictionaryDownloader
import com.du.mangajisho.dictionary.DictionaryImportFailure
import com.du.mangajisho.dictionary.DictionaryImportProgress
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
    val importProgress: DictionaryImportProgress? = null,
    val downloading: Boolean = false,
    val downloadProgress: DictionaryDownloadProgress? = null,
    val error: String? = null,
    val dictionaries: List<ImportedDictionary> = emptyList(),
    val importFailures: List<DictionaryImportFailure> = emptyList(),
    /** Dictionary titles trusted to run scripts (default empty = strip all). */
    val scriptsAllowed: Set<String> = emptySet()
)

class SettingsViewModel(
    private val context: Context
) : ViewModel() {

    private val manager: DictionaryManager = (context.applicationContext as MangaJishoApp).dictionaryManager

    private val _uiState = MutableStateFlow(DictionarySettingsUiState())
    val uiState: StateFlow<DictionarySettingsUiState> = _uiState.asStateFlow()

    init {
        refresh()
        viewModelScope.launch {
            manager.scriptsAllowed.collect { scripts ->
                _uiState.value = _uiState.value.copy(scriptsAllowed = scripts)
            }
        }
        viewModelScope.launch {
            manager.importProgress.collect { progress ->
                _uiState.value = _uiState.value.copy(importProgress = progress)
            }
        }
        viewModelScope.launch {
            manager.downloadProgress.collect { progress ->
                _uiState.value = _uiState.value.copy(downloadProgress = progress)
            }
        }
        viewModelScope.launch {
            manager.importFailures.collect { failures ->
                _uiState.value = _uiState.value.copy(importFailures = failures)
            }
        }
    }

    fun refresh() {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(loading = true, error = null)
            try {
                val dicts = manager.importFromZipDir(zipDir())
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

    /** Copies the picked zips into the dictionaries dir and imports them. */
    fun importZip(uris: List<Uri>) {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(importing = true, error = null)
            try {
                val dir = zipDir().apply { mkdirs() }
                val dests = uris.map { uri ->
                    val fileName = queryDisplayName(uri) ?: "dictionary.zip"
                    val safeName = fileName.ifBlank { "dictionary.zip" }
                    val dest = File(dir, safeName)
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openInputStream(uri)?.use { input ->
                            dest.outputStream().use { output -> input.copyTo(output) }
                        } ?: error("Could not read the selected file")
                    }
                    dest
                }
                val dicts = manager.importZipFiles(dir, dests)
                _uiState.value = _uiState.value.copy(
                    importing = false,
                    dictionaries = dicts
                )
            } catch (e: Throwable) {
                _uiState.value = _uiState.value.copy(
                    importing = false,
                    error = e.message
                )
            }
        }
    }

    /**
     * Downloads the recommended dictionaries with the given catalogue [ids]
     * into the zip directory, then imports them. Progress is reported through
     * [DictionarySettingsUiState.downloadProgress] (fetch) and
     * [DictionarySettingsUiState.importProgress] (import).
     */
    fun downloadRecommended(ids: Set<String>) {
        val specs = DictionaryCatalogue.recommended.filter { it.id in ids }
        if (specs.isEmpty()) return
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(downloading = true, error = null)
            try {
                val dicts = manager.downloadRecommended(zipDir().apply { mkdirs() }, specs)
                _uiState.value = _uiState.value.copy(downloading = false, dictionaries = dicts)
            } catch (e: Throwable) {
                _uiState.value = _uiState.value.copy(
                    downloading = false,
                    error = DictionaryDownloader.userMessage(e)
                )
            }
        }
    }

    /** Dismisses a reported import failure for [fileName]. */
    fun dismissImportFailure(fileName: String) {
        manager.dismissImportFailure(fileName)
    }

    fun setEnabled(storagePath: String, enabled: Boolean) {
        viewModelScope.launch {
            manager.setEnabled(storagePath, enabled)
            _uiState.value = _uiState.value.copy(dictionaries = manager.dictionaries.value)
        }
    }

    /**
     * Trusts/untrusts a dictionary's scripts (kept verbatim instead of
     * sanitized on the next render). Default off; only enable for
     * dictionaries you trust.
     */
    fun setScriptsAllowed(title: String, allowed: Boolean) {
        manager.setScriptsAllowed(title, allowed)
    }

    /** Drag-reorder: single atomic move + rebuild per gesture. */
    fun moveDictionary(fromIndex: Int, toIndex: Int) {
        viewModelScope.launch {
            manager.move(fromIndex, toIndex)
            _uiState.value = _uiState.value.copy(dictionaries = manager.dictionaries.value)
        }
    }

    fun removeDictionary(storagePath: String) {
        viewModelScope.launch {
            manager.removeDictionary(zipDir(), storagePath)
            _uiState.value = _uiState.value.copy(dictionaries = manager.dictionaries.value)
        }
    }

    /** List-view-only rename (display name, storage untouched). */
    fun renameDictionary(storagePath: String, newName: String) {
        viewModelScope.launch {
            manager.rename(storagePath, newName)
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