package app.mangajisho.ui.settings

import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Book
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DocumentScanner
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PictureInPicture
import androidx.compose.material.icons.filled.School
import androidx.compose.material.icons.filled.AutoStories
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import app.mangajisho.MangaJishoApp
import app.mangajisho.ocr.FuriganaBrackets
import app.mangajisho.ocr.ModelBadgeTone
import app.mangajisho.ocr.ModelBadges
import app.mangajisho.ocr.ModelRole
import app.mangajisho.ocr.OcrEngineManager
import app.mangajisho.ocr.models.ModelCatalogue
import app.mangajisho.ocr.models.ModelPack
import app.mangajisho.ocr.models.ModelRepository
import app.mangajisho.ocr.models.ModelStatus
import app.mangajisho.ocr.models.guardModelDownload
import app.mangajisho.audio.AudioSourceState
import app.mangajisho.dictionary.DictionaryCatalogue
import app.mangajisho.dictionary.DictionaryImportFailure
import app.mangajisho.dictionary.DictionaryKind
import app.mangajisho.dictionary.ImportedDictionary
import app.mangajisho.overlay.AppToast
import app.mangajisho.overlay.SideTabAccessibilityService
import app.mangajisho.source.MangaSourceInfo
import app.mangajisho.overlay.SideTabView
import app.mangajisho.ui.AnimatedScreenContent
import app.mangajisho.ui.ScreenHeader
import app.mangajisho.ui.settings.widgets.BasePreferenceRow
import app.mangajisho.ui.settings.widgets.CompactAlertDialog
import app.mangajisho.ui.settings.widgets.InfoPreferenceRow
import app.mangajisho.ui.settings.widgets.ModelTag
import app.mangajisho.ui.settings.widgets.ModelTags
import app.mangajisho.ui.settings.widgets.NavigationPreferenceRow
import app.mangajisho.ui.settings.widgets.PreferenceActionRow
import app.mangajisho.ui.settings.widgets.PreferenceContentRow
import app.mangajisho.ui.settings.widgets.PreferenceGroupHeader
import app.mangajisho.ui.settings.widgets.PreferenceGroupSpacer
import app.mangajisho.ui.settings.widgets.PreferenceTokens
import app.mangajisho.ui.settings.widgets.RadioPreferenceRow
import app.mangajisho.ui.settings.widgets.SwitchPreferenceRow
import app.mangajisho.ui.settings.widgets.TagStyle
import app.mangajisho.ui.settings.widgets.secondaryItemAlpha
import app.mangajisho.ui.theme.MaterialSymbol
import app.mangajisho.ui.theme.MaterialSymbols
import kotlin.math.roundToInt

private enum class SettingsCategory(
    val title: String,
    val subtitle: String,
    val icon: ImageVector
) {
    APPEARANCE(
        "Appearance",
        "Theme mode, colours and dark theme",
        Icons.Filled.Palette
    ),
    DICTIONARIES(
        "Dictionaries",
        "Import Yomitan dictionaries and set their priority",
        Icons.Filled.Book
    ),
    POPUP(
        "Popup dictionary",
        "How OCR results are shown",
        Icons.Filled.PictureInPicture
    ),
    OCR(
        "OCR",
        "On-device manga text recognition",
        Icons.Filled.DocumentScanner
    ),
    OVERLAY(
        "OCR overlay",
        "Side tab handle and screen selection",
        Icons.Filled.Layers
    ),
    CAMERA(
        "Camera OCR",
        "Photo reading and block display",
        Icons.Filled.PhotoCamera
    ),
    ANKI(
        "Anki",
        "Send words to Anki as flashcards",
        Icons.Filled.School
    ),    AUDIO(
        "Audio",
        "Pronunciation audio sources and their priority",
        Icons.Filled.VolumeUp
    ),
    INTEGRATIONS(
        "Integrations",
        "Read the manga and chapter from reader apps",
        Icons.Filled.Extension
    ),
    ABOUT(
        "About",
        "App version and open-source licenses",
        Icons.Filled.Info
    ),
    // Debug-only: hidden from the list in non-debuggable builds.
    DEBUG(
        "Debug",
        "Window inspector and diagnostics",
        Icons.Filled.BugReport
    )
}

private const val TAB_SIZE_MIN_DP = 36f
private const val TAB_SIZE_MAX_DP = 64f

/** [SettingsCategory] name for the Settings → Dictionaries deep link. */
const val SETTINGS_DICTIONARIES_CATEGORY = "DICTIONARIES"

/** Audio-timeout slider bounds, mirroring [AudioManager] limits. */
private const val TIMEOUT_MIN_SEC =
    app.mangajisho.audio.AudioManager.MIN_TIMEOUT_MS / 1000f
private const val TIMEOUT_MAX_SEC =
    app.mangajisho.audio.AudioManager.MAX_TIMEOUT_MS / 1000f

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    modifier: Modifier = Modifier,
    // One-shot deep link from another tab (e.g. the Search empty state):
    // a [SettingsCategory] name opened on arrival, then consumed so later
    // visits to this tab behave normally.
    pendingCategory: String? = null,
    onPendingCategoryConsumed: () -> Unit = {},
    viewModel: SettingsViewModel = viewModel(factory = SettingsViewModelFactory(LocalContext.current.applicationContext))
) {
    // Stored as a name string: rememberSaveable has no built-in saver for enums.
    var openCategory by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(pendingCategory) {
        if (pendingCategory != null) {
            openCategory = pendingCategory
            onPendingCategoryConsumed()
        }
    }
    // Debug-only category: only reachable in debuggable builds.
    val context = LocalContext.current
    val debuggable = remember {
        SideTabAccessibilityService.isDebuggable(context.applicationContext)
    }
    // System back inside a sub-screen returns to the Settings root instead
    // of leaving the app.
    BackHandler(enabled = openCategory != null) {
        openCategory = null
    }
    val category = openCategory?.let { name ->
        runCatching { SettingsCategory.valueOf(name) }.getOrNull()
    }
    val goBack = { openCategory = null }

    AnimatedScreenContent(
        targetState = category,
        forward = category != null,
        contentKey = { it?.name ?: "root" }
    ) { current ->
        when (current) {
            null -> SettingsRoot(
                modifier = modifier,
                onOpen = { openCategory = it.name }
            )
            SettingsCategory.APPEARANCE -> AppearanceSettingsScreen(onBack = goBack)
            SettingsCategory.DICTIONARIES -> DictionariesScreen(
                viewModel = viewModel,
                onBack = goBack
            )
            SettingsCategory.POPUP -> PopupDictionaryScreen(onBack = goBack)
            SettingsCategory.OCR -> OcrSettingsScreen(onBack = goBack)
            SettingsCategory.OVERLAY -> OverlaySettingsScreen(onBack = goBack)
            SettingsCategory.CAMERA -> CameraOcrSettingsScreen(onBack = goBack)
            SettingsCategory.ANKI -> AnkiSettingsScreen(onBack = goBack)
            SettingsCategory.AUDIO -> AudioSourcesScreen(onBack = goBack)
            SettingsCategory.INTEGRATIONS -> IntegrationsScreen(onBack = goBack)
            SettingsCategory.ABOUT -> AboutSettingsScreen(onBack = goBack)
            // Unreachable in release builds (no entry shown); fall back to root.
            SettingsCategory.DEBUG -> if (debuggable) {
                DebugSettingsScreen(onBack = goBack)
            } else {
                SettingsRoot(
                    modifier = modifier,
                    onOpen = { openCategory = it.name }
                )
            }
        }
    }
}

@Composable
private fun SettingsRoot(
    modifier: Modifier = Modifier,
    onOpen: (SettingsCategory) -> Unit
) {
    // Debug-only: the Debug entry only exists in debuggable builds, so the
    // release list is exactly what it was before.
    val context = LocalContext.current
    val visible = remember {
        val debuggable = SideTabAccessibilityService.isDebuggable(context.applicationContext)
        SettingsCategory.entries.filter { it != SettingsCategory.DEBUG || debuggable }
    }
    Scaffold(
        modifier = modifier.fillMaxSize()
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(
                    top = innerPadding.calculateTopPadding(),
                    bottom = innerPadding.calculateBottomPadding()
                )
                .verticalScroll(rememberScrollState())
        ) {
            ScreenHeader(title = "Settings")
            Column(modifier = Modifier.padding(vertical = 4.dp)) {
                visible.forEach { category ->
                    NavigationPreferenceRow(
                        icon = category.icon,
                        title = category.title,
                        subtitle = category.subtitle,
                        onClick = { onOpen(category) }
                    )
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
internal fun SettingsScaffold(
    title: String,
    onBack: () -> Unit,
    floatingActionButton: @Composable () -> Unit = {},
    actions: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit = {},
    content: @Composable () -> Unit
) {
    Scaffold(floatingActionButton = floatingActionButton) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(
                    top = innerPadding.calculateTopPadding(),
                    bottom = innerPadding.calculateBottomPadding()
                )
        ) {
            ScreenHeader(title = title, onBack = onBack, actions = actions)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) {
                content()
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Dictionaries
// ---------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DictionariesScreen(
    viewModel: SettingsViewModel,
    onBack: () -> Unit
) {
    val state by viewModel.uiState.collectAsState()
    var pendingDelete by remember { mutableStateOf<ImportedDictionary?>(null) }
    var pendingScripts by remember { mutableStateOf<ImportedDictionary?>(null) }
    var pendingRename by remember { mutableStateOf<ImportedDictionary?>(null) }
    var showDownloadDialog by remember { mutableStateOf(false) }

    val openZip = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) viewModel.importZip(uris)
    }

    // Long-press drag conflicts with list scrolling: freeze scrolling while an
    // item is picked up. The picked item's path is also hoisted so the list
    // can suppress its placement animation (its position is finger-driven;
    // animating it as well makes it visibly teleport on every swap).
    var draggedPath by remember { mutableStateOf<String?>(null) }
    val dragging = draggedPath != null

    // Optimistic order kept after a drop until the manager's async move
    // round-trips back. Clearing draggedPath immediately used to resync
    // localOrder to the still-stale props on the very next frame (snap back),
    // then jump forward again when the move landed — the bottom-to-top
    // teleport. While settling, the local (user-intended) order wins over
    // stale prop orders.
    var settlingPaths by remember { mutableStateOf<List<String>?>(null) }

    // Single unified list: disabled dictionaries sit at the bottom of the
    // same priority list (the manager sinks them there on disable), not in a
    // separate section.
    // Working order for drag-sort. Swaps during a drag apply here
    // synchronously (same frame, no async round-trip), so the dragged row
    // never desyncs from the finger; resynced from props whenever idle. A
    // single manager move is dispatched on drop.
    val localOrder = remember { mutableStateListOf<ImportedDictionary>() }
    if (draggedPath == null) {
        val propList = state.dictionaries
        val propPaths = propList.map { it.storagePath }
        val settling = settlingPaths
        if (settling != null) {
            if (propPaths == settling || propPaths.toSet() != settling.toSet()) {
                // Manager caught up (same order), or membership changed
                // (add/remove) — accept props.
                localOrder.clear()
                localOrder.addAll(propList)
                settlingPaths = null
            } else {
                // Same membership but order still stale (our move in flight):
                // keep the optimistic order, unless an enable toggle landed
                // meanwhile (enabled flags differ) — then the toggle is newer
                // user intent and wins.
                val localByPath = localOrder.associateBy { it.storagePath }
                val toggleChanged = propList.any { p ->
                    localByPath[p.storagePath]?.enabled != p.enabled
                }
                if (toggleChanged || localOrder.map { it.storagePath }.toSet() != propPaths.toSet()) {
                    localOrder.clear()
                    localOrder.addAll(propList)
                    settlingPaths = null
                }
            }
        } else if (localOrder != propList) {
            localOrder.clear()
            localOrder.addAll(propList)
        }
    }
    val listState = rememberLazyListState()
    // Fresh list snapshot for drop-time index math (props may be stale inside
    // an active gesture).
    val latestDictionaries by rememberUpdatedState(state.dictionaries)

    // Turning scripts ON is a trust decision (same weight as deleting):
    // confirm first. Turning OFF is immediate.
    fun requestScriptsToggle(dict: ImportedDictionary) {
        val title = dictTitle(dict)
        if (title in state.scriptsAllowed) {
            viewModel.setScriptsAllowed(title, false)
        } else {
            pendingScripts = dict
        }
    }

    SettingsScaffold(
        title = "Dictionaries",
        onBack = onBack,
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = {
                    openZip.launch(
                        arrayOf(
                            "application/zip",
                            "application/x-zip-compressed",
                            "application/octet-stream"
                        )
                    )
                },
                icon = { Icon(Icons.Filled.Add, contentDescription = null) },
                text = { Text("Load Dictionaries") }
            )
        }
    ) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 96.dp),
            userScrollEnabled = !dragging
        ) {
            item(key = "info") {
                InfoPreferenceRow(
                    "MangaJisho only supports yomitan compatible .zip dictionaries"
                )
            }

            item(key = "recommended") {
                NavigationPreferenceRow(
                    icon = Icons.Filled.CloudDownload,
                    title = "Download recommended dictionaries",
                    subtitle = DictionaryCatalogue.recommended.joinToString(", ") { it.name },
                    onClick = { showDownloadDialog = true }
                )
            }

            val download = state.downloadProgress
            if (state.downloading || download != null) {
                item(key = "download-progress") {
                    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                        val current = download?.currentName ?: "dictionary"
                        val fraction = download?.fraction ?: 0f
                        Text(
                            "Downloading \"$current\"… ${(fraction * 100).toInt()}%",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(8.dp))
                        LinearProgressIndicator(
                            progress = { fraction },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }

            val progress = state.importProgress
            if (state.importing || (progress != null && progress.total > 0)) {
                item(key = "progress") {
                    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                        val current = progress?.currentZip ?: "dictionary"
                        val fraction = progress?.overallFraction() ?: 0f
                        Text(
                            "Importing \"$current\"… ${(fraction * 100).toInt()}%",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(8.dp))
                        LinearProgressIndicator(
                            progress = { fraction },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }

            if (state.error != null) {
                item(key = "error") {
                    Text(
                        "Error: ${state.error}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                    )
                }
            }

            if (state.importFailures.isNotEmpty()) {
                item(key = "failures-header") {
                    PreferenceGroupHeader(
                        title = "Import issues",
                        subtitle = "Tap a row to dismiss."
                    )
                }
                items(state.importFailures, key = { "failure-${it.fileName}" }) { failure ->
                    ImportFailureRow(
                        failure = failure,
                        onDismiss = { viewModel.dismissImportFailure(failure.fileName) }
                    )
                }
            }

            if (state.loading && state.dictionaries.isEmpty()) {
                item(key = "loading") {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CircularProgressIndicator(Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Loading dictionaries…", style = MaterialTheme.typography.bodyMedium)
                    }
                }
            } else if (state.dictionaries.isEmpty()) {
                item(key = "empty") {
                    InfoPreferenceRow("No dictionaries installed yet.")
                }
            } else {
                if (localOrder.isNotEmpty()) {
                    item(key = "enabled-header") {
                        PreferenceGroupHeader(
                            title = "Available Dictionaries",
                            subtitle = "Higher dictionaries have priority"
                        )
                    }
                    items(localOrder, key = { it.storagePath }) { dict ->
                        val isDragged = dict.storagePath == draggedPath
                        DraggableDictionaryRow(
                            dict = dict,
                            localOrder = localOrder,
                            listState = listState,
                            isDragged = isDragged,
                            onGrabStateChanged = { path -> draggedPath = path },
                            onSwap = { fromPos, toPos ->
                                localOrder.add(toPos, localOrder.removeAt(fromPos))
                            },
                            onDrop = {
                                val dicts = latestDictionaries
                                val localPaths = localOrder.map { it.storagePath }
                                if (localPaths.toSet() == dicts.map { it.storagePath }.toSet()) {
                                    val from = dicts.indexOfFirst { item ->
                                        item.storagePath == dict.storagePath
                                    }
                                    val to = localPaths.indexOf(dict.storagePath)
                                    if (from >= 0 && to >= 0 && from != to) {
                                        settlingPaths = localPaths.toList()
                                        viewModel.moveDictionary(from, to)
                                    }
                                }
                                draggedPath = null
                            },
                            onToggle = { viewModel.setEnabled(dict.storagePath, it) },
                            onDelete = { pendingDelete = dict },
                            onRename = { pendingRename = dict },
                            scriptsOn = dictTitle(dict) in state.scriptsAllowed,
                            onScriptsToggle = { requestScriptsToggle(dict) },
                            // The dragged row follows the finger via a manual
                            // offset: give it no placement animation, or it
                            // jumps. Siblings keep animating.
                            modifier = if (isDragged) Modifier else Modifier.animateItem()
                        )
                    }
                }
            }
        }
    }

    pendingDelete?.let { dict ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("Remove ${dict.name}?") },
            text = {
                Text(
                    "This will permanently delete the dictionary and all its data from the app. This cannot be undone."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingDelete = null
                        viewModel.removeDictionary(dict.storagePath)
                    }
                ) {
                    Text("Remove", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) {
                    Text("Cancel")
                }
            }
        )
    }

    pendingRename?.let { dict ->
        var draft by remember(dict.storagePath) { mutableStateOf(dict.name) }
        AlertDialog(
            onDismissRequest = { pendingRename = null },
            title = { Text("Rename dictionary") },
            text = {
                Column {
                    Text(
                        "This only changes the name shown in this list.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(8.dp))
                    TextField(
                        value = draft,
                        onValueChange = { draft = it },
                        label = { Text("Name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingRename = null
                        viewModel.renameDictionary(dict.storagePath, draft)
                    },
                    enabled = draft.trim().isNotEmpty() && draft.trim() != dict.name
                ) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingRename = null }) {
                    Text("Cancel")
                }
            }
        )
    }

    pendingScripts?.let { dict ->
        AlertDialog(
            onDismissRequest = { pendingScripts = null },
            title = { Text("Enable JavaScript for ${dict.name}?") },
            text = {
                Text(
                    "This trusts the dictionary's scripts and runs them when its entries are shown. " +
                        "Only enable this for dictionaries you trust."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingScripts = null
                        viewModel.setScriptsAllowed(dictTitle(dict), true)
                    }
                ) {
                    Text("Enable")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingScripts = null }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (showDownloadDialog) {
        RecommendedDictionariesDialog(
            installedNames = state.dictionaries.map { it.name }.toSet(),
            onDismiss = { showDownloadDialog = false },
            onDownload = { ids ->
                showDownloadDialog = false
                viewModel.downloadRecommended(ids)
            }
        )
    }
}

/**
 * Checkbox picker for the [DictionaryCatalogue.recommended] dictionaries.
 *
 * A checkbox (not the single-choice radio used by the OCR model pickers) is
 * deliberate: these downloads compose, so the user can queue several at once.
 * A dictionary whose file name is already imported is labelled as installed but
 * stays selectable, so re-downloading to update is still possible.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RecommendedDictionariesDialog(
    installedNames: Set<String>,
    onDismiss: () -> Unit,
    onDownload: (Set<String>) -> Unit,
) {
    val options = DictionaryCatalogue.recommended
    val selected = remember { mutableStateListOf(*options.map { it.id }.toTypedArray()) }
    CompactAlertDialog(
        onDismissRequest = onDismiss,
        title = "Download recommended dictionaries",
        confirmButton = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onDismiss) {
                    Text("Cancel")
                }
                TextButton(
                    onClick = { onDownload(selected.toSet()) },
                    enabled = selected.isNotEmpty()
                ) {
                    Text("Download")
                }
            }
        },
    ) {
        Column(
            modifier = Modifier
                .heightIn(max = 460.dp)
                .verticalScroll(rememberScrollState())
        ) {
            options.forEach { dict ->
                val checked = dict.id in selected
                val installed = dict.fileName.substringBeforeLast('.') in installedNames
                BasePreferenceRow(
                    title = dict.name,
                    subtitle = buildString {
                        append(dict.description)
                        append('\n')
                        append(ModelRepository.formatBytes(dict.sizeBytes))
                        if (installed) append(" · installed")
                    },
                    onClick = {
                        if (checked) selected.remove(dict.id) else selected.add(dict.id)
                    },
                    trailing = {
                        Checkbox(checked = checked, onCheckedChange = null)
                    }
                )
            }
        }
    }
}

/**
 * A dictionary row with a dotted drag grip. The grip can be grabbed
 * directly (no long-press): the row follows the finger while siblings animate
 * around it. Swaps apply to the screen's working order synchronously and are
 * driven purely by the dragged row's own measured slot height crossing the
 * half-slot midpoint (never by siblings' live layout centers, which lie
 * while a previous swap's placement animation is still running and made fast
 * drags teleport). A single manager move is dispatched on release; the
 * leftover offset then decays while the row settles into its slot.
 */
@Composable
private fun DraggableDictionaryRow(
    dict: ImportedDictionary,
    localOrder: List<ImportedDictionary>,
    listState: LazyListState,
    isDragged: Boolean,
    onGrabStateChanged: (String?) -> Unit,
    onSwap: (fromPos: Int, toPos: Int) -> Unit,
    onDrop: () -> Unit,
    onToggle: (Boolean) -> Unit,
    onDelete: () -> Unit,
    onRename: () -> Unit,
    scriptsOn: Boolean = false,
    onScriptsToggle: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    var dragOffset by remember(dict.storagePath) { mutableFloatStateOf(0f) }
    val scope = rememberCoroutineScope()
    var decayJob by remember(dict.storagePath) { mutableStateOf<Job?>(null) }
    val latestOrder by rememberUpdatedState(localOrder)
    val latestList by rememberUpdatedState(listState)
    val latestSwap by rememberUpdatedState(onSwap)
    val latestDrop by rememberUpdatedState(onDrop)
    val latestGrab by rememberUpdatedState(onGrabStateChanged)

    val lifted = isDragged || dragOffset != 0f
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(
                color = if (lifted) {
                    MaterialTheme.colorScheme.surfaceContainerHigh
                } else {
                    Color.Transparent
                },
                shape = MaterialTheme.shapes.medium
            )
            .graphicsLayer {
                if (dragOffset != 0f) {
                    translationY = dragOffset
                    shadowElevation = 12.dp.toPx()
                }
            }
            .zIndex(if (lifted) 1f else 0f)
    ) {
        DictionaryRowContent(
            dict = dict,
            dragHandle = {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.pointerInput(dict.storagePath) {
                        detectDragGestures(
                            onDragStart = {
                                decayJob?.cancel()
                                dragOffset = 0f
                                latestGrab(dict.storagePath)
                            },
                            onDragEnd = {
                                latestDrop()
                                decayJob = scope.launch {
                                    animate(dragOffset, 0f, animationSpec = tween(180)) { value, _ ->
                                        dragOffset = value
                                    }
                                }
                            },
                            onDragCancel = {
                                decayJob?.cancel()
                                dragOffset = 0f
                                latestGrab(null)
                            },
                            onDrag = { change, dragAmount ->
                                change.consume()
                                var newOffset = dragOffset + dragAmount.y
                                val order = latestOrder
                                var myPos = order.indexOfFirst { it.storagePath == dict.storagePath }
                                if (myPos >= 0) {
                                    // The dragged row carries no animateItem,
                                    // so its own laid-out size is always
                                    // exact (siblings may still be animating
                                    // a previous swap — their centers can't
                                    // be trusted). All rows share the same
                                    // structure, so one slot height fits all.
                                    val slot = latestList.layoutInfo.visibleItemsInfo
                                        .find { it.key == dict.storagePath }
                                        ?.size?.toFloat()?.takeIf { it > 0f }
                                    if (slot != null) {
                                        // A while loop (not at-most-one) so a
                                        // fast fling across several rows
                                        // stays glued to the finger.
                                        while (newOffset >= slot / 2f) {
                                            if (myPos + 1 !in order.indices) break
                                            latestSwap(myPos, myPos + 1)
                                            myPos += 1
                                            newOffset -= slot
                                        }
                                        while (newOffset <= -slot / 2f) {
                                            if (myPos - 1 !in order.indices) break
                                            latestSwap(myPos, myPos - 1)
                                            myPos -= 1
                                            newOffset += slot
                                        }
                                    }
                                }
                                dragOffset = newOffset
                            }
                        )
                    }
                ) {
                    DragGrip()
                }
            },
            onToggle = onToggle,
            onDelete = onDelete,
            onRename = onRename,
            scriptsOn = scriptsOn,
            onScriptsToggle = onScriptsToggle
        )
    }
}

/** Two-column, three-dot grip affordance for the drag handle. */
@Composable
private fun DragGrip(modifier: Modifier = Modifier) {    val color = MaterialTheme.colorScheme.onSurfaceVariant
    Canvas(modifier.size(width = 24.dp, height = 32.dp)) {
        val dotRadius = 2.dp.toPx()
        val stepX = 8.dp.toPx()
        val stepY = 8.dp.toPx()
        val originX = (size.width - stepX) / 2f
        val originY = (size.height - stepY * 2) / 2f
        for (column in 0..1) {
            for (row in 0..2) {
                drawCircle(
                    color = color,
                    radius = dotRadius,
                    center = Offset(originX + column * stepX, originY + row * stepY)
                )
            }
        }
    }
}

/**
 * Monotone version of the standard JavaScript logo (filled square with
 * "JS" knocked out), used as the script-trust icon in the dictionary
 * overflow menu. Exactly 24.dp square so it matches the footprint of the
 * sibling [Icon]s (rename/delete); the square uses the menu's content
 * color and the letters the menu's container color.
 */
@Composable
private fun JsSquareIcon(modifier: Modifier = Modifier) {
    val square = LocalContentColor.current
    val knockout = MaterialTheme.colorScheme.surfaceContainer
    val paint = remember {
        android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            textAlign = android.graphics.Paint.Align.CENTER
        }
    }
    Canvas(modifier.size(24.dp)) {
        drawRoundRect(
            color = square,
            cornerRadius = CornerRadius(4.dp.toPx())
        )
        paint.color = knockout.toArgb()
        paint.textSize = 14.dp.toPx()
        val target = 16.dp.toPx()
        val measured = paint.measureText("JS")
        if (measured > 0f) {
            paint.textSize = paint.textSize * target / measured
        }
        drawContext.canvas.nativeCanvas.drawText(
            "JS",
            size.width / 2f,
            size.height / 2f - (paint.descent() + paint.ascent()) / 2f,
            paint
        )
    }
}


@Composable
private fun DictionaryRowContent(
    dict: ImportedDictionary,
    dragHandle: (@Composable () -> Unit)?,
    onToggle: (Boolean) -> Unit,
    onDelete: () -> Unit,
    onRename: () -> Unit,
    scriptsOn: Boolean = false,
    onScriptsToggle: (() -> Unit)? = null
) {
    var menuExpanded by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = PreferenceTokens.MinHeight)
            .padding(end = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (dragHandle != null) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .padding(start = 4.dp)
                    .size(width = 40.dp, height = 40.dp)
            ) {
                dragHandle()
            }
        } else {
            Spacer(Modifier.width(16.dp))
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(start = 8.dp, top = 8.dp, bottom = 8.dp)
        ) {
            Text(
                dict.name,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = if (dict.enabled) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }
            )
            Text(
                kindLabel(dict.kind),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.secondaryItemAlpha()
            )
        }
        Switch(
            checked = dict.enabled,
            onCheckedChange = onToggle
        )
        Box {
            IconButton(
                onClick = { menuExpanded = true },
                modifier = Modifier.size(40.dp)
            ) {
                Icon(
                    Icons.Filled.MoreVert,
                    contentDescription = "More options for ${dict.name}",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            DropdownMenu(
                expanded = menuExpanded,
                onDismissRequest = { menuExpanded = false }
            ) {
                DropdownMenuItem(
                    text = { Text("Rename") },
                    leadingIcon = {
                        Icon(Icons.Filled.Edit, contentDescription = null)
                    },
                    onClick = {
                        menuExpanded = false
                        onRename()
                    }
                )
                // Per-dictionary script trust (default off): opted-in
                // dictionaries keep script-capable glossary hrefs verbatim
                // instead of sanitized. Only enable for dictionaries you trust.
                if (onScriptsToggle != null) {
                    DropdownMenuItem(
                        text = { Text(if (scriptsOn) "Enabled" else "Disabled") },
                        leadingIcon = { JsSquareIcon() },
                        onClick = {
                            menuExpanded = false
                            onScriptsToggle()
                        }
                    )
                }
                HorizontalDivider()
                DropdownMenuItem(
                    text = {
                        Text(
                            "Delete",
                            color = MaterialTheme.colorScheme.error
                        )
                    },
                    leadingIcon = {
                        Icon(
                            Icons.Filled.Delete,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error
                        )
                    },
                    onClick = {
                        menuExpanded = false
                        onDelete()
                    }
                )
            }
        }
        Spacer(Modifier.width(4.dp))
    }
}

private fun kindLabel(kind: DictionaryKind): String = when (kind) {
    DictionaryKind.TERM -> "Terms"
    DictionaryKind.FREQUENCY -> "Frequency"
    DictionaryKind.PITCH -> "Pitch accent"
}

/**
 * Renderer-side dictionary title: `storageDir/<title>`, matching the names
 * hoshidicts reports for glossary sections (and the script-trust keys).
 */
private fun dictTitle(dict: ImportedDictionary): String =
    java.io.File(dict.storagePath).name

@Composable
private fun ImportFailureRow(
    failure: DictionaryImportFailure,
    onDismiss: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .clip(MaterialTheme.shapes.medium)
            .background(MaterialTheme.colorScheme.errorContainer)
            .clickable(onClick = onDismiss)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            Icons.Filled.ErrorOutline,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onErrorContainer
        )
        Spacer(Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                failure.fileName,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = MaterialTheme.colorScheme.onErrorContainer
            )
            Text(
                failure.reason,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.secondaryItemAlpha()
            )
        }
        Icon(
            Icons.Filled.Close,
            contentDescription = "Dismiss",
            tint = MaterialTheme.colorScheme.onErrorContainer
        )
    }
}

// ---------------------------------------------------------------------------
// Popup dictionary
// ---------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PopupDictionaryScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember {
        context.getSharedPreferences(SideTabAccessibilityService.PREFS_NAME, 0)
    }
    var popupStyle by remember {
        mutableStateOf(
            prefs.getString(
                SideTabAccessibilityService.KEY_POPUP_STYLE,
                SideTabAccessibilityService.POPUP_STYLE_FLOATING
            ) ?: SideTabAccessibilityService.POPUP_STYLE_FLOATING
        )
    }
    var showSelectionBar by remember {
        mutableStateOf(prefs.getBoolean(SideTabAccessibilityService.KEY_POPUP_SHOW_BAR, true))
    }
    var showTrimSlider by remember {
        mutableStateOf(prefs.getBoolean(SideTabAccessibilityService.KEY_POPUP_SHOW_TRIM, false))
    }
    var trimShownAtStart by remember {
        mutableStateOf(
            prefs.getBoolean(SideTabAccessibilityService.KEY_POPUP_TRIM_SHOWN_AT_START, true)
        )
    }
    var dragHide by remember {
        mutableStateOf(prefs.getBoolean(SideTabAccessibilityService.KEY_POPUP_DRAG_HIDE, true))
    }
    var hiddenAtStart by remember {
        mutableStateOf(
            prefs.getBoolean(SideTabAccessibilityService.KEY_POPUP_HIDDEN_AT_START, false)
        )
    }
    var resizeLocked by remember {
        mutableStateOf(prefs.getBoolean(SideTabAccessibilityService.KEY_POPUP_FLOAT_LOCK, false))
    }
    var closeForAnkiScreenshot by remember {
        mutableStateOf(
            prefs.getBoolean(
                SideTabAccessibilityService.KEY_POPUP_CLOSE_FOR_ANKI_SCREENSHOT, false
            )
        )
    }
    var accessibilityEnabled by remember {
        mutableStateOf(SideTabAccessibilityService.isEnabled(context))
    }

    // Re-read the permission state when returning from the system settings.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                accessibilityEnabled = SideTabAccessibilityService.isEnabled(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val options = listOf(
        SideTabAccessibilityService.POPUP_STYLE_FLOATING to Pair(
            "Floating window",
            "Draggable popup near your selection"
        ),
        SideTabAccessibilityService.POPUP_STYLE_BOTTOM_SHEET to Pair(
            "Bottom sheet",
            "Full-width sheet at the bottom of the screen"
        )
    )

    SettingsScaffold(title = "Popup dictionary", onBack = onBack) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
        ) {
            Box(modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                FilledTonalButton(
                    onClick = {
                        val service = SideTabAccessibilityService.instance
                        if (service != null) {
                            service.showSamplePopup()
                        } else {
                            AppToast.show(
                                context,
                                "Turn on the accessibility permission to use the popup"
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Show dictionary")
                }
            }
            InfoPreferenceRow(
                "Opens the popup on the sample word 漫画(まんが), with its furigana, " +
                    "so you can try these settings on it."
            )
            if (!accessibilityEnabled) {
                PreferenceGroupHeader("Accessibility permission")
                InfoPreferenceRow(
                    "Enable the accessibility permission to let the popup appear over " +
                        "other apps."
                )
                Box(modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                    FilledTonalButton(
                        onClick = {
                            context.startActivity(
                                Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                            )
                        }
                    ) {
                        Text("Open accessibility settings")
                    }
                }
            }
            PreferenceGroupHeader("Popup style")
            Box(modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                SingleChoiceSegmentedButtonRow(
                    modifier = Modifier.fillMaxWidth()
                ) {
                    options.forEachIndexed { index, (value, labels) ->
                        SegmentedButton(
                            selected = popupStyle == value,
                            onClick = {
                                popupStyle = value
                                prefs.edit()
                                    .putString(SideTabAccessibilityService.KEY_POPUP_STYLE, value)
                                    .apply()
                            },
                            shape = SegmentedButtonDefaults.itemShape(
                                index = index,
                                count = options.size
                            ),
                            icon = {}
                        ) {
                            Text(labels.first)
                        }
                    }
                }
            }
            InfoPreferenceRow(options.first { it.first == popupStyle }.second.second)
            PreferenceGroupHeader("Sentence")
            SwitchPreferenceRow(
                title = "Selection bar",
                subtitle = "Underline bar under the recognised text for picking the word start",
                checked = showSelectionBar,
                onCheckedChange = { enabled ->
                    showSelectionBar = enabled
                    prefs.edit()
                        .putBoolean(SideTabAccessibilityService.KEY_POPUP_SHOW_BAR, enabled)
                        .apply()
                }
            )
            SwitchPreferenceRow(
                title = "Trim slider",
                subtitle = "Two-handle slider under the text; each notch chops a character " +
                    "off the start or end of the recognised sentence, for cutting out " +
                    "stray leading or trailing characters",
                checked = showTrimSlider,
                onCheckedChange = { enabled ->
                    showTrimSlider = enabled
                    prefs.edit()
                        .putBoolean(SideTabAccessibilityService.KEY_POPUP_SHOW_TRIM, enabled)
                        .apply()
                }
            )
            SwitchPreferenceRow(
                title = "Show slider at start",
                subtitle = "The popup opens with the trim slider visible. When off, the popup " +
                    "opens without it and the sliders button next to the kana toggle " +
                    "shows it for that popup.",
                checked = trimShownAtStart,
                enabled = showTrimSlider,
                onCheckedChange = { enabled ->
                    trimShownAtStart = enabled
                    prefs.edit()
                        .putBoolean(
                            SideTabAccessibilityService.KEY_POPUP_TRIM_SHOWN_AT_START,
                            enabled
                        )
                        .apply()
                }
            )
            SwitchPreferenceRow(
                title = "Lowering hides the sheet",
                subtitle = "Dragging the bottom sheet down past the sentence row hides " +
                    "the dictionary instead of only resizing it",
                checked = dragHide,
                onCheckedChange = { enabled ->
                    dragHide = enabled
                    prefs.edit()
                        .putBoolean(SideTabAccessibilityService.KEY_POPUP_DRAG_HIDE, enabled)
                        .apply()
                }
            )
            SwitchPreferenceRow(
                title = "Hidden at start",
                subtitle = "Open the popup on the sentence row only, with the dictionary " +
                    "hidden until you tap the grabber",
                checked = hiddenAtStart,
                onCheckedChange = { enabled ->
                    hiddenAtStart = enabled
                    prefs.edit()
                        .putBoolean(
                            SideTabAccessibilityService.KEY_POPUP_HIDDEN_AT_START,
                            enabled
                        )
                        .apply()
                }
            )
            PreferenceGroupHeader("Anki screenshots")
            SwitchPreferenceRow(
                title = "Close popup when screenshotting",
                subtitle = "Close the dictionary instead of hiding it while picking a " +
                    "region for an Anki card, and don't restore it afterwards",
                checked = closeForAnkiScreenshot,
                onCheckedChange = { enabled ->
                    closeForAnkiScreenshot = enabled
                    prefs.edit()
                        .putBoolean(
                            SideTabAccessibilityService.KEY_POPUP_CLOSE_FOR_ANKI_SCREENSHOT,
                            enabled
                        )
                        .apply()
                }
            )
            PreferenceGroupHeader("Floating window")
            SwitchPreferenceRow(
                title = "Lock window size",
                subtitle = "Disable resizing from the bottom edge of the floating window",
                checked = resizeLocked,
                onCheckedChange = { locked ->
                    resizeLocked = locked
                    prefs.edit()
                        .putBoolean(SideTabAccessibilityService.KEY_POPUP_FLOAT_LOCK, locked)
                        .apply()
                    SideTabAccessibilityService.instance?.setPopupResizeLocked(locked)
                }
            )
            Spacer(Modifier.height(16.dp))
        }
    }
}

// ---------------------------------------------------------------------------
// OCR
// ---------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OcrSettingsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val app = remember { context.applicationContext as MangaJishoApp }
    val manager = remember { app.ocrEngineManager }
    val models = remember { app.modelRepository }
    val selectedEngine by manager.selected.collectAsState()
    val selectedDetector by manager.detector.collectAsState()
    val idleTimeoutMs by manager.idleTimeoutMs.collectAsState()
    // statusVersion (not the diffable status map) is what invalidates this screen.
    // It MUST be read somewhere in the body: an unused collected State does not
    // invalidate a composable, which froze the rows at their first-composition
    // values (a downloaded model kept showing "Not downloaded" until you left and
    // re-entered the screen).
    val statusVersion by models.statusVersion.collectAsState()
    val usedBytes = remember(statusVersion) { models.installedBytes() }
    // Engines such as PP-OCRv6 Manga and Google Lens detect their own lines, so
    // the standalone detector is shown as built in and its picker is disabled.
    val builtInDetector = manager.engineById(selectedEngine).builtInDetectorName
    // Furigana needs line geometry, which comes from the engine's own detection
    // or a selected detector. A single-pass engine with detection off has none.
    val canDetectFurigana = manager.canDetectFurigana(selectedEngine)
    val scope = rememberCoroutineScope()
    val prefs = remember {
        context.getSharedPreferences(OcrEngineManager.PREFS_NAME, 0)
    }

    var furiganaCleanup by remember {
        mutableStateOf(prefs.getBoolean(OcrEngineManager.KEY_FURIGANA_CLEANUP, true))
    }
    var furiganaShow by remember {
        mutableStateOf(prefs.getBoolean(OcrEngineManager.KEY_FURIGANA_SHOW, true))
    }
    var furiganaBrackets by remember {
        mutableStateOf(
            FuriganaBrackets.fromId(prefs.getString(OcrEngineManager.KEY_FURIGANA_BRACKETS, null))
        )
    }
    var warmingEngine by remember { mutableStateOf<String?>(null) }
    // Observable mirror of each engine's isReady (not itself observable), so the
    // "Ready" line refreshes after a background warm-up finishes — and after an
    // idle unload, which the manager announces through [modelRevision].
    val modelRevision by manager.modelRevision.collectAsState()
    val readyIds = remember(modelRevision, warmingEngine) {
        manager.engines().filter { it.isReady }.map { it.id }.toSet()
    }

    var showDetectionMenu by remember { mutableStateOf(false) }
    var showRecognitionMenu by remember { mutableStateOf(false) }
    var showBracketsMenu by remember { mutableStateOf(false) }
    // Pack whose confirmation dialog is open, if any (long-press to delete).
    var pendingDelete by remember { mutableStateOf<ModelPack?>(null) }

    fun warmUp(id: String) {
        val engine = manager.engineById(id)
        if (engine.isReady || warmingEngine == id) return
        warmingEngine = id
        scope.launch {
            runCatching { manager.warmUpEngine(id) }
            warmingEngine = null
        }
    }

    /**
     * Downloads [pack]. Every failure has to be absorbed here: [ModelRepository.
     * download] publishes it as [ModelStatus.Failed] (which the row renders) and
     * then rethrows, and a rethrow from a [rememberCoroutineScope] coroutine has
     * no handler, so it reaches the process' default handler and kills the app —
     * which is exactly what an offline device did on the first Download tap.
     */
    fun downloadPack(pack: ModelPack) {
        scope.launch { guardModelDownload { models.download(pack) } }
    }

    /**
     * Deletes [pack] and repairs the configuration. The manager publishes the new
     * selection through its StateFlows, which is what keeps this screen's rows in
     * sync (a local mirror went stale and left it pointing at a deleted model).
     */
    fun deletePack(pack: ModelPack) {
        scope.launch {
            if (!models.delete(pack)) return@launch
            val fix = manager.reconcileAfterModelChange()
            if (fix.detectorId != null) {
                // Detection was switched off (or moved) by the repair.
                showDetectionMenu = false
            }
            fix.engineId?.let { id ->
                if (id != OcrEngineManager.ENGINE_LENS) warmUp(id)
            }
        }
    }

    // One source of truth per list: the pack's live [ModelStatus], read during
    // composition (never a remembered boolean), so the rows reflect a delete, a
    // download in progress, or a failure.
    //
    // Sorted so packs that are installed *or downloading* sit above the ones the
    // user has not fetched yet, so a running download does not shuffle away.
    val engineRows = manager.engines().map { engine ->
        val pack = ModelCatalogue.pack(engine.id)
        OcrModelRow(
            id = engine.id,
            title = engine.displayName,
            subtitle = engine.shortDescription,
            pack = pack,
            // Cloud-only engines (Google Lens) have no pack, so they always qualify.
            status = pack?.let { models.statusOf(it) } ?: ModelStatus.Installed,
            selected = selectedEngine == engine.id,
            warming = warmingEngine == engine.id,
            ready = engine.id in readyIds,
            role = ModelRole.RECOGNITION,
            onSelect = {
                manager.setSelected(engine.id)
                if (engine.id != OcrEngineManager.ENGINE_LENS) warmUp(engine.id)
                showRecognitionMenu = false
            },
            onDownload = { pack?.let { downloadPack(it) } },
            onRequestDelete = { pack?.let { pendingDelete = it } }
        )
    }.sortedBy { if (it.sortableUp) 0 else 1 }

    val detectorRows = manager.detectors().map { detector ->
        val pack = ModelCatalogue.pack(detector.id)
        OcrModelRow(
            id = detector.id,
            title = detector.displayName,
            subtitle = detector.shortDescription,
            pack = pack,
            status = pack?.let { models.statusOf(it) } ?: ModelStatus.Absent,
            selected = selectedDetector == detector.id,
            warming = false,
            ready = manager.isDetectorReady(detector.id),
            role = ModelRole.DETECTION,
            onSelect = {
                manager.setDetector(detector.id)
                showDetectionMenu = false
            },
            onDownload = { pack?.let { downloadPack(it) } },
            onRequestDelete = { pack?.let { pendingDelete = it } }
        )
    }.sortedBy { if (it.sortableUp) 0 else 1 }

    SettingsScaffold(title = "OCR", onBack = onBack) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
        ) {
            PreferenceGroupHeader("OCR Models")
            NavigationPreferenceRow(
                title = "Text Detection",
                subtitle = builtInDetector?.let { "$it (built-in)" }
                    ?: detectorLabel(selectedDetector, manager),
                enabled = builtInDetector == null,
                onClick = { showDetectionMenu = true }
            )
            NavigationPreferenceRow(
                title = "OCR Model",
                subtitle = engineLabel(selectedEngine, manager),
                onClick = { showRecognitionMenu = true }
            )

            PreferenceGroupHeader("Model Memory")
            // Hoisted above the row so the subtitle can read the live drag value.
            // It used to read `idleTimeoutMs`, which is only written on
            // onValueChangeFinished — so the "30 min" label sat frozen at the old
            // value for the whole drag and only snapped once the finger came up,
            // which reads as the slider not working at all.
            var idleMinutes by remember(idleTimeoutMs) {
                mutableFloatStateOf(idleTimeoutMs / 60_000f)
            }
            val minMinutes = OcrEngineManager.MIN_IDLE_TIMEOUT_MS / 60_000f
            val maxMinutes = OcrEngineManager.MAX_IDLE_TIMEOUT_MS / 60_000f
            PreferenceContentRow(
                title = "Unload models after",
                subtitle = "Closes idle OCR models to free memory — " +
                    formatIdleMinutes(idleMinutes.roundToInt().toLong())
            ) {
                Slider(
                    value = idleMinutes,
                    onValueChange = { idleMinutes = it },
                    valueRange = minMinutes..maxMinutes,
                    // 5-minute stops across the 10 min – 2 h range.
                    steps = ((maxMinutes - minMinutes) / 5f - 1f).toInt(),
                    onValueChangeFinished = {
                        scope.launch {
                            manager.setIdleTimeoutMs(idleMinutes.roundToInt() * 60_000L)
                        }
                    }
                )
            }

            PreferenceGroupHeader(
                "Furigana",
                "Requires detection model or Google Lens"
            )
            SwitchPreferenceRow(
                title = "Furigana Detection",
                subtitle = "Detect furigana in text",
                checked = furiganaCleanup,
                enabled = canDetectFurigana,
                onCheckedChange = { enabled ->
                    furiganaCleanup = enabled
                    prefs.edit()
                        .putBoolean(OcrEngineManager.KEY_FURIGANA_CLEANUP, enabled)
                        .apply()
                }
            )
            SwitchPreferenceRow(
                title = "Hide Furigana",
                subtitle = "Hides detected furigana in results",
                checked = !furiganaShow,
                enabled = furiganaCleanup && canDetectFurigana,
                onCheckedChange = { hide ->
                    // The pref keeps its original "show" polarity so the popup's
                    // 「あ」 button and existing installs are unaffected.
                    furiganaShow = !hide
                    prefs.edit()
                        .putBoolean(OcrEngineManager.KEY_FURIGANA_SHOW, furiganaShow)
                        .apply()
                }
            )
            NavigationPreferenceRow(
                title = "Furigana brackets",
                subtitle = furiganaBrackets.sample + " — " + furiganaBrackets.label,
                enabled = furiganaCleanup && canDetectFurigana,
                onClick = { showBracketsMenu = true }
            )

            InfoPreferenceRow(
                "Downloaded models use ${ModelRepository.formatBytes(usedBytes)}."
            )
            Spacer(Modifier.height(16.dp))
        }
    }

    if (showDetectionMenu) {
        ModelPickerDialog(
            title = "Text Detection",
            rows = detectorRows,
            noneLabel = "None",
            noneSelected = selectedDetector == OcrEngineManager.DETECTOR_NONE,
            noneDescription = "No detection model",
            onSelectNone = {
                manager.setDetector(OcrEngineManager.DETECTOR_NONE)
                showDetectionMenu = false
            },
            onDismiss = { showDetectionMenu = false }
        )
    }

    if (showRecognitionMenu) {
        ModelPickerDialog(
            title = "OCR Model",
            rows = engineRows,
            onDismiss = { showRecognitionMenu = false }
        )
    }

    if (showBracketsMenu) {
        FuriganaBracketsDialog(
            selected = furiganaBrackets,
            onSelect = { choice ->
                furiganaBrackets = choice
                prefs.edit()
                    .putString(OcrEngineManager.KEY_FURIGANA_BRACKETS, choice.id)
                    .apply()
                showBracketsMenu = false
            },
            onDismiss = { showBracketsMenu = false }
        )
    }

    // Long-press delete confirmation. Only reachable for installed packs.
    pendingDelete?.let { pack ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("Delete ${pack.title}?") },
            text = {
                Text(
                    "Frees ${ModelRepository.formatBytes(pack.sizeBytes)}. " +
                        "You can download it again at any time."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    pendingDelete = null
                    deletePack(pack)
                }) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) { Text("Cancel") }
            }
        )
    }
}

/** Subtitle for the detection row: just the name of the active model. */
private fun detectorLabel(id: String, manager: OcrEngineManager): String = when (id) {
    OcrEngineManager.DETECTOR_NONE -> "None"
    else -> manager.detectors().firstOrNull { it.id == id }?.displayName ?: id
}

/** Subtitle for the recognition row: just the name of the active model. */
private fun engineLabel(id: String, manager: OcrEngineManager): String =
    manager.engines().firstOrNull { it.id == id }?.displayName ?: id

/** Human-readable idle-unload timeout, e.g. `30 min`, `1 hour`, `1 h 15 min`. */
private fun formatIdleMinutes(minutes: Long): String = when {
    minutes < 60L -> "$minutes min"
    minutes % 60L == 0L -> if (minutes == 60L) "1 hour" else "${minutes / 60L} hours"
    else -> "${minutes / 60L} h ${minutes % 60L} min"
}

/**
 * A scroll thumb for [state], drawn as an overlay on the right edge of the calling
 * `Box`.
 *
 * Hand-drawn because this project has **no** Compose scrollbar API: neither
 * `androidx.compose.foundation` 1.10.4 nor `material3` 1.4.0 ships
 * `Modifier.verticalScrollbar` / `Scrollbar` any more, so the usual one-liner does
 * not compile here.
 *
 * The thumb's length is the visible fraction of the content and its position
 * tracks the scroll offset, so the bar communicates both "there is more" and
 * "how much". It renders nothing at all when the content fits, which is the part
 * that matters: a permanent bar on a list with nothing to scroll implies content
 * is hidden when none is.
 *
 * The offset is read inside the `offset {}` lambda so scrolling updates only the
 * placement phase — reading `state.value` during composition would recompose the
 * whole dialog body on every pixel of the drag.
 */
@Composable
private fun BoxScope.ModelListScrollbar(
    state: ScrollState,
    modifier: Modifier = Modifier,
) {
    val maxValue = state.maxValue
    if (maxValue <= 0) return

    BoxWithConstraints(
        modifier = modifier
            .align(Alignment.CenterEnd)
            .fillMaxHeight()
            .width(10.dp)
    ) {
        val viewportPx = with(LocalDensity.current) { maxHeight.toPx() }
        val contentPx = viewportPx + maxValue
        // Never let the thumb vanish on a long list, or it stops reading as a
        // scrollbar and starts reading as a stray mark.
        val visible = (viewportPx / contentPx).coerceIn(0.18f, 1f)
        val travelPx = viewportPx * (1f - visible)
        Box(
            Modifier
                .align(Alignment.TopCenter)
                .offset { IntOffset(0, (travelPx * (state.value / maxValue.toFloat())).roundToInt()) }
                .fillMaxWidth()
                .fillMaxHeight(visible)
                .background(
                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
                    RoundedCornerShape(3.dp)
                )
        )
    }
}

/**
 * Popup submenu listing the models for one setting: the same radio rows, download
 * buttons and long-press delete as the model list itself, so the main screen stays
 * a quiet two-row summary.
 *
 * The body scrolls and is height-capped: a dialog measures its content
 * unconstrained, and an unbounded Column inside one overflows the screen. The
 * scrollbar is deliberate — with five models (plus the "None" row for detection)
 * the list is taller than the cap, and without a visible thumb the last row reads
 * as the end of the list when it is simply off-screen, which is how people end up
 * convinced a model they wanted does not exist.
 */
@Composable
private fun ModelPickerDialog(
    title: String,
    rows: List<OcrModelRow>,
    onDismiss: () -> Unit,
    noneLabel: String? = null,
    noneSelected: Boolean = false,
    noneDescription: String? = null,
    onSelectNone: (() -> Unit)? = null,
) {
    val scrollState = rememberScrollState()
    CompactAlertDialog(
        onDismissRequest = onDismiss,
        title = title,
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    ) {
        Box(Modifier.heightIn(max = 460.dp)) {
            Column(
                modifier = Modifier
                    .verticalScroll(scrollState)
                    // Room for the thumb so it never sits on top of a row's text.
                    .padding(end = 6.dp)
            ) {
                if (noneLabel != null && onSelectNone != null) {
                    RadioPreferenceRow(
                        title = noneLabel,
                        subtitle = noneDescription,
                        selected = noneSelected,
                        onClick = onSelectNone
                    )
                }
                rows.forEach { row -> row.Render() }
            }
            ModelListScrollbar(scrollState, Modifier.padding(end = 2.dp))
        }
    }
}

/**
 * Bracket picker for furigana readings. Each row shows the pair rendered around
 * a real reading, because the difference between `〔〕` and `【】` is invisible in
 * a name and obvious in a sample.
 */
@Composable
private fun FuriganaBracketsDialog(
    selected: FuriganaBrackets,
    onSelect: (FuriganaBrackets) -> Unit,
    onDismiss: () -> Unit,
) {
    CompactAlertDialog(
        onDismissRequest = onDismiss,
        title = "Furigana brackets",
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    ) {
        Column(
            modifier = Modifier
                .heightIn(max = 460.dp)
                .verticalScroll(rememberScrollState())
        ) {
            FuriganaBrackets.selectable.forEach { choice ->
                RadioPreferenceRow(
                    title = choice.sample + "全校",
                    subtitle = choice.label,
                    selected = choice == selected,
                    onClick = { onSelect(choice) }
                )
            }
        }
    }
}

/**
 * A selectable OCR model row, held as data so the picker can sort it and build
 * its tags before rendering.
 */
private data class OcrModelRow(
    val id: String,
    val title: String,
    val subtitle: String,
    val pack: ModelPack?,
    val status: ModelStatus,
    val selected: Boolean,
    val warming: Boolean,
    val ready: Boolean,
    /**
     * Which picker this row is in. Needed for the badges: `ppocrv6_manga` is the
     * same id in both lists but is not badged the same way in both.
     */
    val role: ModelRole,
    val onSelect: () -> Unit,
    val onDownload: () -> Unit,
    val onRequestDelete: () -> Unit,
) {
    /** Installed or in flight: sits above the packs the user has not fetched. */
    val sortableUp: Boolean
        get() = status is ModelStatus.Installed || status is ModelStatus.Downloading

    /** Badges for this model, straight from [ModelBadges] so they cannot drift. */
    val tags: List<ModelTag>
        get() = ModelBadges.badgesFor(role, id).map { badge ->
            ModelTag(badge.label, toneToTagStyle(badge.tone))
        }

    @Composable
    fun Render() {
        ModelOptionRow(
            title = title,
            subtitle = subtitle,
            tags = tags,
            pack = pack,
            status = status,
            selected = selected,
            warming = warming,
            ready = ready,
            onSelect = onSelect,
            onDownload = onDownload,
            onRequestDelete = onRequestDelete
        )
    }
}

/**
 * Semantic badge tone to chip colour. The only place the two vocabularies meet;
 * `when` is exhaustive so a new [ModelBadgeTone] cannot be forgotten silently.
 */
private fun toneToTagStyle(tone: ModelBadgeTone): TagStyle = when (tone) {
    ModelBadgeTone.NEUTRAL -> TagStyle.DESCRIPTOR
    ModelBadgeTone.EMPHASIS -> TagStyle.HIGHLIGHTED
    ModelBadgeTone.CAUTION -> TagStyle.CAUTION
}

/**
 * One selectable OCR model row, rendered from the pack's live [ModelStatus].
 *
 * Installed: a radio row whose long-press deletes. Missing, downloading or
 * failed: greyed out and unselectable, with the progress bar or a download icon
 * where the radio button would be. Driving this from the status (rather than a
 * bare installed flag) is what makes a download visible and a failure legible —
 * with a boolean, a failed download and an untouched one looked identical and the
 * button appeared to do nothing.
 */
@Composable
private fun ModelOptionRow(
    title: String,
    subtitle: String,
    tags: List<ModelTag>,
    pack: ModelPack?,
    status: ModelStatus,
    selected: Boolean,
    warming: Boolean,
    ready: Boolean,
    onSelect: () -> Unit,
    onDownload: () -> Unit,
    onRequestDelete: () -> Unit,
) {
    val size = pack?.let { ModelRepository.formatBytes(it.sizeBytes) }
    // Null for "installed but idle": the weights are there and nothing is wrong,
    // which is all the user needs to know. The old text there was "Loads on first
    // use", which described our internal warm-up policy rather than anything the
    // reader could act on — and it sat on the row of every model not yet touched,
    // so almost every row in the picker carried a line of noise.
    val statusLine = when (status) {
        is ModelStatus.Installed -> when {
            warming -> "Loading…"
            ready -> "Ready"
            else -> null
        }
        is ModelStatus.Downloading ->
            "Downloading ${ModelRepository.formatBytes(status.bytes)} / $size"
        is ModelStatus.Failed -> "Download failed: ${status.message}"
        is ModelStatus.Absent -> "Not downloaded · $size"
    }
    val detail = if (pack == null || statusLine == null) subtitle else "$subtitle\n$statusLine"
    // Matches BasePreferenceRow's title inset, so tags line up with the name.
    val tagModifier = Modifier.padding(start = PreferenceTokens.HorizontalPadding)

    when (status) {
        is ModelStatus.Installed -> RadioPreferenceRow(
            title = title,
            subtitle = detail,
            selected = selected,
            onClick = onSelect,
            onLongClick = onRequestDelete,
            content = { ModelTags(tags, tagModifier) }
        )
        // A running download must not be re-triggered by another tap.
        is ModelStatus.Downloading -> BasePreferenceRow(
            title = title,
            subtitle = detail,
            enabled = false,
            content = {
                ModelTags(tags, tagModifier)
                LinearProgressIndicator(
                    progress = { status.fraction },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(
                            start = PreferenceTokens.HorizontalPadding,
                            end = PreferenceTokens.HorizontalPadding,
                            top = 8.dp,
                        )
                )
            }
        )
        is ModelStatus.Failed, is ModelStatus.Absent -> BasePreferenceRow(
            title = title,
            subtitle = detail,
            enabled = false,
            content = { ModelTags(tags, tagModifier) },
            trailing = {
                IconButton(onClick = onDownload, modifier = Modifier.size(40.dp)) {
                    MaterialSymbol(
                        MaterialSymbols.DOWNLOAD,
                        contentDescription = "Download $title",
                    )
                }
            }
        )
    }
}

// ---------------------------------------------------------------------------
// OCR overlay (side tab + selection)
// ---------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OverlaySettingsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember {
        context.getSharedPreferences(SideTabAccessibilityService.PREFS_NAME, 0)
    }
    var sideTabEnabled by remember {
        mutableStateOf(prefs.getBoolean(SideTabAccessibilityService.KEY_SIDE_TAB, false))
    }
    var accessibilityEnabled by remember {
        mutableStateOf(SideTabAccessibilityService.isEnabled(context))
    }
    var tabSizeDp by remember {
        mutableFloatStateOf(
            prefs.getInt(
                SideTabAccessibilityService.KEY_SIDE_TAB_SIZE,
                SideTabView.SIZE_DP
            ).toFloat()
        )
    }
    var tabShape by remember {
        mutableStateOf(
            SideTabView.shapeFor(
                prefs.getString(SideTabAccessibilityService.KEY_SIDE_TAB_SHAPE, null)
            )
        )
    }
    var showConfirm by remember {
        mutableStateOf(
            prefs.getBoolean(SideTabAccessibilityService.KEY_SELECTION_SHOW_CONFIRM, true)
        )
    }
    var tapOutsideClose by remember {
        mutableStateOf(
            prefs.getBoolean(SideTabAccessibilityService.KEY_SELECTION_TAP_OUTSIDE_CLOSE, false)
        )
    }
    var doubleTapFull by remember {
        mutableStateOf(
            prefs.getBoolean(SideTabAccessibilityService.KEY_SELECTION_DOUBLE_TAP_FULL, true)
        )
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                accessibilityEnabled = SideTabAccessibilityService.isEnabled(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    SettingsScaffold(title = "OCR overlay", onBack = onBack) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
        ) {
            PreferenceGroupHeader("Side tab")
            SwitchPreferenceRow(
                title = "Side tab",
                subtitle = when {
                    !sideTabEnabled -> "Hidden"
                    !accessibilityEnabled -> "Turned on, but accessibility is off — it won't show"
                    else -> "Visible on screen edge"
                },
                checked = sideTabEnabled,
                onCheckedChange = { enabled ->
                    sideTabEnabled = enabled
                    val service = SideTabAccessibilityService.instance
                    if (service != null) {
                        // Persists and closes any active selection session.
                        service.setSideTabEnabled(enabled)
                    } else {
                        prefs.edit()
                            .putBoolean(SideTabAccessibilityService.KEY_SIDE_TAB, enabled)
                            .apply()
                    }
                }
            )

            InfoPreferenceRow("OCR Side tab can be toggled using a quicksetting widget")

            if (!accessibilityEnabled) {
                PreferenceGroupHeader("Accessibility permission")
                InfoPreferenceRow(
                    "Enable the accessibility permission to let the side tab appear over other apps."
                )
                Box(modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                    FilledTonalButton(
                        onClick = {
                            context.startActivity(
                                Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                            )
                        }
                    ) {
                        Text("Open accessibility settings")
                    }
                }
            }

            PreferenceGroupHeader("Handle shape")
            val handleShapes = listOf(SideTabView.Shape.SQUARE, SideTabView.Shape.SLIM)
            Box(modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                SingleChoiceSegmentedButtonRow(
                    modifier = Modifier.fillMaxWidth()
                ) {
                    handleShapes.forEachIndexed { index, shape ->
                        SegmentedButton(
                            selected = tabShape == shape,
                            onClick = {
                                if (tabShape != shape) {
                                    tabShape = shape
                                    prefs.edit()
                                        .putString(
                                            SideTabAccessibilityService.KEY_SIDE_TAB_SHAPE,
                                            SideTabView.idOf(shape)
                                        )
                                        .apply()
                                    // Re-create the tab so the new outline applies now.
                                    SideTabAccessibilityService.instance?.let { service ->
                                        service.setSideTabVisible(false)
                                        if (sideTabEnabled) service.setSideTabVisible(true)
                                    }
                                }
                            },
                            shape = SegmentedButtonDefaults.itemShape(
                                index = index,
                                count = handleShapes.size
                            ),
                            icon = {}
                        ) {
                            Text(
                                when (shape) {
                                    SideTabView.Shape.SQUARE -> "Square"
                                    SideTabView.Shape.SLIM -> "Slim"
                                }
                            )
                        }
                    }
                }
            }
            InfoPreferenceRow(
                when (tabShape) {
                    SideTabView.Shape.SQUARE ->
                        "Square handle with the scan-frame glyph, flat against the edge"
                    SideTabView.Shape.SLIM ->
                        "A third as wide as it is tall, with just a vertical grabber"
                }
            )
            PreferenceContentRow(
                title = "Handle size",
                subtitle = "${tabSizeDp.roundToInt()} dp${if (tabShape == SideTabView.Shape.SLIM) " tall" else ""}"
            ) {
                Slider(
                    value = tabSizeDp,
                    onValueChange = { tabSizeDp = it },
                    valueRange = TAB_SIZE_MIN_DP..TAB_SIZE_MAX_DP,
                    steps = (TAB_SIZE_MAX_DP - TAB_SIZE_MIN_DP - 1).toInt(),
                    onValueChangeFinished = {
                        val size = tabSizeDp.roundToInt()
                        prefs.edit()
                            .putInt(SideTabAccessibilityService.KEY_SIDE_TAB_SIZE, size)
                            .apply()
                        // Re-create the tab so the new size applies now.
                        SideTabAccessibilityService.instance?.let { service ->
                            service.setSideTabVisible(false)
                            if (sideTabEnabled) service.setSideTabVisible(true)
                        }
                    }
                )
            }

            PreferenceGroupHeader("Selection")
            SwitchPreferenceRow(
                title = "Confirm button",
                subtitle = "Show a Confirm button after selecting. When off, releasing a drag runs OCR immediately.",
                checked = showConfirm,
                onCheckedChange = { enabled ->
                    showConfirm = enabled
                    prefs.edit()
                        .putBoolean(
                            SideTabAccessibilityService.KEY_SELECTION_SHOW_CONFIRM,
                            enabled
                        )
                        .apply()
                }
            )
            SwitchPreferenceRow(
                title = "Tap outside to close",
                subtitle = "When the Confirm button is shown, a quick tap outside the selection closes the overlay. Dragging still starts a new selection.",
                checked = tapOutsideClose,
                enabled = showConfirm,
                onCheckedChange = { enabled ->
                    tapOutsideClose = enabled
                    prefs.edit()
                        .putBoolean(
                            SideTabAccessibilityService.KEY_SELECTION_TAP_OUTSIDE_CLOSE,
                            enabled
                        )
                        .apply()
                }
            )
            SwitchPreferenceRow(
                title = "Full screenshot on double-tap",
                subtitle = "Double-tapping the overlay captures the whole screen and reads it in the Camera OCR view — also while a selection is drawn, and on the Anki screenshot picker (where it becomes the card's screenshot).",
                checked = doubleTapFull,
                onCheckedChange = { enabled ->
                    doubleTapFull = enabled
                    prefs.edit()
                        .putBoolean(
                            SideTabAccessibilityService.KEY_SELECTION_DOUBLE_TAP_FULL,
                            enabled
                        )
                        .apply()
                }
            )

            Spacer(Modifier.height(16.dp))
        }
    }
}

// ---------------------------------------------------------------------------
// Audio (pronunciation sources + priority)
// ---------------------------------------------------------------------------

/**
 * Audio source priority, using the same widget as the dictionary priority
 * list: dotted grip drag-reorder (top = highest priority) plus an
 * enable switch per source. The play-audio button and Anki `{audio}` both
 * use the first enabled source that has a recording.
 */
@OptIn(ExperimentalMaterial3Api::class)
/**
 * Settings → Integrations: the reader apps we can read a manga title, chapter
 * and page from.
 *
 * There is deliberately no "detect now" button here any more. It could only
 * read a *background* window — Android returns a null root for anything that is
 * not focused — so while this screen was in front it reported "nothing
 * detected" for a perfectly working reader, which is worse than no button: it
 * taught the user the feature was broken. The same detection is a button on
 * the debug inspector overlay instead, where it reads the real foreground
 * reader. See `SideTabAccessibilityService.runDebugSourceDetection`.
 */

@Composable
private fun IntegrationsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val sourceManager = remember {
        (context.applicationContext as MangaJishoApp).sourceManager
    }
    val enabledIds by sourceManager.enabled.collectAsState()
    // The integration whose supported-app list is open, as (display name, list).
    var editingAppsFor by remember {
        mutableStateOf<Pair<String, app.mangajisho.source.SupportedApps>?>(null)
    }
    val serviceAvailable by remember {
        mutableStateOf(SideTabAccessibilityService.instance != null)
    }

    SettingsScaffold(title = "Integrations", onBack = onBack) {
        LazyColumn(modifier = Modifier.fillMaxSize()) {
            if (!serviceAvailable) {
                item {
                    Text(
                        text = "The MangaJisho accessibility service is not running, so " +
                            "detection cannot run. Turn it on under Settings → OCR overlay.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(
                            horizontal = PreferenceTokens.HorizontalPadding,
                            vertical = 4.dp,
                        ),
                    )
                    PreferenceGroupSpacer()
                }
            }
            item { PreferenceGroupHeader("Reader apps") }
            items(sourceManager.detectors, key = { it.id }) { detector ->
                val apps = sourceManager.appList(detector.id)
                IntegrationRow(
                    title = detector.displayName,
                    subtitle = detector.description,
                    details = INTEGRATION_DETAILS,
                    checked = detector.id in enabledIds,
                    onCheckedChange = { sourceManager.setEnabled(detector.id, it) },
                    // The gear opens the app list; with nothing to configure the
                    // row is just the switch.
                    onConfigure = apps?.let { list ->
                        { editingAppsFor = detector.displayName to list }
                    },
                )
            }
            item { PreferenceGroupSpacer() }
        }
    }

    // The supported-app list is presented as a popup over the settings screen
    // rather than a sub-screen, because it is a handful of switches and the
    // decision is per-app, not a mode.
    val editing = editingAppsFor
    if (editing != null) {
        SupportedAppsDialog(
            integrationName = editing.first,
            apps = editing.second,
            onDismiss = { editingAppsFor = null },
        )
    }
}

/**
 * The long-press explanation for an integration.
 *
 * Kept off the row itself: the subtitle has to stay short enough to read at a
 * glance, and a paragraph of Handlebars markers under a one-line description
 * made the setting look like documentation rather than a preference. Long-press
 * is the "explain this" gesture, and nothing else on the row competes for it.
 */
private const val INTEGRATION_DETAILS =
    "Detected values are available to Anki card formats as {manga-title}, " +
        "{chapter-number}, {chapter-name}, {page}, {page-count} and {reader-app} " +
        "(or {mangaTitle}, {chapterNumber}, …) — combine them however the card's " +
        "source field should read, e.g. {manga-title} Ch.{chapter-number} p.{page}."

/**
 * One integration: a switch, a gear that opens its app list, and a long-press
 * that explains it.
 *
 * The gear sits immediately left of the switch so the two things you can *do*
 * to the integration read as one control, rather than as a decorative icon
 * stranded at the far end of the row away from the switch it belongs to.
 *
 * The tooltip is a [TooltipBox] rather than a second row or a snackbar: it only
 * exists while the finger is down, so it cannot push the rest of the list
 * around, and Material3 already raises it on a long press.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun IntegrationRow(
    title: String,
    subtitle: String,
    details: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    onConfigure: (() -> Unit)?,
) {
    val tooltipState = rememberTooltipState()
    TooltipBox(
        state = tooltipState,
        positionProvider = TooltipDefaults.rememberPlainTooltipPositionProvider(),
        tooltip = { PlainTooltip { Text(details) } },
    ) {
        BasePreferenceRow(
            title = title,
            subtitle = subtitle,
            trailing = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (onConfigure != null) {
                        IconButton(onClick = onConfigure) {
                            Icon(
                                imageVector = Icons.Filled.Tune,
                                contentDescription = "Configure apps for $title",
                                tint = if (checked) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurface.copy(
                                        alpha = PreferenceTokens.DisabledAlpha
                                    )
                                },
                            )
                        }
                    }
                    Switch(checked = checked, onCheckedChange = onCheckedChange)
                }
            },
        )
    }
}

/**
 * Lets the user choose which apps an integration may read from and tap, and add
 * a fork this build does not know about.
 *
 * The shipped apps are listed first and cannot be deleted — a fork we ship is
 * one we know works, and the user's lever there is the switch. Anything the
 * user typed in is deletable by long press, because for those the entry itself
 * is the mistake (a typo, a stale package) rather than a preference.
 *
 * Adding is deliberately a typed package name rather than an installed-app
 * picker: listing installed apps needs `QUERY_ALL_PACKAGES`, which Play only
 * grants to apps whose core function requires it, and this is not one.
 */
@Composable
private fun SupportedAppsDialog(
    integrationName: String,
    apps: app.mangajisho.source.SupportedApps,
    onDismiss: () -> Unit,
) {
    val entries by apps.entries.collectAsState()
    var adding by remember { mutableStateOf(false) }

    CompactAlertDialog(
        onDismissRequest = onDismiss,
        title = "$integrationName apps",
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
    ) {
        Column(
            modifier = Modifier
                .heightIn(max = 460.dp)
                .verticalScroll(rememberScrollState())
        ) {
            if (entries.isEmpty()) {
                Text(
                    text = "No apps yet. Add one below.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(
                        horizontal = PreferenceTokens.HorizontalPadding,
                        vertical = 8.dp,
                    ),
                )
            }
entries.forEach { app ->
                BasePreferenceRow(
                    title = app.displayName,
                    subtitle = app.packageName,
                    onClick = { apps.setEnabled(app.packageName, !app.enabled) },
                    trailing = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            // Only what the user typed in can be deleted: a
                            // shipped entry is one we know works, and the
                            // switch is their lever on it so it can come back.
                            if (!app.prebaked) {
                                IconButton(onClick = { apps.remove(app.packageName) }) {
                                    Icon(
                                        imageVector = Icons.Filled.Delete,
                                        contentDescription = "Remove ${app.displayName}",
                                        tint = MaterialTheme.colorScheme.error,
                                    )
                                }
                            }
                            Switch(checked = app.enabled, onCheckedChange = null)
                        }
                    },
                )
            }
if (adding) {
                AddPackageField(
                    // Returns whether it took; the field closes itself on
                    // success and shows the error otherwise. A rejected name
                    // used to leave the field open with no row, which reads as
                    // a dead button rather than a rejected value.
                    onAdd = { name -> apps.add(name) },
                    onCancel = { adding = false },
                )
            } else {
                BasePreferenceRow(
                    title = "Add a fork",
                    subtitle = "Type the app's package name",
                    icon = Icons.Filled.Add,
                    onClick = { adding = true },
                )
            }
        }
    }
}

/**
 * Inline prompt for a package name.
 *
 * A dialog inside a dialog measures unconstrained and stacks badly on short
 * screens, so the field appears in place at the bottom of the list instead.
 *
 * [onAdd] returns whether the name was accepted, and that drives the error: the
 * most likely mistake is typing the app's *name* ("Komikku") instead of its
 * package ("app.komikku"), which has no dot and cannot be recognised — and an
 * Add button that silently does nothing on the one input a user is likely to
 * try is indistinguishable from a broken feature.
 */
@Composable
private fun AddPackageField(
    onAdd: (String) -> Boolean,
    onCancel: () -> Unit,
) {
    var value by remember { mutableStateOf("") }
    var rejected by remember { mutableStateOf(false) }

    Column(modifier = Modifier.padding(horizontal = PreferenceTokens.HorizontalPadding)) {
        TextField(
            value = value,
            onValueChange = {
                value = it
                rejected = false
            },
            singleLine = true,
            // A fixed greyoed hint rather than a floating label: the label
            // animates up and back down as the field gains and loses focus,
            // which reads like autofill for what is really a fixed-format
            // value, and the hint is what the user needs to see when the field
            // is empty anyway.
            placeholder = {
                // Muted, and deliberately *neutral*. M3's default placeholder
                // sits at full `onSurfaceVariant`, which in the dark theme is
                // bright enough to read as text the user already typed. Using
                // `outline` instead fixes the brightness but tints the hint with
                // the theme's primary hue (purple here), so it still reads like
                // content. Half-alpha on the neutral variant greys it out
                // without colouring it, and the gap from real input — full
                // `onSurface` — is unmistakable.
                Text(
                    text = "package.name",
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                )
            },
            isError = rejected,
            // Autocorrect has no business near a package name, and the IME's
            // suggestion strip offers nothing useful for one.
            keyboardOptions = KeyboardOptions(
                imeAction = ImeAction.Done,
                autoCorrectEnabled = false,
            ),
            supportingText = if (rejected) {
                {
                    Text("Not a package name - it needs a dot, like package.name")
                }
            } else {
                null
            },
            modifier = Modifier.fillMaxWidth(),
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
        ) {
            TextButton(onClick = onCancel) { Text("Cancel") }
            TextButton(onClick = {
                // An empty field is the one rejection worth distinguishing: it
                // gets the error too, so the button is never inert.
                if (onAdd(value)) onCancel() else rejected = true
            }) { Text("Add") }
        }
    }
}

/**
 * Camera OCR (the OCR tab's photo flow): where a tapped balloon's result
 * opens, and how the block outlines are drawn on the image.
 */
@Composable
private fun CameraOcrSettingsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember {
        context.getSharedPreferences(app.mangajisho.ocr.CameraOcrPrefs.PREFS_NAME, 0)
    }
    var resultDestination by remember {
        mutableStateOf(app.mangajisho.ocr.CameraOcrPrefs.resultDestination(prefs))
    }
    var returnOnBack by remember {
        mutableStateOf(app.mangajisho.ocr.CameraOcrPrefs.returnOnBack(prefs))
    }
    var showBadges by remember {
        mutableStateOf(app.mangajisho.ocr.CameraOcrPrefs.showBadges(prefs))
    }
    var hideSmallBoxes by remember {
        mutableStateOf(app.mangajisho.ocr.CameraOcrPrefs.hideSmallBoxes(prefs))
    }
    var popupAvailable by remember {
        mutableStateOf(SideTabAccessibilityService.isEnabled(context))
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                popupAvailable = SideTabAccessibilityService.isEnabled(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val destinations = listOf(
        app.mangajisho.ocr.CameraOcrPrefs.DEST_POPUP to "Popup",
        app.mangajisho.ocr.CameraOcrPrefs.DEST_DICTIONARY to "Dictionary tab"
    )
    SettingsScaffold(title = "Camera OCR", onBack = onBack) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
        ) {
            PreferenceGroupHeader("Result destination")
            Box(modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                // Bare `icon = {}` — see the SegmentedButton note elsewhere:
                // `SegmentedButtonDefaults.Icon(...)` with an empty lambda
                // makes every screen using it render at ~60 fps forever.
                SingleChoiceSegmentedButtonRow(
                    modifier = Modifier.fillMaxWidth()
                ) {
                    destinations.forEachIndexed { index, (value, label) ->
                        SegmentedButton(
                            selected = resultDestination == value,
                            onClick = {
                                resultDestination = value
                                prefs.edit()
                                    .putString(
                                        app.mangajisho.ocr.CameraOcrPrefs.KEY_RESULT_DEST,
                                        value
                                    )
                                    .apply()
                            },
                            shape = SegmentedButtonDefaults.itemShape(
                                index = index,
                                count = destinations.size
                            ),
                            icon = {}
                        ) {
                            Text(label)
                        }
                    }
                }
            }
            SwitchPreferenceRow(
                title = "Return to camera on back",
                subtitle = "When a tapped balloon opened the Dictionary tab, OS " +
                    "back goes back to the image instead of leaving the app",
                checked = returnOnBack,
                onCheckedChange = { enabled ->
                    returnOnBack = enabled
                    prefs.edit()
                        .putBoolean(
                            app.mangajisho.ocr.CameraOcrPrefs.KEY_RETURN_ON_BACK,
                            enabled
                        )
                        .apply()
                }
            )
            if (resultDestination == app.mangajisho.ocr.CameraOcrPrefs.DEST_POPUP &&
                !popupAvailable
            ) {
                PreferenceGroupHeader("Accessibility permission")
                InfoPreferenceRow(
                    "The popup needs the accessibility permission (it is the same " +
                        "window the screen OCR uses). Enable it, or tapping a " +
                        "balloon falls back to the Dictionary tab."
                )
                Box(modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                    FilledTonalButton(
                        onClick = {
                            context.startActivity(
                                Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                            )
                        }
                    ) {
                        Text("Open accessibility settings")
                    }
                }
            } else {
                InfoPreferenceRow(
                    if (resultDestination == app.mangajisho.ocr.CameraOcrPrefs.DEST_POPUP) {
                        "Tapping a balloon opens the floating popup over the image, " +
                            "so you can keep tapping balloons."
                    } else {
                        "Tapping a balloon searches its text in the Dictionary tab."
                    }
                )
            }
            PreferenceGroupHeader("Block display")
            SwitchPreferenceRow(
                title = "Number badges",
                subtitle = "Reading-order numbers over the block outlines",
                checked = showBadges,
                onCheckedChange = { enabled ->
                    showBadges = enabled
                    prefs.edit()
                        .putBoolean(app.mangajisho.ocr.CameraOcrPrefs.KEY_SHOW_BADGES, enabled)
                        .apply()
                }
            )
            SwitchPreferenceRow(
                title = "Hide small boxes",
                subtitle = "Boxes too small to read on screen (small text or false " +
                    "positives) are hidden until zooming makes them bigger",
                checked = hideSmallBoxes,
                onCheckedChange = { enabled ->
                    hideSmallBoxes = enabled
                    prefs.edit()
                        .putBoolean(
                            app.mangajisho.ocr.CameraOcrPrefs.KEY_HIDE_SMALL_BOXES,
                            enabled
                        )
                        .apply()
                }
            )
        }
    }
}

@Composable
private fun AudioSourcesScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val audioManager = remember {
        (context.applicationContext as MangaJishoApp).audioManager
    }
    val sources by audioManager.sources.collectAsState()
    val timeoutMs by audioManager.timeoutMs.collectAsState()
    val parallel by audioManager.parallel.collectAsState()
    val parallelPreferPriority by audioManager.parallelPreferPriority.collectAsState()
    val scope = rememberCoroutineScope()

    // Same drag pattern as the dictionary list: freeze scrolling while an
    // item is picked up, swap a synchronous local working order under the
    // finger, dispatch a single manager move on drop.
    var draggedId by remember { mutableStateOf<String?>(null) }
    val dragging = draggedId != null
    // Same optimistic settling as the dictionary list: keep the dropped order
    // until the manager round-trips back, so long moves don't snap back.
    var settlingIds by remember { mutableStateOf<List<String>?>(null) }

    val localOrder = remember { mutableStateListOf<AudioSourceState>() }
    if (draggedId == null) {
        // Full-equality (not just ids): toggles keep their position, so an
        // id-only comparison would never pick up enable changes and the
        // switches would look dead.
        val settling = settlingIds
        if (settling != null) {
            val propIds = sources.map { it.type.id }
            if (propIds == settling || propIds.toSet() != settling.toSet()) {
                localOrder.clear()
                localOrder.addAll(sources)
                settlingIds = null
            } else {
                val localById = localOrder.associateBy { it.type.id }
                val toggleChanged = sources.any { s ->
                    localById[s.type.id]?.enabled != s.enabled
                }
                if (toggleChanged) {
                    localOrder.clear()
                    localOrder.addAll(sources)
                    settlingIds = null
                }
            }
        } else if (localOrder != sources) {
            localOrder.clear()
            localOrder.addAll(sources)
        }
    }
    val listState = rememberLazyListState()
    val latestSources by rememberUpdatedState(sources)

    SettingsScaffold(title = "Audio", onBack = onBack) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 16.dp),
            userScrollEnabled = !dragging
        ) {
            item(key = "priority-header") {
                PreferenceGroupHeader(
                    title = "Audio Sources",
                    subtitle = "Higher sources have priority"
                )
            }
            items(localOrder, key = { it.type.id }) { source ->
                val isDragged = source.type.id == draggedId
                DraggableAudioRow(
                    source = source,
                    localOrder = localOrder,
                    listState = listState,
                    isDragged = isDragged,
                    onGrabStateChanged = { id -> draggedId = id },
                    onSwap = { fromPos, toPos ->
                        localOrder.add(toPos, localOrder.removeAt(fromPos))
                    },
                    onDrop = {
                        val ids = latestSources.map { it.type.id }
                        if (localOrder.map { it.type.id }.toSet() == ids.toSet()) {
                            val from = ids.indexOf(source.type.id)
                            val to = localOrder.indexOfFirst { it.type.id == source.type.id }
                            if (from >= 0 && to >= 0 && from != to) {
                                settlingIds = localOrder.map { it.type.id }.toList()
                                scope.launch { audioManager.move(from, to) }
                            }
                        }
                        draggedId = null
                    },
                    onToggle = { enabled ->
                        scope.launch { audioManager.setEnabled(source.type, enabled) }
                    },
                    modifier = if (isDragged) Modifier else Modifier.animateItem()
                )
            }
            item(key = "lookup-header") {
                PreferenceGroupHeader(
                    title = "Lookup",
                    subtitle = "How the play button and Anki {audio} query the sources"
                )
            }
            item(key = "lookup-parallel") {
                SwitchPreferenceRow(
                    title = "Parallel lookup",
                    subtitle = "Ask all sources at the same time instead of one by one. " +
                        "Faster, but uses more connections at once.",
                    checked = parallel,
                    onCheckedChange = { enabled ->
                        scope.launch { audioManager.setParallel(enabled) }
                    }
                )
            }
            item(key = "lookup-priority") {
                SwitchPreferenceRow(
                    title = "Wait for highest priority",
                    subtitle = "On: parallel lookups still use the highest-priority source " +
                        "that has audio. Off: play the fastest source that has audio.",
                    checked = parallelPreferPriority,
                    enabled = parallel,
                    onCheckedChange = { prefer ->
                        scope.launch { audioManager.setParallelPreferPriority(prefer) }
                    }
                )
            }
            item(key = "timeout-header") {
                PreferenceGroupHeader(
                    title = "Timeout",
                    subtitle = "How long to wait for an audio source to respond before giving up on it"
                )
            }
            item(key = "timeout") {
                // Local mirror while dragging (persisted on release); resyncs
                // from the manager whenever the flow value changes.
                var timeoutSec by remember(timeoutMs) {
                    mutableFloatStateOf(timeoutMs / 1000f)
                }
                PreferenceContentRow(
                    title = "Audio timeout",
                    subtitle = "${timeoutSec.roundToInt()} seconds"
                ) {
                    Slider(
                        value = timeoutSec,
                        onValueChange = { timeoutSec = it },
                        valueRange = TIMEOUT_MIN_SEC..TIMEOUT_MAX_SEC,
                        steps = (TIMEOUT_MAX_SEC - TIMEOUT_MIN_SEC - 1).toInt(),
                        onValueChangeFinished = {
                            scope.launch {
                                audioManager.setTimeoutMs(timeoutSec.roundToInt() * 1000)
                            }
                        }
                    )
                }
            }
        }
    }
}

/**
 * An audio source row with the same dotted drag grip and compact switch as a
 * dictionary row (no delete action — the sources are fixed).
 */
@Composable
private fun DraggableAudioRow(
    source: AudioSourceState,
    localOrder: List<AudioSourceState>,
    listState: LazyListState,
    isDragged: Boolean,
    onGrabStateChanged: (String?) -> Unit,
    onSwap: (fromPos: Int, toPos: Int) -> Unit,
    onDrop: () -> Unit,
    onToggle: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    var dragOffset by remember(source.type.id) { mutableFloatStateOf(0f) }
    val scope = rememberCoroutineScope()
    var decayJob by remember(source.type.id) { mutableStateOf<Job?>(null) }
    val latestOrder by rememberUpdatedState(localOrder)
    val latestList by rememberUpdatedState(listState)
    val latestSwap by rememberUpdatedState(onSwap)
    val latestDrop by rememberUpdatedState(onDrop)
    val latestGrab by rememberUpdatedState(onGrabStateChanged)

    val lifted = isDragged || dragOffset != 0f
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(
                color = if (lifted) {
                    MaterialTheme.colorScheme.surfaceContainerHigh
                } else {
                    Color.Transparent
                },
                shape = MaterialTheme.shapes.medium
            )
            .graphicsLayer {
                if (dragOffset != 0f) {
                    translationY = dragOffset
                    shadowElevation = 12.dp.toPx()
                }
            }
            .zIndex(if (lifted) 1f else 0f)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = PreferenceTokens.MinHeight)
                .padding(end = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .padding(start = 4.dp)
                    .size(width = 40.dp, height = 40.dp)
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.pointerInput(source.type.id) {
                        detectDragGestures(
                            onDragStart = {
                                decayJob?.cancel()
                                dragOffset = 0f
                                latestGrab(source.type.id)
                            },
                            onDragEnd = {
                                latestDrop()
                                decayJob = scope.launch {
                                    animate(dragOffset, 0f, animationSpec = tween(180)) { value, _ ->
                                        dragOffset = value
                                    }
                                }
                            },
                            onDragCancel = {
                                decayJob?.cancel()
                                dragOffset = 0f
                                latestGrab(null)
                            },
                            onDrag = { change, dragAmount ->
                                change.consume()
                                var newOffset = dragOffset + dragAmount.y
                                val order = latestOrder
                                var myPos = order.indexOfFirst { it.type.id == source.type.id }
                                if (myPos >= 0) {
                                    // Same slot-based swapping as the
                                    // dictionary rows: only the dragged
                                    // row's own size is trusted (it carries
                                    // no animateItem, so it is never
                                    // mid-animation).
                                    val slot = latestList.layoutInfo.visibleItemsInfo
                                        .find { it.key == source.type.id }
                                        ?.size?.toFloat()?.takeIf { it > 0f }
                                    if (slot != null) {
                                        while (newOffset >= slot / 2f) {
                                            if (myPos + 1 !in order.indices) break
                                            latestSwap(myPos, myPos + 1)
                                            myPos += 1
                                            newOffset -= slot
                                        }
                                        while (newOffset <= -slot / 2f) {
                                            if (myPos - 1 !in order.indices) break
                                            latestSwap(myPos, myPos - 1)
                                            myPos -= 1
                                            newOffset += slot
                                        }
                                    }
                                }
                                dragOffset = newOffset
                            }
                        )
                    }
                ) {
                    DragGrip()
                }
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 8.dp, top = 8.dp, bottom = 8.dp)
            ) {
                Text(
                    source.type.displayName,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = if (source.enabled) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
                Text(
                    source.type.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.secondaryItemAlpha()
                )
            }
            Switch(
                checked = source.enabled,
                onCheckedChange = onToggle
            )
            Spacer(Modifier.width(4.dp))
        }
    }
}

// ---------------------------------------------------------------------------
// Debug (debuggable builds only — never shown in release)
// ---------------------------------------------------------------------------

/**
 * Debug-only settings: floating window-inspector button. Additive only —
 * production settings and service behavior are untouched.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DebugSettingsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember {
        context.getSharedPreferences(SideTabAccessibilityService.PREFS_NAME, 0)
    }
    val audioManager = remember {
        (context.applicationContext as MangaJishoApp).audioManager
    }
    val audioDebugEnabled by audioManager.debugEnabled.collectAsState()
    val scope = rememberCoroutineScope()
    var inspectorEnabled by remember {
        mutableStateOf(prefs.getBoolean(SideTabAccessibilityService.KEY_DEBUG_INSPECTOR, false))
    }
    var ocrDebugCapture by remember {
        mutableStateOf(prefs.getBoolean(OcrEngineManager.KEY_OCR_DEBUG_CAPTURE, false))
    }
    var detectionCrops by remember {
        mutableStateOf(prefs.getBoolean(OcrEngineManager.KEY_DEBUG_DETECTION_CROPS, false))
    }
    var sideTabLongPress by remember {
        mutableStateOf(
            prefs.getBoolean(SideTabAccessibilityService.KEY_DEBUG_SIDE_TAB_LONG_PRESS, false)
        )
    }

    SettingsScaffold(title = "Debug", onBack = onBack) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
        ) {
            PreferenceGroupHeader("Diagnostics")
            SwitchPreferenceRow(
                title = "Window inspector button",
                subtitle = "Floating debug button over any app. Tap it to show the current window info and contents in a bottom sheet.",
                checked = inspectorEnabled,
                onCheckedChange = { enabled ->
                    inspectorEnabled = enabled
                    prefs.edit()
                        .putBoolean(SideTabAccessibilityService.KEY_DEBUG_INSPECTOR, enabled)
                        .apply()
                    SideTabAccessibilityService.instance?.setDebugInspectorVisible(enabled)
                }
            )
            SwitchPreferenceRow(
                title = "Save OCR crops",
                subtitle = "Save the exact image sent to the OCR engine to Pictures/MangaJishoDebug, to compare against a reference OCR app.",
                checked = ocrDebugCapture,
                onCheckedChange = { enabled ->
                    ocrDebugCapture = enabled
                    prefs.edit()
                        .putBoolean(OcrEngineManager.KEY_OCR_DEBUG_CAPTURE, enabled)
                        .apply()
                }
            )
            SwitchPreferenceRow(
                title = "Save text-detection crops",
                subtitle = "Save each line crop produced by the PP-OCRv5 text-detection model to Pictures/MangaJishoDebug.",
                checked = detectionCrops,
                onCheckedChange = { enabled ->
                    detectionCrops = enabled
                    prefs.edit()
                        .putBoolean(OcrEngineManager.KEY_DEBUG_DETECTION_CROPS, enabled)
                        .apply()
                }
            )
            PreferenceGroupHeader("Audio")
            SwitchPreferenceRow(
                title = "Audio debug button",
                subtitle = "Show the per-entry button that lists every audio source and its resolved recordings.",
                checked = audioDebugEnabled,
                onCheckedChange = { enabled ->
                    scope.launch { audioManager.setDebugEnabled(enabled) }
                }
            )
            PreferenceGroupHeader("Overlays")
            SwitchPreferenceRow(
                title = "Side tab long press",
                subtitle = "Long-press the side tab to see what manga reader source " +
                    "detection found. Off by default: it opens a full-screen card, " +
                    "which gets in the way of dragging the handle.",
                checked = sideTabLongPress,
                onCheckedChange = { enabled ->
                    sideTabLongPress = enabled
                    prefs.edit()
                        .putBoolean(
                            SideTabAccessibilityService.KEY_DEBUG_SIDE_TAB_LONG_PRESS,
                            enabled
                        )
                        .apply()
                    SideTabAccessibilityService.instance
                        ?.setSideTabLongPressEnabled(enabled)
                }
            )
            PreferenceActionRow {
                FilledTonalButton(
                    onClick = {
                        // The prompt is an overlay window, so the accessibility
                        // service has to be bound to show it.
                        SideTabAccessibilityService.instance?.debugShowSourcePrompt()
                            ?: Unit
                    }
                ) {
                    Text("Source prompt")
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    "Opens the Anki {source} card on its own, to check its layout, keyboard and theme. The value is not saved.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
            }
            PreferenceGroupHeader("About the contents section")
            InfoPreferenceRow(
                "Node contents come from the accessibility node tree (canRetrieveWindowContent is on). Window metadata and recent events are shown alongside."
            )
            Spacer(Modifier.height(16.dp))
        }
    }
}


