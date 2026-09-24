package com.du.mangajisho.ui.settings

import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.du.mangajisho.dictionary.DictionaryImportFailure
import com.du.mangajisho.dictionary.DictionaryKind
import com.du.mangajisho.dictionary.ImportedDictionary
import com.du.mangajisho.overlay.SideTabAccessibilityService

@Composable
fun SettingsScreen(
    modifier: Modifier = Modifier,
    viewModel: SettingsViewModel = viewModel(factory = SettingsViewModelFactory(LocalContext.current.applicationContext))
) {
    val context = LocalContext.current
    val prefs = remember {
        context.getSharedPreferences(SideTabAccessibilityService.PREFS_NAME, 0)
    }
    var sideTabEnabled by remember { mutableStateOf(prefs.getBoolean(SideTabAccessibilityService.KEY_SIDE_TAB, false)) }
    var accessibilityEnabled by remember { mutableStateOf(SideTabAccessibilityService.isEnabled(context)) }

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

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
    ) {
        Text("Settings", style = MaterialTheme.typography.headlineMedium)
        Spacer(Modifier.height(16.dp))
        HorizontalDivider()
        Spacer(Modifier.height(8.dp))

        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text("Side tab", style = MaterialTheme.typography.titleMedium)
                Text(
                    when {
                        !sideTabEnabled -> "Hidden"
                        !accessibilityEnabled -> "Turned on, but accessibility is off — it won't show"
                        else -> "Visible on screen edge"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.width(16.dp))
            Switch(
                checked = sideTabEnabled,
                onCheckedChange = { enabled ->
                    sideTabEnabled = enabled
                    prefs.edit().putBoolean(SideTabAccessibilityService.KEY_SIDE_TAB, enabled).apply()
                    SideTabAccessibilityService.instance?.setSideTabVisible(enabled)
                }
            )
        }

        if (!accessibilityEnabled) {
            Spacer(Modifier.height(8.dp))
            Text(
                "Enable the accessibility permission to let the side tab appear over other apps.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(4.dp))
            Text(
                "Open accessibility settings",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(vertical = 4.dp).clickable {
                    context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                }
            )
        }

        Spacer(Modifier.height(24.dp))
        Text("Dictionary popup", style = MaterialTheme.typography.headlineMedium)
        Spacer(Modifier.height(4.dp))
        Text(
            "How OCR results are shown.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(8.dp))

        var popupStyle by remember {
            mutableStateOf(
                prefs.getString(
                    SideTabAccessibilityService.KEY_POPUP_STYLE,
                    SideTabAccessibilityService.POPUP_STYLE_FLOATING
                ) ?: SideTabAccessibilityService.POPUP_STYLE_FLOATING
            )
        }
        PopupStyleOption(
            label = "Floating window",
            description = "Draggable popup near your selection",
            selected = popupStyle == SideTabAccessibilityService.POPUP_STYLE_FLOATING,
            onClick = {
                popupStyle = SideTabAccessibilityService.POPUP_STYLE_FLOATING
                prefs.edit()
                    .putString(SideTabAccessibilityService.KEY_POPUP_STYLE, SideTabAccessibilityService.POPUP_STYLE_FLOATING)
                    .apply()
            }
        )
        PopupStyleOption(
            label = "Bottom sheet",
            description = "Full-width sheet at the bottom of the screen",
            selected = popupStyle == SideTabAccessibilityService.POPUP_STYLE_BOTTOM_SHEET,
            onClick = {
                popupStyle = SideTabAccessibilityService.POPUP_STYLE_BOTTOM_SHEET
                prefs.edit()
                    .putString(SideTabAccessibilityService.KEY_POPUP_STYLE, SideTabAccessibilityService.POPUP_STYLE_BOTTOM_SHEET)
                    .apply()
            }
        )

        Spacer(Modifier.height(24.dp))
        Text("Dictionaries", style = MaterialTheme.typography.headlineMedium)
        Spacer(Modifier.height(4.dp))
        Text(
            "Import Yomitan .zip dictionaries and set their priority. Drag handles adjust the order — higher up means higher priority.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(12.dp))

        DictionaryManagerSection(viewModel)

        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun DictionaryManagerSection(viewModel: SettingsViewModel) {
    val state by viewModel.uiState.collectAsState()
    var pendingDelete by remember { mutableStateOf<ImportedDictionary?>(null) }

    val openZip = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) viewModel.importZip(uris)
    }

    OutlinedButton(
        onClick = {
            openZip.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream"))
        },
        enabled = !state.importing
    ) {
        Icon(Icons.Filled.Add, contentDescription = null)
        Spacer(Modifier.width(8.dp))
        Text(if (state.importing) "Importing…" else "Load dictionaries (.zip)")
    }

    val progress = state.importProgress
    if (state.importing || (progress != null && progress.total > 0)) {
        Spacer(Modifier.height(12.dp))
        Column {
            val current = progress?.currentZip ?: "dictionary"
            val fraction = if (progress != null && progress.total > 0) {
                ((progress.completed + progress.fraction) / progress.total).coerceIn(0f, 1f)
            } else {
                0f
            }
            val percent = (fraction * 100).toInt()
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Importing \"$current\"… $percent%",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.height(8.dp))
            LinearProgressIndicator(
                progress = { fraction },
                modifier = Modifier.fillMaxWidth()
            )
        }
    }

    if (state.error != null) {
        Spacer(Modifier.height(8.dp))
        Text(
            "Error: ${state.error}",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error
        )
    }

    if (state.importFailures.isNotEmpty()) {
        Spacer(Modifier.height(8.dp))
        Column {
            Text(
                "Some files could not be imported. Tap a row to dismiss.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(4.dp))
            state.importFailures.forEach { failure ->
                ImportFailureRow(
                    failure = failure,
                    onDismiss = { viewModel.dismissImportFailure(failure.fileName) }
                )
            }
        }
    }

    Spacer(Modifier.height(12.dp))

    if (state.loading && state.dictionaries.isEmpty()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.width(20.dp).height(20.dp))
            Spacer(Modifier.width(8.dp))
            Text("Loading dictionaries…", style = MaterialTheme.typography.bodyMedium)
        }
    } else if (state.dictionaries.isEmpty()) {
        Text(
            "No dictionaries installed yet.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    } else {
        Column {
            Text(
                "Priority (top = highest)",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(4.dp))
            state.dictionaries.forEach { dict ->
                DictionaryRow(
                    dict = dict,
                    isFirst = dict == state.dictionaries.first(),
                    isLast = dict == state.dictionaries.last(),
                    onToggle = { enabled -> viewModel.setEnabled(dict.storagePath, enabled) },
                    onMoveUp = { viewModel.moveUp(dict.storagePath) },
                    onMoveDown = { viewModel.moveDown(dict.storagePath) },
                    onDelete = { pendingDelete = dict }
                )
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
private fun ImportFailureRow(
    failure: DictionaryImportFailure,
    onDismiss: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onDismiss)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            Icons.Filled.ErrorOutline,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.error
        )
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text(
                failure.fileName,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.error
            )
            Text(
                failure.reason,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Icon(
            Icons.Filled.Close,
            contentDescription = "Dismiss",
            tint = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun DictionaryRow(
    dict: ImportedDictionary,
    isFirst: Boolean,
    isLast: Boolean,
    onToggle: (Boolean) -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onDelete: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                dict.name,
                style = MaterialTheme.typography.titleSmall,
                color = if (dict.enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                kindLabel(dict.kind),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        IconButton(onClick = onMoveUp, enabled = !isFirst) {
            Icon(Icons.Filled.KeyboardArrowUp, contentDescription = "Move up")
        }
        IconButton(onClick = onMoveDown, enabled = !isLast) {
            Icon(Icons.Filled.KeyboardArrowDown, contentDescription = "Move down")
        }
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

private fun kindLabel(kind: DictionaryKind): String = when (kind) {
    DictionaryKind.TERM -> "Terms"
    DictionaryKind.FREQUENCY -> "Frequency"
    DictionaryKind.PITCH -> "Pitch accent"
}

@Composable
private fun PopupStyleOption(
    label: String,
    description: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                label,
                style = MaterialTheme.typography.titleMedium,
                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
            )
            Text(
                description,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (selected) {
            Icon(
                Icons.Filled.CheckCircle,
                contentDescription = "Selected",
                tint = MaterialTheme.colorScheme.primary
            )
        }
    }
}