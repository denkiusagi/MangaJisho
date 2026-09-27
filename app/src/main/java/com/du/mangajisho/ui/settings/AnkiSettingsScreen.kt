package com.du.mangajisho.ui.settings

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.du.mangajisho.MangaJishoApp
import com.du.mangajisho.anki.AddNoteIcon
import com.du.mangajisho.anki.AnkiBackendKind
import com.du.mangajisho.anki.AnkiCardFormat
import com.du.mangajisho.anki.AnkiField
import com.du.mangajisho.anki.AnkiSettings
import com.du.mangajisho.anki.backend.AnkiDroidBackend
import com.du.mangajisho.anki.CardFormatType
import com.du.mangajisho.anki.DisplayTagsAndFlags
import com.du.mangajisho.anki.DuplicateBehavior
import com.du.mangajisho.anki.DuplicateScope
import com.du.mangajisho.anki.NoteGuiMode
import com.du.mangajisho.anki.OverwriteMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Anki settings sub-menu (Settings → Anki). Sections mirror the plan's Phase 1
 * settings: Connection, Card formats (≤5, deck/model pickers fed by the live
 * backend, per-field `{marker}` templates + overwrite mode), Duplicates, Tags,
 * Advanced. Everything persists through `AnkiManager.updateSettings`.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AnkiSettingsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val manager = remember {
        (context.applicationContext as MangaJishoApp).ankiManager
    }
    val settings by manager.settings.collectAsState()
    val status by manager.status.collectAsState()
    val scope = rememberCoroutineScope()

    var decks by remember { mutableStateOf<List<String>?>(null) }
    var models by remember { mutableStateOf<List<String>?>(null) }
    var modelFields by remember { mutableStateOf<Map<String, List<String>>>(emptyMap()) }
    var listsLoading by remember { mutableStateOf(false) }
    var listsError by remember { mutableStateOf<String?>(null) }

    fun refreshLists() {
        scope.launch {
            listsLoading = true
            listsError = null
            try {
                decks = manager.getDecks()
                models = manager.getModels()
            } catch (e: Exception) {
                listsError = e.message
            } finally {
                listsLoading = false
            }
        }
    }

    fun refreshFields(model: String) {
        if (model.isBlank() || modelFields.containsKey(model)) return
        scope.launch {
            try {
                modelFields = modelFields + (model to manager.getModelFields(model))
            } catch (_: Exception) {
            }
        }
    }

    fun update(next: AnkiSettings) = manager.updateSettings(next)

    // Card setup lives behind its own sub-screen so the Anki menu stays short.
    var showCardSetup by rememberSaveable { mutableStateOf(false) }
    BackHandler(enabled = showCardSetup) { showCardSetup = false }
    var showTemplates by rememberSaveable { mutableStateOf(false) }
    BackHandler(enabled = showTemplates) { showTemplates = false }
    var showScreenshot by rememberSaveable { mutableStateOf(false) }
    BackHandler(enabled = showScreenshot) { showScreenshot = false }

    // Decks/models always refresh when this page opens and whenever the
    // backend switches (each backend has its own deck/model space).
    LaunchedEffect(settings.backend) { refreshLists() }

    if (showTemplates) {
        TemplateScreen(
            settings = settings,
            defaultSource = manager.fieldTemplateSource(),
            onValidate = manager::validateTemplate,
            onUpdate = ::update,
            onBack = { showTemplates = false }
        )
        return
    }

    if (showScreenshot) {
        ScreenshotScreen(
            settings = settings,
            onUpdate = ::update,
            onBack = { showScreenshot = false }
        )
        return
    }

    if (showCardSetup) {
        CardSetupScreen(
            settings = settings,
            decks = decks,
            models = models,
            modelFields = modelFields,
            listsLoading = listsLoading,
            listsError = listsError,
            onUpdate = ::update,
            onRefreshLists = ::refreshLists,
            onRefreshFields = ::refreshFields,
            onBack = { showCardSetup = false }
        )
        return
    }

    SettingsScaffoldLocal(title = "Anki", onBack = onBack) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Enable + connection ------------------------------------------------
            Card(modifier = Modifier.fillMaxWidth()) {
                Column {
                    ListItem(
                        headlineContent = { Text("Enable Anki integration") },
                        supportingContent = { Text("Show add buttons in dictionary results") },
                        trailingContent = {
                            Switch(
                                checked = settings.enable,
                                onCheckedChange = { update(settings.copy(enable = it)) }
                            )
                        }
                    )
                    HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text("Backend", style = MaterialTheme.typography.titleSmall)
                        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                            val options = listOf(
                                AnkiBackendKind.ANKIDROID to "AnkiDroid",
                                AnkiBackendKind.ANKICONNECT to "AnkiConnect"
                            )
                            options.forEachIndexed { index, (value, label) ->
                                SegmentedButton(
                                    selected = settings.backend == value,
                                    onClick = { update(settings.copy(backend = value)) },
                                    shape = SegmentedButtonDefaults.itemShape(index, options.size),
                                    icon = { SegmentedButtonDefaults.Icon(settings.backend == value) {} }
                                ) {
                                    Text(label, maxLines = 1)
                                }
                            }
                        }
                        if (settings.backend != AnkiBackendKind.ANKIDROID) {
                            OutlinedTextField(
                                value = settings.server,
                                onValueChange = { update(settings.copy(server = it)) },
                                label = { Text("AnkiConnect server") },
                                placeholder = { Text("http://127.0.0.1:8765") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            var showKey by remember { mutableStateOf(false) }
                            OutlinedTextField(
                                value = settings.apiKey,
                                onValueChange = { update(settings.copy(apiKey = it)) },
                                label = { Text("API key (optional)") },
                                singleLine = true,
                                visualTransformation = if (showKey) {
                                    VisualTransformation.None
                                } else {
                                    PasswordVisualTransformation()
                                },
                                trailingIcon = {
                                    OutlinedButton(onClick = { showKey = !showKey }) {
                                        Text(if (showKey) "Hide" else "Show")
                                    }
                                },
                                modifier = Modifier.fillMaxWidth()
                            )
                        } else {
                            AnkiDroidAccessRow()
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            FilledTonalButton(
                                onClick = { scope.launch { manager.testConnection() } },
                                enabled = !status.checking
                            ) {
                                Text(if (status.checking) "Testing…" else "Test connection")
                            }
                            Spacer(Modifier.width(8.dp))
                            Text(
                                status.message
                                    ?: if (status.connected) "Connected" else "Not tested",
                                style = MaterialTheme.typography.bodySmall,
                                color = if (status.connected) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                        }
                    }
                }
            }

            // Card setup (sub-screen) ------------------------------------------------
            Card(
                modifier = Modifier.fillMaxWidth(),
                onClick = { showCardSetup = true }
            ) {
                ListItem(
                    headlineContent = { Text("Card setup") },
                    supportingContent = {
                        Text(
                            "${settings.cardFormats.size} format${if (settings.cardFormats.size == 1) "" else "s"} — " +
                                "decks, models, fields and overwrite rules"
                        )
                    },
                    trailingContent = {
                        Icon(
                            Icons.Filled.KeyboardArrowRight,
                            contentDescription = null
                        )
                    }
                )
            }

            // Field templates (sub-screen) -------------------------------------------
            Card(
                modifier = Modifier.fillMaxWidth(),
                onClick = { showTemplates = true }
            ) {
                ListItem(
                    headlineContent = { Text("Field templates") },
                    supportingContent = {
                        Text(
                            if (settings.fieldTemplate.isBlank()) {
                                "Yomitan default Handlebars source"
                            } else {
                                "Custom Handlebars source"
                            }
                        )
                    },
                    trailingContent = {
                        Icon(
                            Icons.Filled.KeyboardArrowRight,
                            contentDescription = null
                        )
                    }
                )
            }

            // Screenshot (sub-screen) -----------------------------------------------
            Card(
                modifier = Modifier.fillMaxWidth(),
                onClick = { showScreenshot = true }
            ) {
                ListItem(
                    headlineContent = { Text("Screenshot") },
                    supportingContent = {
                        Text(screenshotSummary(settings))
                    },
                    trailingContent = {
                        Icon(
                            Icons.Filled.KeyboardArrowRight,
                            contentDescription = null
                        )
                    }
                )
            }

            // Duplicates ------------------------------------------------------------
            Card(modifier = Modifier.fillMaxWidth()) {
                Column {
                    ListItem(
                        headlineContent = { Text("Check for duplicates") },
                        trailingContent = {
                            Switch(
                                checked = settings.checkForDuplicates,
                                onCheckedChange = { update(settings.copy(checkForDuplicates = it)) }
                            )
                        }
                    )
                    HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text("Duplicate scope", style = MaterialTheme.typography.titleSmall)
                        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                            val options = listOf(
                                DuplicateScope.COLLECTION to "Collection",
                                DuplicateScope.DECK to "Deck",
                                DuplicateScope.DECK_ROOT to "Deck root"
                            )
                            options.forEachIndexed { index, (value, label) ->
                                SegmentedButton(
                                    selected = settings.duplicateScope == value,
                                    onClick = { update(settings.copy(duplicateScope = value)) },
                                    shape = SegmentedButtonDefaults.itemShape(index, options.size),
                                    icon = { SegmentedButtonDefaults.Icon(settings.duplicateScope == value) {} }
                                ) {
                                    Text(label, maxLines = 1)
                                }
                            }
                        }
                        Text("When a duplicate is found", style = MaterialTheme.typography.titleSmall)
                        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                            val options = listOf(
                                DuplicateBehavior.NEW to "Add new",
                                DuplicateBehavior.OVERWRITE to "Overwrite",
                                DuplicateBehavior.PREVENT to "Prevent"
                            )
                            options.forEachIndexed { index, (value, label) ->
                                SegmentedButton(
                                    selected = settings.duplicateBehavior == value,
                                    onClick = { update(settings.copy(duplicateBehavior = value)) },
                                    shape = SegmentedButtonDefaults.itemShape(index, options.size),
                                    icon = { SegmentedButtonDefaults.Icon(settings.duplicateBehavior == value) {} }
                                ) {
                                    Text(label, maxLines = 1)
                                }
                            }
                        }
                        ListItem(
                            headlineContent = { Text("Check all note types") },
                            supportingContent = { Text("Otherwise only duplicates of the same model count") },
                            trailingContent = {
                                Switch(
                                    checked = settings.checkAllModels,
                                    onCheckedChange = { update(settings.copy(checkAllModels = it)) }
                                )
                            }
                        )
                    }
                }
            }

            // Tags -------------------------------------------------------------------
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("Card tags", style = MaterialTheme.typography.titleMedium)
                    OutlinedTextField(
                        value = settings.tags.joinToString(", "),
                        onValueChange = { raw ->
                            update(
                                settings.copy(
                                    tags = raw.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                                )
                            )
                        },
                        label = { Text("Tags (comma-separated)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text("Tag display in results", style = MaterialTheme.typography.titleSmall)
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                        val options = listOf(
                            DisplayTagsAndFlags.NEVER to "Never",
                            DisplayTagsAndFlags.ALWAYS to "Always",
                            DisplayTagsAndFlags.NON_STANDARD to "Non-standard"
                        )
                        options.forEachIndexed { index, (value, label) ->
                            SegmentedButton(
                                selected = settings.displayTagsAndFlags == value,
                                onClick = { update(settings.copy(displayTagsAndFlags = value)) },
                                shape = SegmentedButtonDefaults.itemShape(index, options.size),
                                icon = { SegmentedButtonDefaults.Icon(settings.displayTagsAndFlags == value) {} }
                            ) {
                                Text(label, maxLines = 1)
                            }
                        }
                    }
                }
            }

            // Advanced ---------------------------------------------------------------
            Card(modifier = Modifier.fillMaxWidth()) {
                Column {
                    ListItem(
                        headlineContent = { Text("Suspend new cards") },
                        trailingContent = {
                            Switch(
                                checked = settings.suspendNewCards,
                                onCheckedChange = { update(settings.copy(suspendNewCards = it)) }
                            )
                        }
                    )
                    HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                    ListItem(
                        headlineContent = { Text("Sync after adding") },
                        supportingContent = { Text("Force Anki sync after each note") },
                        trailingContent = {
                            Switch(
                                checked = settings.forceSync,
                                onCheckedChange = { update(settings.copy(forceSync = it)) }
                            )
                        }
                    )
                    HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text("Note viewer", style = MaterialTheme.typography.titleSmall)
                        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                            val options = listOf(
                                NoteGuiMode.BROWSE to "Browse",
                                NoteGuiMode.EDIT to "Edit"
                            )
                            options.forEachIndexed { index, (value, label) ->
                                SegmentedButton(
                                    selected = settings.noteGuiMode == value,
                                    onClick = { update(settings.copy(noteGuiMode = value)) },
                                    shape = SegmentedButtonDefaults.itemShape(index, options.size),
                                    icon = { SegmentedButtonDefaults.Icon(settings.noteGuiMode == value) {} }
                                ) {
                                    Text(label)
                                }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
        }
    }
}

/**
 * Screenshot sub-screen (Settings → Anki → Screenshot): prompt toggles for
 * the in-app dictionary page and the floating popup, plus the image format
 * and quality used when a `{screenshot}` field is rendered. The prompt only
 * fires for card formats that actually use the `{screenshot}` marker; while
 * the region picker is open the pronunciation audio downloads in the
 * background so the card is ready as soon as the region is picked.
 */
@Composable
private fun ScreenshotScreen(
    settings: AnkiSettings,
    onUpdate: (AnkiSettings) -> Unit,
    onBack: () -> Unit
) {
    SettingsScaffoldLocal(title = "Screenshot", onBack = onBack) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column {
                    ListItem(
                        headlineContent = { Text("Prompt in the app dictionary") },
                        supportingContent = {
                            Text("Pick a screen region when adding from the Search tab")
                        },
                        trailingContent = {
                            Switch(
                                checked = settings.screenshotPromptInApp,
                                onCheckedChange = {
                                    onUpdate(settings.copy(screenshotPromptInApp = it))
                                }
                            )
                        }
                    )
                    HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                    ListItem(
                        headlineContent = { Text("Prompt in the popup dictionary") },
                        supportingContent = {
                            Text("Pick a screen region when adding from the floating popup")
                        },
                        trailingContent = {
                            Switch(
                                checked = settings.screenshotPromptInPopup,
                                onCheckedChange = {
                                    onUpdate(settings.copy(screenshotPromptInPopup = it))
                                }
                            )
                        }
                    )
                }
            }
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("Image format", style = MaterialTheme.typography.titleSmall)
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                        listOf("png", "jpeg").forEachIndexed { index, value ->
                            SegmentedButton(
                                selected = settings.screenshotFormat == value,
                                onClick = { onUpdate(settings.copy(screenshotFormat = value)) },
                                shape = SegmentedButtonDefaults.itemShape(index, 2),
                                icon = { SegmentedButtonDefaults.Icon(settings.screenshotFormat == value) {} }
                            ) {
                                Text(value)
                            }
                        }
                    }
                    Text("Quality: ${settings.screenshotQuality}")
                    Slider(
                        value = settings.screenshotQuality.toFloat(),
                        onValueChange = {
                            onUpdate(settings.copy(screenshotQuality = it.toInt().coerceIn(1, 100)))
                        },
                        valueRange = 1f..100f
                    )
                    Text(
                        "Only formats using the {screenshot} marker prompt for a region. " +
                            "Pronunciation audio downloads while you pick, so the card " +
                            "is sent as soon as both are ready.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
        }
    }
}

private fun screenshotSummary(settings: AnkiSettings): String {
    val prompts = listOfNotNull(
        "in-app".takeIf { settings.screenshotPromptInApp },
        "popup".takeIf { settings.screenshotPromptInPopup }
    )
    val promptText = if (prompts.isEmpty()) {
        "prompts off"
    } else {
        "prompts: ${prompts.joinToString(" + ")}"
    }
    return "$promptText · ${settings.screenshotFormat} q${settings.screenshotQuality}"
}

/**
 * Field template sub-screen (Settings → Anki → Field templates): view/edit
 * the Handlebars source that renders every `{marker}` (Yomitan-compatible —
 * custom configs drop in here), with validation and reset to the default.
 */
@Composable
private fun TemplateScreen(
    settings: AnkiSettings,
    defaultSource: String,
    onValidate: (String) -> String?,
    onUpdate: (AnkiSettings) -> Unit,
    onBack: () -> Unit
) {
    val effectiveSaved = settings.fieldTemplate.ifBlank { defaultSource }
    var text by remember { mutableStateOf(effectiveSaved) }
    var validation by remember { mutableStateOf<String?>(null) }
    var validatedOk by remember { mutableStateOf(false) }
    val dirty = text != effectiveSaved
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    // Loading a source file replaces the editor text (save explicitly after).
    val openDocument = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch(Dispatchers.IO) {
                val loaded = runCatching {
                    context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                }.getOrNull()
                if (loaded != null) {
                    text = loaded
                    validatedOk = false
                    validation = null
                } else {
                    validation = "Could not read the selected file"
                    validatedOk = false
                }
            }
        }
    }

    // Code editing lives in its own subview; this screen keeps status plus
    // all the controls (edit entry-point, load-from-file, validate, save,
    // reset).
    var showEditor by rememberSaveable { mutableStateOf(false) }
    BackHandler(enabled = showEditor) { showEditor = false }

    if (showEditor) {
        SettingsScaffoldLocal(title = "Edit template", onBack = { showEditor = false }) {
            OutlinedTextField(
                value = text,
                onValueChange = {
                    text = it
                    validatedOk = false
                },
                modifier = Modifier
                    .fillMaxSize()
                    .padding(12.dp),
                label = { Text("Handlebars source") }
            )
        }
        return
    }

    SettingsScaffoldLocal(title = "Field templates", onBack = onBack) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        "Handlebars source",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(
                        "Each {marker} in a card field renders the same-named inline partial " +
                            "against the dictionary entry (Yomitan format). The " +
                            "{{> (lookup . \"marker\")}} dispatch line is added automatically " +
                            "when missing. Unknown markers render as {name-render-error}.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        (if (settings.fieldTemplate.isBlank()) "Using the Yomitan default" else "Using a custom source") +
                            " · ${text.lines().size} lines",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FilledTonalButton(onClick = { showEditor = true }) {
                    Text("Edit code")
                }
                OutlinedButton(
                    onClick = { openDocument.launch(arrayOf("text/plain", "*/*")) }
                ) {
                    Text("Load from file")
                }
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FilledTonalButton(
                    onClick = {
                        validation = onValidate(text)
                        validatedOk = validation == null
                    }
                ) {
                    Text("Validate")
                }
                OutlinedButton(
                    onClick = {
                        onUpdate(settings.copy(fieldTemplate = text))
                        validation = null
                        validatedOk = false
                    },
                    enabled = dirty
                ) {
                    Text("Save")
                }
                OutlinedButton(
                    onClick = {
                        text = defaultSource
                        validation = null
                        validatedOk = false
                        onUpdate(settings.copy(fieldTemplate = ""))
                    }
                ) {
                    Text("Reset to default")
                }
            }
            when {
                validatedOk -> Text(
                    "Template compiles.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary
                )
                validation != null -> Text(
                    "Error: $validation",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
            if (dirty) {
                Text(
                    "Unsaved changes.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.height(4.dp))
        }
    }
}

/**
 * Card setup sub-screen (Settings → Anki → Card setup): universal overwrite
 * rule plus one horizontal tab per card format (max 5, `+` tab to add).
 */
@Composable
private fun CardSetupScreen(
    settings: AnkiSettings,
    decks: List<String>?,
    models: List<String>?,
    modelFields: Map<String, List<String>>,
    listsLoading: Boolean,
    listsError: String?,
    onUpdate: (AnkiSettings) -> Unit,
    onRefreshLists: () -> Unit,
    onRefreshFields: (String) -> Unit,
    onBack: () -> Unit
) {
    var selectedTab by remember { mutableIntStateOf(0) }
    val formats = settings.cardFormats
    val selected = selectedTab.coerceIn(0, (formats.size - 1).coerceAtLeast(0))

    SettingsScaffoldLocal(title = "Card setup", onBack = onBack) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column {
                    ListItem(
                        headlineContent = { Text("Same overwrite rule for all fields") },
                        supportingContent = {
                            Text("When off, each field has its own rule below")
                        },
                        trailingContent = {
                            Switch(
                                checked = settings.useUniversalOverwrite,
                                onCheckedChange = {
                                    onUpdate(settings.copy(useUniversalOverwrite = it))
                                }
                            )
                        }
                    )
                    if (settings.useUniversalOverwrite) {
                        HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                        Column(Modifier.padding(16.dp)) {
                            OverwriteModeDropdown(
                                label = "Overwrite rule",
                                selected = settings.universalOverwriteMode,
                                onSelect = {
                                    onUpdate(settings.copy(universalOverwriteMode = it))
                                }
                            )
                        }
                    }
                }
            }

            ScrollableTabRow(
                selectedTabIndex = selected,
                edgePadding = 12.dp
            ) {
                formats.forEachIndexed { index, format ->
                    Tab(
                        selected = index == selected,
                        onClick = { selectedTab = index },
                        text = { Text(format.name.ifBlank { "Untitled" }) }
                    )
                }
                if (formats.size < 5) {
                    Tab(
                        selected = false,
                        onClick = {
                            onUpdate(
                                settings.copy(
                                    cardFormats = formats +
                                        AnkiCardFormat(name = "Card ${formats.size + 1}")
                                )
                            )
                            selectedTab = formats.size
                        },
                        icon = {
                            Icon(Icons.Filled.Add, contentDescription = "Add card format")
                        }
                    )
                }
            }

            if (listsLoading) {
                Text(
                    "Loading decks and models…",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            listsError?.let {
                Text(
                    "Could not load decks/models: $it",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
            OutlinedButton(
                onClick = onRefreshLists,
                enabled = !listsLoading,
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Filled.Refresh, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("Reload decks and models")
            }

            formats.getOrNull(selected)?.let { format ->
                CardFormatEditor(
                    format = format,
                    decks = decks,
                    models = models,
                    modelFields = modelFields[format.model],
                    onLoadFields = { onRefreshFields(format.model) },
                    showOverwrite = !settings.useUniversalOverwrite,
                    onChange = { next ->
                        val list = formats.toMutableList()
                        list[selected] = next
                        onUpdate(settings.copy(cardFormats = list))
                    },
                    onDelete = {
                        onUpdate(
                            settings.copy(
                                cardFormats = formats.filterIndexed { i, _ -> i != selected }
                            )
                        )
                        selectedTab = (selected - 1).coerceAtLeast(0)
                    },
                    showDelete = formats.size > 1
                )
            }
            Spacer(Modifier.height(4.dp))
        }
    }
}

/** Overwrite-rule dropdown shared by the universal row and the field rows. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OverwriteModeDropdown(
    label: String,
    selected: OverwriteMode,
    onSelect: (OverwriteMode) -> Unit
) {
    var modesExpanded by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(
        expanded = modesExpanded,
        onExpandedChange = { modesExpanded = it }
    ) {
        OutlinedTextField(
            value = "$label: ${selected.name.lowercase()}",
            onValueChange = {},
            readOnly = true,
            singleLine = true,
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(modesExpanded) },
            modifier = Modifier
                .fillMaxWidth()
                .menuAnchor(MenuAnchorType.PrimaryNotEditable)
        )
        ExposedDropdownMenu(
            expanded = modesExpanded,
            onDismissRequest = { modesExpanded = false }
        ) {
            OverwriteMode.values().forEach { mode ->
                DropdownMenuItem(
                    text = { Text(mode.name.lowercase()) },
                    onClick = {
                        onSelect(mode)
                        modesExpanded = false
                    }
                )
            }
        }
    }
}

/**
 * Button-style picker shown at the start of each card format: 7 small
 * Material-3 "+" options (one glyph, only the container differs) so every
 * choice looks like it belongs to the same UI. The button color in results
 * follows the card state (new / duplicate / overwrite), not the theme.
 */
@Composable
private fun ButtonStylePicker(
    selected: AddNoteIcon,
    onSelect: (AddNoteIcon) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("Button style", style = MaterialTheme.typography.titleSmall)
        Text(
            "The + button shown on dictionary entries (color follows the card state)",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.Top
        ) {
            AddNoteIcon.values().forEach { style ->
                ButtonStyleOption(
                    style = style,
                    selected = style == selected,
                    onClick = { onSelect(style) }
                )
            }
        }
    }
}

@Composable
private fun ButtonStyleOption(
    style: AddNoteIcon,
    selected: Boolean,
    onClick: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(
                    if (selected) scheme.primaryContainer
                    else scheme.surfaceVariant.copy(alpha = 0.45f)
                )
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center
        ) {
            AnkiPlusPreview(style)
        }
        Text(
            buttonStyleLabel(style),
            style = MaterialTheme.typography.labelSmall,
            color = if (selected) scheme.primary else scheme.onSurfaceVariant
        )
    }
}

/**
 * Miniature of the WebView button: same plus, same container language, same
 * colors. These mirror the `.mj-anki-button` defaults in
 * `ResultPageBuilder` (`--mj-anki-color: #5cb85c`, `--mj-anki-container:
 * rgba(92, 184, 92, 0.16)` — the "add" state, which is what entries show by
 * default); keep both sides in sync when either changes.
 */
private val AnkiPreviewGreen = Color(0xFF5CB85C)
private val AnkiPreviewGreenContainer = Color(0x295CB85C)

@Composable
private fun AnkiPlusPreview(style: AddNoteIcon) {
    val box = Modifier.size(26.dp)
    val glyph = @Composable { tint: Color ->
        Icon(
            Icons.Filled.Add,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(15.dp)
        )
    }
    when (style) {
        AddNoteIcon.FILLED -> Box(
            modifier = box
                .clip(CircleShape)
                .background(AnkiPreviewGreen),
            contentAlignment = Alignment.Center
        ) { glyph(Color.White) }
        AddNoteIcon.TONAL -> Box(
            modifier = box
                .clip(CircleShape)
                .background(AnkiPreviewGreenContainer),
            contentAlignment = Alignment.Center
        ) { glyph(AnkiPreviewGreen) }
        AddNoteIcon.OUTLINED -> Box(
            modifier = box
                .clip(CircleShape)
                .border(1.5.dp, AnkiPreviewGreen, CircleShape),
            contentAlignment = Alignment.Center
        ) { glyph(AnkiPreviewGreen) }
        AddNoteIcon.DIAMOND -> Box(
            modifier = box,
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .size(18.dp)
                    .rotate(45f)
                    .clip(RoundedCornerShape(4.dp))
                    .background(AnkiPreviewGreenContainer),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Filled.Add,
                    contentDescription = null,
                    tint = AnkiPreviewGreen,
                    modifier = Modifier.size(11.dp).rotate(-45f)
                )
            }
        }
        AddNoteIcon.ROUNDED -> Box(
            modifier = box
                .clip(RoundedCornerShape(7.dp))
                .background(AnkiPreviewGreenContainer),
            contentAlignment = Alignment.Center
        ) { glyph(AnkiPreviewGreen) }
        AddNoteIcon.SQUARE -> Box(
            modifier = box
                .clip(RoundedCornerShape(0.dp))
                .background(AnkiPreviewGreenContainer),
            contentAlignment = Alignment.Center
        ) { glyph(AnkiPreviewGreen) }
        AddNoteIcon.MINIMAL -> Box(
            modifier = box,
            contentAlignment = Alignment.Center
        ) { glyph(AnkiPreviewGreen) }
    }
}

private fun buttonStyleLabel(style: AddNoteIcon): String = when (style) {
    AddNoteIcon.FILLED -> "Filled"
    AddNoteIcon.TONAL -> "Tonal"
    AddNoteIcon.OUTLINED -> "Outlined"
    AddNoteIcon.DIAMOND -> "Diamond"
    AddNoteIcon.ROUNDED -> "Rounded"
    AddNoteIcon.SQUARE -> "Square"
    AddNoteIcon.MINIMAL -> "Minimal"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CardFormatEditor(
    format: AnkiCardFormat,
    decks: List<String>?,
    models: List<String>?,
    modelFields: List<String>?,
    onLoadFields: () -> Unit,
    showOverwrite: Boolean,
    onChange: (AnkiCardFormat) -> Unit,
    onDelete: () -> Unit,
    showDelete: Boolean
) {
    // The model's field list drives the editors below: one row per model
    // field (template preserved by name). Fetch it whenever the model changes.
    LaunchedEffect(format.model) {
        if (format.model.isNotBlank()) onLoadFields()
    }
    // Reconcile once the field list arrives (no-op when already in sync, so
    // this never loops).
    LaunchedEffect(modelFields) {
        if (modelFields != null && modelFields.isNotEmpty() &&
            format.fields.keys.toList() != modelFields
        ) {
            val next = LinkedHashMap<String, AnkiField>()
            modelFields.forEach { name ->
                next[name] = format.fields[name] ?: AnkiField("")
            }
            onChange(format.copy(fields = next))
        }
    }
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ButtonStylePicker(
                selected = format.icon,
                onSelect = { onChange(format.copy(icon = it)) }
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = format.name,
                    onValueChange = { onChange(format.copy(name = it)) },
                    label = { Text("Format name") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                if (showDelete) {
                    IconButton(onClick = onDelete) {
                        Icon(
                            Icons.Filled.Delete,
                            contentDescription = "Delete ${format.name}",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            NameDropdown(
                label = "Deck",
                value = format.deck,
                options = decks,
                onValueChange = { onChange(format.copy(deck = it)) }
            )
            NameDropdown(
                label = "Model (note type)",
                value = format.model,
                options = models,
                onValueChange = { onChange(format.copy(model = it)) }
            )
            if (modelFields != null && modelFields.isNotEmpty()) {
                modelFields.forEach { fieldName ->
                    ModelFieldEditor(
                        fieldName = fieldName,
                        field = format.fields[fieldName] ?: AnkiField(""),
                        showOverwrite = showOverwrite,
                        onChange = { next ->
                            onChange(format.copy(fields = format.fields + (fieldName to next)))
                        }
                    )
                }
            } else {
                // Model fields unknown (still loading or fetch failed): let the
                // user retry, or edit fields manually so they are never stuck.
                if (format.model.isNotBlank()) {
                    OutlinedButton(onClick = onLoadFields) {
                        Text("Load model fields")
                    }
                }
                format.fields.forEach { (fieldName, field) ->
                    FieldEditor(
                        fieldName = fieldName,
                        field = field,
                        showOverwrite = showOverwrite,
                        onChange = { next ->
                            onChange(format.copy(fields = format.fields + (fieldName to next)))
                        },
                        onRename = { nextName ->
                            if (nextName.isNotBlank() && !format.fields.containsKey(nextName)) {
                                val reordered = LinkedHashMap<String, AnkiField>()
                                format.fields.forEach { (k, v) ->
                                    if (k == fieldName) reordered[nextName] = v else reordered[k] = v
                                }
                                onChange(format.copy(fields = reordered))
                            }
                        },
                        onDelete = {
                            onChange(format.copy(fields = format.fields - fieldName))
                        }
                    )
                }
                OutlinedButton(
                    onClick = {
                        val base = "Field ${format.fields.size + 1}"
                        var name = base
                        var n = 2
                        while (format.fields.containsKey(name)) {
                            name = "$base $n"
                            n++
                        }
                        onChange(format.copy(fields = format.fields + (name to AnkiField("{expression}"))))
                    }
                ) {
                    Icon(Icons.Filled.Add, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Add field")
                }
            }
        }
    }
}

/** Markers the field templates accept (Yomitan's standard term set). */
private val ANKI_MARKERS = listOf(
    "expression",
    "reading",
    "furigana",
    "furigana-plain",
    "dictionary",
    "dictionary-alias",
    "glossary",
    "glossary-brief",
    "glossary-no-dictionary",
    "glossary-plain",
    "glossary-plain-no-dictionary",
    "glossary-first",
    "glossary-first-brief",
    "glossary-first-no-dictionary",
    "tags",
    "part-of-speech",
    "conjugation",
    "sentence",
    "sentence-furigana",
    "sentence-furigana-plain",
    "cloze-body",
    "cloze-body-kana",
    "cloze-prefix",
    "cloze-suffix",
    "search-query",
    "document-title",
    "url",
    "url-plain",
    "frequencies",
    "frequency-harmonic-rank",
    "frequency-harmonic-occurrence",
    "frequency-average-rank",
    "frequency-average-occurrence",
    "pitch-accents",
    "pitch-accent-graphs",
    "pitch-accent-graphs-jj",
    "pitch-accent-positions",
    "pitch-accent-categories",
    "phonetic-transcriptions",
    "audio",
    "screenshot",
    "clipboard-image",
    "clipboard-text",
    "popup-selection-text"
)

/**
 * One model field row: fixed field name, a template input with a `+` marker
 * picker (appends `{marker}`), and the overwrite-mode dropdown underneath.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ModelFieldEditor(
    fieldName: String,
    field: AnkiField,
    showOverwrite: Boolean,
    onChange: (AnkiField) -> Unit
) {
    var pickerExpanded by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {        Text(
            fieldName,
            style = MaterialTheme.typography.titleSmall
        )
        OutlinedTextField(
            value = field.value,
            onValueChange = { onChange(field.copy(value = it)) },
            label = { Text("Send to $fieldName") },
            placeholder = { Text("{expression}") },
            minLines = 1,
            modifier = Modifier.fillMaxWidth(),
            trailingIcon = {
                Box {
                    IconButton(onClick = { pickerExpanded = true }) {
                        Icon(Icons.Filled.Add, contentDescription = "Insert marker")
                    }
                    DropdownMenu(
                        expanded = pickerExpanded,
                        onDismissRequest = { pickerExpanded = false }
                    ) {
                        ANKI_MARKERS.forEach { marker ->
                            DropdownMenuItem(
                                text = { Text("{$marker}") },
                                onClick = {
                                    val current = field.value
                                    onChange(
                                        field.copy(
                                            value = if (current.isBlank()) {
                                                "{$marker}"
                                            } else {
                                                "${current.trimEnd()} {$marker}"
                                            }
                                        )
                                    )
                                    pickerExpanded = false
                                }
                            )
                        }
                    }
                }
            }
        )
        if (showOverwrite) {
            OverwriteModeDropdown(
                label = "On duplicate",
                selected = field.overwriteMode,
                onSelect = { onChange(field.copy(overwriteMode = it)) }
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NameDropdown(
    label: String,
    value: String,
    options: List<String>?,
    onValueChange: (String) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(
        expanded = expanded && options != null,
        onExpandedChange = { expanded = it }
    ) {
        OutlinedTextField(
            value = value,
            onValueChange = {
                onValueChange(it)
                expanded = true
            },
            label = { Text(label) },
            singleLine = true,
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            modifier = Modifier
                .fillMaxWidth()
                .menuAnchor(MenuAnchorType.PrimaryEditable)
        )
        if (options != null) {
            ExposedDropdownMenu(
                expanded = expanded,
                onDismissRequest = { expanded = false }
            ) {
                val query = value.trim().lowercase()
                options
                    .filter { query.isEmpty() || it.lowercase().contains(query) }
                    .take(50)
                    .forEach { option ->
                        DropdownMenuItem(
                            text = { Text(option) },
                            onClick = {
                                onValueChange(option)
                                expanded = false
                            }
                        )
                    }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FieldEditor(
    fieldName: String,
    field: AnkiField,
    showOverwrite: Boolean,
    onChange: (AnkiField) -> Unit,
    onRename: (String) -> Unit,
    onDelete: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = fieldName,
                onValueChange = onRename,
                label = { Text("Field") },
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
            IconButton(onClick = onDelete) {
                Icon(
                    Icons.Filled.Delete,
                    contentDescription = "Delete field $fieldName",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        OutlinedTextField(
            value = field.value,
            onValueChange = { onChange(field.copy(value = it)) },
            label = { Text("Template ({markers})") },
            minLines = 1,
            modifier = Modifier.fillMaxWidth()
        )
        if (showOverwrite) {
            OverwriteModeDropdown(
                label = "On duplicate",
                selected = field.overwriteMode,
                onSelect = { onChange(field.copy(overwriteMode = it)) }
            )
        }
    }
}

/**
 * AnkiDroid access status + runtime permission request. The flashcard
 * provider needs `READ_WRITE_DATABASE` (runtime-granted on M+) and the user
 * must enable Settings → Advanced → AnkiDroid API inside AnkiDroid itself.
 */
@Composable
private fun AnkiDroidAccessRow() {
    val context = LocalContext.current
    var refreshTick by remember { mutableIntStateOf(0) }
    val installed = remember(refreshTick) {
        refreshTick
        AnkiDroidBackend.isAnkiDroidInstalled(context)
    }
    val granted = remember(refreshTick) {
        refreshTick
        installed && AnkiDroidBackend.hasReadWritePermission(context)
    }
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        refreshTick++
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        when {
            !installed -> Text(
                "AnkiDroid is not installed — install it, or switch to AnkiConnect.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            granted -> Text(
                "AnkiDroid access granted.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary
            )
            else -> {
                Text(
                    "AnkiDroid is installed but MangaJisho cannot access it yet.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                FilledTonalButton(
                    onClick = { launcher.launch(AnkiDroidBackend.READ_WRITE_PERMISSION) }
                ) {
                    Text("Grant access")
                }
            }
        }
        Text(
            "If adds still fail, enable Settings → Advanced → AnkiDroid API inside AnkiDroid.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

// Local copy of the private SettingsScreen scaffold (same layout, avoids
// making the shared one public for a single new screen).
@Composable
private fun SettingsScaffoldLocal(
    title: String,
    onBack: () -> Unit,
    content: @Composable () -> Unit
) {
    androidx.compose.material3.Scaffold { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(
                    top = innerPadding.calculateTopPadding(),
                    bottom = innerPadding.calculateBottomPadding()
                )
        ) {
            com.du.mangajisho.ui.ScreenHeader(title = title, onBack = onBack)
            androidx.compose.foundation.layout.Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) {
                content()
            }
        }
    }
}

@Suppress("unused")
private fun defaultFormatTypes(): List<CardFormatType> = CardFormatType.values().toList()
