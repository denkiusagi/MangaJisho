package com.du.mangajisho.ui.settings

import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DocumentScanner
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.PictureInPicture
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.School
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.du.mangajisho.MangaJishoApp
import com.du.mangajisho.ocr.OcrEngineManager
import com.du.mangajisho.audio.AudioSourceState
import com.du.mangajisho.dictionary.DictionaryImportFailure
import com.du.mangajisho.dictionary.DictionaryKind
import com.du.mangajisho.dictionary.ImportedDictionary
import com.du.mangajisho.overlay.SideTabAccessibilityService
import com.du.mangajisho.overlay.SideTabView
import com.du.mangajisho.ui.ScreenHeader
import com.du.mangajisho.ui.settings.widgets.InfoPreferenceRow
import com.du.mangajisho.ui.settings.widgets.NavigationPreferenceRow
import com.du.mangajisho.ui.settings.widgets.PreferenceContentRow
import com.du.mangajisho.ui.settings.widgets.PreferenceGroupHeader
import com.du.mangajisho.ui.settings.widgets.PreferenceGroupSpacer
import com.du.mangajisho.ui.settings.widgets.PreferenceTokens
import com.du.mangajisho.ui.settings.widgets.RadioPreferenceRow
import com.du.mangajisho.ui.settings.widgets.SwitchPreferenceRow
import com.du.mangajisho.ui.settings.widgets.secondaryItemAlpha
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
    ANKI(
        "Anki",
        "Send words to Anki as flashcards",
        Icons.Filled.School
    ),
    AUDIO(
        "Audio",
        "Pronunciation audio sources and their priority",
        Icons.Filled.VolumeUp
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    modifier: Modifier = Modifier,
    viewModel: SettingsViewModel = viewModel(factory = SettingsViewModelFactory(LocalContext.current.applicationContext))
) {
    // Stored as a name string: rememberSaveable has no built-in saver for enums.
    var openCategory by rememberSaveable { mutableStateOf<String?>(null) }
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

    when (category) {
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
        SettingsCategory.ANKI -> AnkiSettingsScreen(onBack = goBack)
        SettingsCategory.AUDIO -> AudioSourcesScreen(onBack = goBack)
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
    content: @Composable () -> Unit
) {
    Scaffold { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(
                    top = innerPadding.calculateTopPadding(),
                    bottom = innerPadding.calculateBottomPadding()
                )
        ) {
            ScreenHeader(title = title, onBack = onBack)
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

    SettingsScaffold(title = "Dictionaries", onBack = onBack) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 16.dp),
            userScrollEnabled = !dragging
        ) {
            item(key = "import") {
                PreferenceGroupHeader(
                    title = "Yomitan .zip dictionaries",
                    subtitle = "Higher up means higher priority. The JS chip trusts a dictionary's scripts (off by default — only enable for dictionaries you trust)."
                )
                Box(modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                    FilledTonalButton(
                        onClick = {
                            openZip.launch(
                                arrayOf(
                                    "application/zip",
                                    "application/x-zip-compressed",
                                    "application/octet-stream"
                                )
                            )
                        },
                        enabled = !state.importing
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(if (state.importing) "Importing…" else "Load dictionaries (.zip)")
                    }
                }
                PreferenceGroupSpacer()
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
                            title = "Priority (top = highest)",
                            subtitle = "Drag the dotted handle to reorder. Disabled dictionaries sink to the bottom."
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
}

@Composable
private fun SectionHeader(title: String, subtitle: String) {
    PreferenceGroupHeader(title = title, subtitle = subtitle)
}

/**
 * An enabled dictionary row with a dotted drag grip. The grip can be grabbed
 * directly (no long-press): the row follows the finger while siblings animate
 * around it. Swaps apply to the screen's working order synchronously and use
 * the live layout (real item centers, so spacing/padding can't throw the math
 * off); at most one swap happens per drag event. A single manager move is
 * dispatched on release; the leftover offset then decays while the row
 * settles into its slot.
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
                                val myPos = order.indexOfFirst { it.storagePath == dict.storagePath }
                                if (myPos >= 0 && newOffset != 0f) {
                                    val dir = if (newOffset > 0) 1 else -1
                                    val neighborPos = myPos + dir
                                    if (neighborPos in order.indices) {
                                        val infos = latestList.layoutInfo.visibleItemsInfo
                                        val mine = infos.find { it.key == dict.storagePath }
                                        val neighbor = infos.find {
                                            it.key == order[neighborPos].storagePath
                                        }
                                        if (mine != null && neighbor != null) {
                                            val myCenter = mine.offset + mine.size / 2f
                                            val neighborCenter = neighbor.offset + neighbor.size / 2f
                                            val fingerCenter = myCenter + newOffset
                                            val crossed = if (dir > 0) {
                                                fingerCenter >= (myCenter + neighborCenter) / 2f
                                            } else {
                                                fingerCenter <= (myCenter + neighborCenter) / 2f
                                            }
                                            if (crossed) {
                                                latestSwap(myPos, neighborPos)
                                                // Keep the row visually glued
                                                // to the finger across the
                                                // slot change (exact distance
                                                // from the live layout).
                                                newOffset -= (neighborCenter - myCenter)
                                            }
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
            scriptsOn = scriptsOn,
            onScriptsToggle = onScriptsToggle
        )
    }
}

/** Dotted 2×4 grip affordance for the drag handle. */
@Composable
private fun DragGrip(modifier: Modifier = Modifier) {
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    Canvas(modifier.size(width = 40.dp, height = 32.dp)) {
        val dotRadius = 1.6.dp.toPx()
        val stepX = 7.dp.toPx()
        val stepY = 7.dp.toPx()
        val originX = (size.width - stepX) / 2f
        val originY = (size.height - stepY * 3) / 2f
        for (column in 0..1) {
            for (row in 0..3) {
                drawCircle(
                    color = color,
                    radius = dotRadius,
                    center = Offset(originX + column * stepX, originY + row * stepY)
                )
            }
        }
    }
}


@Composable
private fun DictionaryRowContent(
    dict: ImportedDictionary,
    dragHandle: (@Composable () -> Unit)?,
    onToggle: (Boolean) -> Unit,
    onDelete: () -> Unit,
    scriptsOn: Boolean = false,
    onScriptsToggle: (() -> Unit)? = null
) {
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
        // Per-dictionary script trust (default off): opted-in dictionaries
        // keep script-capable glossary hrefs verbatim instead of sanitized.
        // Only enable for dictionaries you trust.
        if (onScriptsToggle != null) {
            FilterChip(
                selected = scriptsOn,
                onClick = onScriptsToggle,
                label = { Text("JS") },
                modifier = Modifier.padding(end = 4.dp)
            )
        }
        IconButton(
            onClick = onDelete,
            modifier = Modifier.size(40.dp)
        ) {
            Icon(
                Icons.Filled.Delete,
                contentDescription = "Remove ${dict.name}",
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(
            checked = dict.enabled,
            onCheckedChange = onToggle
        )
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
    var dragHide by remember {
        mutableStateOf(prefs.getBoolean(SideTabAccessibilityService.KEY_POPUP_DRAG_HIDE, true))
    }
    var resizeLocked by remember {
        mutableStateOf(prefs.getBoolean(SideTabAccessibilityService.KEY_POPUP_FLOAT_LOCK, false))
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
                            icon = { SegmentedButtonDefaults.Icon(active = popupStyle == value) {} }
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
    val selected by manager.selected.collectAsState()
    val scope = rememberCoroutineScope()
    val prefs = remember {
        context.getSharedPreferences(OcrEngineManager.PREFS_NAME, 0)
    }
    var detectionEnabled by remember {
        mutableStateOf(prefs.getBoolean(OcrEngineManager.KEY_TEXT_DETECTION_ENABLED, false))
    }
    var detectionLens by remember {
        mutableStateOf(prefs.getBoolean(OcrEngineManager.KEY_TEXT_DETECTION_LENS, false))
    }
    var detectorReady by remember { mutableStateOf(manager.isTextDetectorReady()) }
    // Observable mirror of each engine's isReady (not itself observable), so
    // status lines refresh after a background warm-up finishes.
    var readyIds by remember {
        mutableStateOf(manager.engines().filter { it.isReady }.map { it.id }.toSet())
    }
    var warmingEngine by remember { mutableStateOf<String?>(null) }
    fun selectEngine(id: String) {
        manager.setSelected(id)
        val engine = manager.engineById(id)
        if (!engine.isReady && warmingEngine != id) {
            warmingEngine = id
            scope.launch {
                runCatching { engine.ensureInitialized() }
                readyIds = manager.engines().filter { it.isReady }.map { it.id }.toSet()
                warmingEngine = null
            }
        }
    }

    SettingsScaffold(title = "OCR", onBack = onBack) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
        ) {
            PreferenceGroupHeader("OCR engine")
            manager.engines().forEach { engine ->
                val warming = warmingEngine == engine.id
                val ready = engine.id in readyIds
                RadioPreferenceRow(
                    title = engine.displayName,
                    subtitle = engine.shortDescription + "\n" + when {
                        ready -> "Loaded and ready"
                        warming -> "Loading…"
                        else -> "Loads on first use"
                    },
                    selected = selected == engine.id,
                    onClick = { selectEngine(engine.id) }
                )
            }
            val details = when (selected) {
                OcrEngineManager.ENGINE_LENS -> listOf(
                    "Model" to "Google Lens (cloud, no on-device model)",
                    "Runtime" to "HTTPS upload, ~1s per lookup",
                    "Text" to "Japanese + others (horizontal and vertical)"
                )
                OcrEngineManager.ENGINE_BABERU -> listOf(
                    "Model" to "Baberu OCR (115M, vision_int4 + int8 decoders, ~121 MB bundled)",
                    "Runtime" to "ONNX Runtime, CPU",
                    "Text" to "Japanese, Chinese, English (horizontal and vertical)"
                )
                else -> listOf(
                    "Model" to "manga-ocr-mobile (v1_fp16), bundled with the app",
                    "Runtime" to "LiteRT, CPU",
                    "Text" to "Japanese (horizontal and vertical)"
                )
            }
            PreferenceGroupHeader("Active engine")
            InfoPreferenceRow(details.joinToString("\n") { "${it.first}: ${it.second}" })
            PreferenceGroupHeader("Text detection")
            SwitchPreferenceRow(
                title = "Text detection (PP-OCRv5)",
                subtitle = run {
                    val status = when {
                        !detectionEnabled -> "Off"
                        detectorReady -> "Model loaded"
                        else -> "Model loads on first use"
                    }
                    "Detect text lines first, then send each line to the OCR engine " +
                        "separately. Helps models that expect a single line.\n$status"
                },
                checked = detectionEnabled,
                onCheckedChange = { enabled ->
                    detectionEnabled = enabled
                    prefs.edit()
                        .putBoolean(
                            OcrEngineManager.KEY_TEXT_DETECTION_ENABLED, enabled
                        )
                        .apply()
                    if (enabled && !detectorReady) {
                        scope.launch {
                            runCatching { manager.ensureTextDetectorReady() }
                            detectorReady = manager.isTextDetectorReady()
                        }
                    }
                }
            )
            SwitchPreferenceRow(
                title = "Use with Google Lens",
                subtitle = "Google Lens already detects text lines, so this is usually unnecessary.",
                checked = detectionLens,
                enabled = detectionEnabled,
                onCheckedChange = { enabled ->
                    detectionLens = enabled
                    prefs.edit()
                        .putBoolean(
                            OcrEngineManager.KEY_TEXT_DETECTION_LENS, enabled
                        )
                        .apply()
                }
            )
            val online = selected == OcrEngineManager.ENGINE_LENS
            PreferenceGroupHeader(if (online) "Online OCR" else "On-device OCR")
            InfoPreferenceRow(
                if (online) {
                    "Each lookup uploads the selected region to Google Lens " +
                        "and needs an internet connection."
                } else {
                    "Recognition runs fully offline on your device."
                }
            )
            Spacer(Modifier.height(16.dp))
        }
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

            PreferenceContentRow(
                title = "Handle size",
                subtitle = "${tabSizeDp.roundToInt()} dp"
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

            PreferenceGroupHeader("Handle position")
            InfoPreferenceRow(
                "Drag the side tab to move it along either edge. Drag it to the top " +
                    "middle and drop it on the X to turn the side tab off. Reset returns " +
                    "it to the middle of the right edge."
            )
            Box(modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                OutlinedButton(
                    onClick = {
                        prefs.edit()
                            .remove(SideTabAccessibilityService.KEY_SIDE_TAB_EDGE)
                            .remove(SideTabAccessibilityService.KEY_SIDE_TAB_Y)
                            .apply()
                        // Re-create the tab so the default position applies now.
                        SideTabAccessibilityService.instance?.let { service ->
                            service.setSideTabVisible(false)
                            if (sideTabEnabled) service.setSideTabVisible(true)
                        }
                    }
                ) {
                    Icon(Icons.Filled.Refresh, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Reset handle position")
                }
            }

            PreferenceGroupHeader("Quick settings")
            InfoPreferenceRow(
                "Add the \"Side tab\" tile to your Quick Settings panel (drop down the " +
                    "notification shade, tap the edit/pencil button, then drag the tile in) " +
                    "to toggle the side tab without opening the app."
            )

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
@Composable
private fun AudioSourcesScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val audioManager = remember {
        (context.applicationContext as MangaJishoApp).audioManager
    }
    val sources by audioManager.sources.collectAsState()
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
            item(key = "about") {
                PreferenceGroupHeader(
                    title = "Pronunciation audio",
                    subtitle = "Higher up means higher priority. The play button and Anki {audio} use the first source with a recording."
                )
                PreferenceGroupSpacer()
            }
            item(key = "priority-header") {
                PreferenceGroupHeader(
                    title = "Priority (top = highest)",
                    subtitle = "Drag the dotted handle to reorder"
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
        }
    }
}

/**
 * An audio source row with the same dotted drag grip and compact switch as a
 * dictionary row (no delete action — the four sources are fixed).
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
                                val myPos = order.indexOfFirst { it.type.id == source.type.id }
                                if (myPos >= 0 && newOffset != 0f) {
                                    val dir = if (newOffset > 0) 1 else -1
                                    val neighborPos = myPos + dir
                                    if (neighborPos in order.indices) {
                                        val infos = latestList.layoutInfo.visibleItemsInfo
                                        val mine = infos.find { it.key == source.type.id }
                                        val neighbor = infos.find {
                                            it.key == order[neighborPos].type.id
                                        }
                                        if (mine != null && neighbor != null) {
                                            val myCenter = mine.offset + mine.size / 2f
                                            val neighborCenter = neighbor.offset + neighbor.size / 2f
                                            val fingerCenter = myCenter + newOffset
                                            val crossed = if (dir > 0) {
                                                fingerCenter >= (myCenter + neighborCenter) / 2f
                                            } else {
                                                fingerCenter <= (myCenter + neighborCenter) / 2f
                                            }
                                            if (crossed) {
                                                latestSwap(myPos, neighborPos)
                                                newOffset -= (neighborCenter - myCenter)
                                            }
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
    var inspectorEnabled by remember {
        mutableStateOf(prefs.getBoolean(SideTabAccessibilityService.KEY_DEBUG_INSPECTOR, false))
    }
    var ocrDebugCapture by remember {
        mutableStateOf(prefs.getBoolean(OcrEngineManager.KEY_OCR_DEBUG_CAPTURE, false))
    }
    var detectionCrops by remember {
        mutableStateOf(prefs.getBoolean(OcrEngineManager.KEY_DEBUG_DETECTION_CROPS, false))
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
            PreferenceGroupHeader("About the contents section")
            InfoPreferenceRow(
                "Node contents come from the accessibility node tree (canRetrieveWindowContent is on). Window metadata and recent events are shown alongside."
            )
            Spacer(Modifier.height(16.dp))
        }
    }
}


