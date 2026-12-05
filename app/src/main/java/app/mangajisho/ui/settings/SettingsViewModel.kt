package app.mangajisho.ui.settings

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import app.mangajisho.dictionary.DictionaryArchiveLimits
import app.mangajisho.net.BoundedStreams
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import app.mangajisho.MangaJishoApp
import app.mangajisho.dictionary.DictionaryCatalogue
import app.mangajisho.dictionary.DictionaryDownloadProgress
import app.mangajisho.dictionary.DictionaryDownloader
import app.mangajisho.dictionary.DictionaryImportFailure
import app.mangajisho.dictionary.DictionaryImportProgress
import app.mangajisho.dictionary.DictionaryManager
import app.mangajisho.dictionary.ImportedDictionary
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import kotlinx.coroutines.CancellationException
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
    val scriptsAllowed: Set<String> = emptySet(),
    val externalResourcesAllowed: Boolean = false
)

class SettingsViewModel(
    private val context: Context
) : ViewModel() {

    private val manager: DictionaryManager = (context.applicationContext as MangaJishoApp).dictionaryManager

    private val _uiState = MutableStateFlow(
        DictionarySettingsUiState(
            externalResourcesAllowed = manager.externalResourcesAllowed.value
        )
    )
    val uiState: StateFlow<DictionarySettingsUiState> = _uiState.asStateFlow()

    init {
        refresh()
        viewModelScope.launch {
            manager.scriptsAllowed.collect { scripts ->
                _uiState.value = _uiState.value.copy(scriptsAllowed = scripts)
            }
        }
        viewModelScope.launch {
            manager.externalResourcesAllowed.collect { allowed ->
                _uiState.value = _uiState.value.copy(externalResourcesAllowed = allowed)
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
                    // DISPLAY_NAME is provider-controlled text, not validated:
                    // strip any path components, force a .zip extension and
                    // never let a duplicate name overwrite an existing import.
                    val safeName = safeZipFileName(queryDisplayName(uri) ?: "dictionary.zip")
                    val dest = uniqueDestination(dir, safeName)
                    val part = File(dir, dest.name + ".part")
                    withContext(Dispatchers.IO) {
                        try {
                            val declaredSize = querySize(uri) ?: -1L
                            if (declaredSize > DictionaryArchiveLimits.MAX_COMPRESSED_BYTES) {
                                throw IOException(
                                    "Dictionary ZIP exceeds the " +
                                        "${BoundedStreams.formatBytes(DictionaryArchiveLimits.MAX_COMPRESSED_BYTES)} limit"
                                )
                            }
                            context.contentResolver.openInputStream(uri)?.use { input ->
                                FileOutputStream(part).use { output ->
                                    try {
                                        BoundedStreams.copy(
                                            input,
                                            output,
                                            DictionaryArchiveLimits.MAX_COMPRESSED_BYTES,
                                            declaredSize
                                        )
                                    } catch (e: BoundedStreams.SizeLimitExceededException) {
                                        throw IOException(
                                            "Dictionary ZIP exceeds the " +
                                                "${BoundedStreams.formatBytes(DictionaryArchiveLimits.MAX_COMPRESSED_BYTES)} limit",
                                            e
                                        )
                                    }
                                    output.fd.sync()
                                }
                            } ?: error("Could not read the selected file")
                            if (!part.renameTo(dest)) throw IOException("Could not save the selected dictionary")
                        } finally {
                            if (part.exists()) part.delete()
                        }
                    }
                    dest
                }
                val dicts = manager.importZipFiles(dir, dests)
                _uiState.value = _uiState.value.copy(
                    importing = false,
                    dictionaries = dicts
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _uiState.value = _uiState.value.copy(
                    importing = false,
                    error = e.message ?: e.toString()
                )
            }
        }
    }

    /**
     * Only a bare file name is accepted as copy destination: the DISPLAY_NAME a
     * content provider reports is displayed text, not a path, so any separator
     * it carries must not turn into a directory escape. A missing extension is
     * tolerated (some providers report zips without one).
     */
    private fun safeZipFileName(displayName: String): String {
        val bare = displayName.substringAfterLast('/').substringAfterLast('\\')
            .replace(Regex("[\\\\/:*?\"<>|]"), "_").trim()
        val named = bare.ifBlank { "dictionary.zip" }
        return named.substringBeforeLast('.').ifBlank { "dictionary" } + ".zip"
    }

    /** First free `<stem>(n).zip` inside [dir] so a re-picked file is a new import. */
    private fun uniqueDestination(dir: File, fileName: String): File {
        val stem = fileName.substringBeforeLast('.').ifBlank { "dictionary" }
        var dest = File(dir, "$stem.zip")
        var n = 2
        while (dest.exists()) {
            dest = File(dir, "$stem($n).zip")
            n++
        }
        return dest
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
            try {
                manager.setEnabled(storagePath, enabled)
                _uiState.value = _uiState.value.copy(dictionaries = manager.dictionaries.value)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _uiState.value = _uiState.value.copy(error = e.message ?: e.toString())
            }
        }
    }

    /**
     * Trusts/untrusts a dictionary's scripts (kept verbatim instead of
     * sanitized on the next render). Default off; only enable for
     * dictionaries you trust.
     */
    fun setScriptsAllowed(title: String, allowed: Boolean) {
        runCatching { manager.setScriptsAllowed(title, allowed) }
    }

    fun setExternalResourcesAllowed(allowed: Boolean) {
        manager.setExternalResourcesAllowed(allowed)
    }

    /** Drag-reorder: single atomic move + rebuild per gesture. */
    fun moveDictionary(fromIndex: Int, toIndex: Int) {
        viewModelScope.launch {
            try {
                manager.move(fromIndex, toIndex)
                _uiState.value = _uiState.value.copy(dictionaries = manager.dictionaries.value)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _uiState.value = _uiState.value.copy(error = e.message ?: e.toString())
            }
        }
    }

    fun removeDictionary(storagePath: String) {
        viewModelScope.launch {
            try {
                manager.removeDictionary(zipDir(), storagePath)
                _uiState.value = _uiState.value.copy(dictionaries = manager.dictionaries.value)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _uiState.value = _uiState.value.copy(error = e.message ?: e.toString())
            }
        }
    }

    /** List-view-only rename (display name, storage untouched). */
    fun renameDictionary(storagePath: String, newName: String) {
        viewModelScope.launch {
            try {
                manager.rename(storagePath, newName)
                _uiState.value = _uiState.value.copy(dictionaries = manager.dictionaries.value)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _uiState.value = _uiState.value.copy(error = e.message ?: e.toString())
            }
        }
    }

    private fun zipDir(): File =
        File(
            context.applicationContext.getExternalFilesDir(null)
                ?: context.applicationContext.filesDir,
            "dictionaries"
        )

    private fun queryDisplayName(uri: Uri): String? = runCatching {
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

    private fun querySize(uri: Uri): Long? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)
            ?.use { cursor ->
                if (!cursor.moveToFirst()) return@use null
                val index = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (index < 0 || cursor.isNull(index)) null else cursor.getLong(index).takeIf { it >= 0L }
            }
    }.getOrNull()
}

class SettingsViewModelFactory(private val context: Context) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        return SettingsViewModel(context) as T
    }
}
