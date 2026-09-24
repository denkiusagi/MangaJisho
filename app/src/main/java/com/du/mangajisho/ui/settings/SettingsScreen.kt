package com.du.mangajisho.ui.settings

import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Book
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DocumentScanner
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.PictureInPicture
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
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
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.du.mangajisho.MangaJishoApp
import com.du.mangajisho.dictionary.DictionaryImportFailure
import com.du.mangajisho.dictionary.DictionaryKind
import com.du.mangajisho.dictionary.ImportedDictionary
import com.du.mangajisho.overlay.SideTabAccessibilityService
import com.du.mangajisho.overlay.SideTabView
import kotlin.math.roundToInt

private enum class SettingsCategory(
    val title: String,
    val subtitle: String,
    val icon: ImageVector
) {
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
        "On-device Japanese text recognition",
        Icons.Filled.DocumentScanner
    ),
    OVERLAY(
        "OCR overlay",
        "Side tab handle and screen selection",
        Icons.Filled.Layers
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
    val category = openCategory?.let { name ->
        runCatching { SettingsCategory.valueOf(name) }.getOrNull()
    }
    val goBack = { openCategory = null }

    when (category) {
        null -> SettingsRoot(
            modifier = modifier,
            onOpen = { openCategory = it.name }
        )
        SettingsCategory.DICTIONARIES -> DictionariesScreen(
            viewModel = viewModel,
            onBack = goBack
        )
        SettingsCategory.POPUP -> PopupDictionaryScreen(onBack = goBack)
        SettingsCategory.OCR -> OcrSettingsScreen(onBack = goBack)
        SettingsCategory.OVERLAY -> OverlaySettingsScreen(onBack = goBack)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsRoot(
    modifier: Modifier = Modifier,
    onOpen: (SettingsCategory) -> Unit
) {
    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = { TopAppBar(title = { Text("Settings") }) }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            SettingsCategory.entries.forEach { category ->
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    onClick = { onOpen(category) }
                ) {
                    ListItem(
                        headlineContent = { Text(category.title) },
                        supportingContent = { Text(category.subtitle) },
                        leadingContent = {
                            Icon(category.icon, contentDescription = null)
                        },
                        trailingContent = {
                            Icon(
                                Icons.Filled.KeyboardArrowRight,
                                contentDescription = null
                            )
                        }
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsScaffold(
    title: String,
    onBack: () -> Unit,
    content: @Composable (PaddingValues) -> Unit
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back"
                        )
                    }
                }
            )
        },
        content = content
    )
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

    val enabled = remember(state.dictionaries) {
        state.dictionaries.filter { it.enabled }
    }
    val disabled = remember(state.dictionaries) {
        state.dictionaries.filterNot { it.enabled }
    }
    // First index of the enabled (priority) block. The manager keeps disabled
    // entries sunk at the bottom, so this is normally 0.
    val baseIndex = remember(state.dictionaries) {
        state.dictionaries.indexOfFirst { it.enabled }.coerceAtLeast(0)
    }

    SettingsScaffold(title = "Dictionaries", onBack = onBack) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            userScrollEnabled = !dragging
        ) {
            item(key = "import") {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp)) {
                        Text(
                            "Yomitan .zip dictionaries",
                            style = MaterialTheme.typography.titleMedium
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "Higher up means higher priority.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(12.dp))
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
                }
            }

            val progress = state.importProgress
            if (state.importing || (progress != null && progress.total > 0)) {
                item(key = "progress") {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            val current = progress?.currentZip ?: "dictionary"
                            val fraction = if (progress != null && progress.total > 0) {
                                ((progress.completed + progress.fraction) / progress.total)
                                    .coerceIn(0f, 1f)
                            } else {
                                0f
                            }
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
            }

            if (state.error != null) {
                item(key = "error") {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.errorContainer
                        )
                    ) {
                        Text(
                            "Error: ${state.error}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.padding(16.dp)
                        )
                    }
                }
            }

            if (state.importFailures.isNotEmpty()) {
                item(key = "failures-header") {
                    Text(
                        "Some files could not be imported. Tap a row to dismiss.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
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
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.width(20.dp).height(20.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Loading dictionaries…", style = MaterialTheme.typography.bodyMedium)
                    }
                }
            } else if (state.dictionaries.isEmpty()) {
                item(key = "empty") {
                    Text(
                        "No dictionaries installed yet.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                if (enabled.isNotEmpty()) {
                    item(key = "enabled-header") {
                        SectionHeader(
                            title = "Priority (top = highest)",
                            subtitle = "Long-press the handle and drag to reorder"
                        )
                    }
                    items(enabled, key = { it.storagePath }) { dict ->
                        // Absolute index in the full list, refreshed from the
                        // latest state on every recomposition.
                        val absoluteIndex = state.dictionaries.indexOfFirst { item ->
                            item.storagePath == dict.storagePath
                        }
                        val isDragged = dict.storagePath == draggedPath
                        DraggableDictionaryRow(
                            dict = dict,
                            absoluteIndex = absoluteIndex,
                            indexRange = baseIndex..(baseIndex + enabled.size - 1),
                            isDragged = isDragged,
                            onReorder = viewModel::reorder,
                            onDragStateChanged = { path -> draggedPath = path },
                            onCommit = viewModel::commitOrder,
                            onToggle = { viewModel.setEnabled(dict.storagePath, it) },
                            onDelete = { pendingDelete = dict },
                            // The dragged row follows the finger via a manual
                            // offset: give it no placement animation, or it
                            // jumps on every swap. Siblings keep animating.
                            modifier = if (isDragged) Modifier else Modifier.animateItem()
                        )
                    }
                }

                if (disabled.isNotEmpty()) {
                    item(key = "disabled-header") {
                        SectionHeader(
                            title = "Disabled",
                            subtitle = "Turn one back on to return it to the priority list"
                        )
                    }
                    items(disabled, key = { it.storagePath }) { dict ->
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .animateItem()
                        ) {
                            DictionaryRowContent(
                                dict = dict,
                                dragHandle = null,
                                onToggle = { viewModel.setEnabled(dict.storagePath, it) },
                                onDelete = { pendingDelete = dict }
                            )
                        }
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
}

@Composable
private fun SectionHeader(title: String, subtitle: String) {
    Column {
        Text(
            title,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/**
 * An enabled dictionary row with a long-press drag handle. Dragging past half
 * an item height swaps with the neighbour (clamped to the enabled block);
 * the new order is committed (and the query rebuilt) once the finger lifts.
 */
@Composable
private fun DraggableDictionaryRow(
    dict: ImportedDictionary,
    absoluteIndex: Int,
    indexRange: IntRange,
    isDragged: Boolean,
    onReorder: (from: Int, to: Int) -> Unit,
    onDragStateChanged: (String?) -> Unit,
    onCommit: () -> Unit,
    onToggle: (Boolean) -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier
) {
    var dragOffset by remember(dict.storagePath) { mutableFloatStateOf(0f) }
    var rowHeightPx by remember(dict.storagePath) { mutableIntStateOf(0) }
    // Where the dragged row is assumed to be. Drag events arrive faster than
    // recomposition, so track swaps locally instead of waiting for the state
    // to round-trip; resynced from props whenever a drag starts.
    var assumedIndex by remember(dict.storagePath) { mutableIntStateOf(absoluteIndex) }
    val latestAbsolute by rememberUpdatedState(absoluteIndex)
    val latestReorder by rememberUpdatedState(onReorder)
    val latestCommit by rememberUpdatedState(onCommit)
    val latestDragState by rememberUpdatedState(onDragStateChanged)

    Card(
        modifier = modifier
            .fillMaxWidth()
            .onSizeChanged { rowHeightPx = it.height }
            .graphicsLayer {
                if (isDragged) {
                    translationY = dragOffset
                    shadowElevation = 12.dp.toPx()
                }
            }
            .zIndex(if (isDragged) 1f else 0f)
    ) {
        DictionaryRowContent(
            dict = dict,
            dragHandle = {
                Icon(
                    Icons.Filled.DragHandle,
                    contentDescription = "Drag to reorder",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.pointerInput(dict.storagePath) {
                        detectDragGesturesAfterLongPress(
                            onDragStart = {
                                assumedIndex = latestAbsolute
                                dragOffset = 0f
                                latestDragState(dict.storagePath)
                            },
                            onDragEnd = {
                                dragOffset = 0f
                                latestDragState(null)
                                latestCommit()
                            },
                            onDragCancel = {
                                dragOffset = 0f
                                latestDragState(null)
                            },
                            onDrag = { change, dragAmount ->
                                change.consume()
                                // absoluteIndex is stale inside an active
                                // gesture; read the prop fresh via closure is
                                // impossible, so rely on assumedIndex.
                                var newOffset = dragOffset + dragAmount.y
                                var shift = 0
                                val step = rowHeightPx.coerceAtLeast(1)
                                while (newOffset > step / 2f && assumedIndex + shift < indexRange.last) {
                                    newOffset -= step
                                    shift++
                                }
                                while (newOffset < -step / 2f && assumedIndex + shift > indexRange.first) {
                                    newOffset += step
                                    shift--
                                }
                                if (shift != 0) {
                                    latestReorder(assumedIndex, assumedIndex + shift)
                                    assumedIndex += shift
                                }
                                dragOffset = newOffset
                            }
                        )
                    }
                )
            },
            onToggle = onToggle,
            onDelete = onDelete
        )
    }
}

@Composable
private fun DictionaryRowContent(
    dict: ImportedDictionary,
    dragHandle: (@Composable () -> Unit)?,
    onToggle: (Boolean) -> Unit,
    onDelete: () -> Unit
) {
    ListItem(
        headlineContent = {
            Text(
                dict.name,
                color = if (dict.enabled) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }
            )
        },
        supportingContent = { Text(kindLabel(dict.kind)) },
        leadingContent = dragHandle,
        trailingContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onDelete) {
                    Icon(
                        Icons.Filled.Delete,
                        contentDescription = "Remove ${dict.name}",
                        tint = MaterialTheme.colorScheme.error
                    )
                }
                Switch(checked = dict.enabled, onCheckedChange = onToggle)
            }
        }
    )
}

private fun kindLabel(kind: DictionaryKind): String = when (kind) {
    DictionaryKind.TERM -> "Terms"
    DictionaryKind.FREQUENCY -> "Frequency"
    DictionaryKind.PITCH -> "Pitch accent"
}

@Composable
private fun ImportFailureRow(
    failure: DictionaryImportFailure,
    onDismiss: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer
        ),
        onClick = onDismiss
    ) {
        ListItem(
            headlineContent = {
                Text(
                    failure.fileName,
                    color = MaterialTheme.colorScheme.onErrorContainer
                )
            },
            supportingContent = {
                Text(
                    failure.reason,
                    color = MaterialTheme.colorScheme.onErrorContainer
                )
            },
            leadingContent = {
                Icon(
                    Icons.Filled.ErrorOutline,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onErrorContainer
                )
            },
            trailingContent = {
                Icon(
                    Icons.Filled.Close,
                    contentDescription = "Dismiss",
                    tint = MaterialTheme.colorScheme.onErrorContainer
                )
            }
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

    SettingsScaffold(title = "Popup dictionary", onBack = onBack) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        "Popup style",
                        style = MaterialTheme.typography.titleMedium
                    )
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
                    Text(
                        options.first { it.first == popupStyle }.second.second,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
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
    val engineReady = remember {
        (context.applicationContext as MangaJishoApp).ocrEngine.isReady
    }

    SettingsScaffold(title = "OCR", onBack = onBack) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        "On-device manga OCR",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(
                        "manga-ocr-mobile (v1_fp16), bundled with the app. " +
                            "Recognition runs fully offline on your device.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Card(modifier = Modifier.fillMaxWidth()) {
                Column {
                    ListItem(
                        headlineContent = { Text("Engine status") },
                        supportingContent = {
                            Text(
                                if (engineReady) {
                                    "Loaded and ready"
                                } else {
                                    "Loads on first use"
                                }
                            )
                        }
                    )
                    HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                    ListItem(
                        headlineContent = { Text("Runtime") },
                        supportingContent = { Text("LiteRT, CPU") }
                    )
                    HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                    ListItem(
                        headlineContent = { Text("Text") },
                        supportingContent = { Text("Japanese (horizontal and vertical)") }
                    )
                }
            }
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

    SettingsScaffold(title = "OCR overlay", onBack = onBack) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Card(modifier = Modifier.fillMaxWidth()) {
                ListItem(
                    headlineContent = { Text("Side tab") },
                    supportingContent = {
                        Text(
                            when {
                                !sideTabEnabled -> "Hidden"
                                !accessibilityEnabled -> "Turned on, but accessibility is off — it won't show"
                                else -> "Visible on screen edge"
                            }
                        )
                    },
                    trailingContent = {
                        Switch(
                            checked = sideTabEnabled,
                            onCheckedChange = { enabled ->
                                sideTabEnabled = enabled
                                prefs.edit()
                                    .putBoolean(SideTabAccessibilityService.KEY_SIDE_TAB, enabled)
                                    .apply()
                                SideTabAccessibilityService.instance?.setSideTabVisible(enabled)
                            }
                        )
                    }
                )
            }

            if (!accessibilityEnabled) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.secondaryContainer
                    )
                ) {
                    Column(Modifier.padding(16.dp)) {
                        Text(
                            "Accessibility permission",
                            style = MaterialTheme.typography.titleMedium
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "Enable the accessibility permission to let the side tab appear over other apps.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                        Spacer(Modifier.height(8.dp))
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
            }

            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "Handle size",
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            "${tabSizeDp.roundToInt()} dp",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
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
            }

            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Text(
                        "Handle position",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Drag the side tab to move it. Reset returns it to the middle of the right edge.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(8.dp))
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
            }
        }
    }
}
