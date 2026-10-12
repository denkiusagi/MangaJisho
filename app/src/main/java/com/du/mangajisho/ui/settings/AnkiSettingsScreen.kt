package com.du.mangajisho.ui.settings

import android.os.Build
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
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.du.mangajisho.MangaJishoApp
import com.du.mangajisho.anki.AddNoteIcon
import com.du.mangajisho.anki.AnkiBackendKind
import com.du.mangajisho.anki.AnkiCardFormat
import com.du.mangajisho.anki.AnkiField
import com.du.mangajisho.anki.AnkiSettings
import com.du.mangajisho.anki.AnkiSwipeAction
import com.du.mangajisho.anki.backend.AnkiDroidBackend
import com.du.mangajisho.anki.backend.AnkiDroidMediaAccess
import com.du.mangajisho.anki.CardFormatType
import com.du.mangajisho.anki.DisplayTagsAndFlags
import com.du.mangajisho.anki.DuplicateBehavior
import com.du.mangajisho.anki.DuplicateScope
import com.du.mangajisho.anki.NoteGuiMode
import com.du.mangajisho.anki.OverwriteMode
import com.du.mangajisho.overlay.AppToast
import com.du.mangajisho.ui.AnimatedScreenContent
import com.du.mangajisho.ui.rememberAppearanceState
import com.du.mangajisho.ui.settings.widgets.InfoPreferenceRow
import com.du.mangajisho.ui.settings.widgets.NavigationPreferenceRow
import com.du.mangajisho.ui.settings.widgets.PreferenceActionRow
import com.du.mangajisho.ui.settings.widgets.PreferenceContentRow
import com.du.mangajisho.ui.settings.widgets.PreferenceGroupHeader
import com.du.mangajisho.ui.settings.widgets.PreferenceGroupSpacer
import com.du.mangajisho.ui.settings.widgets.RadioPreferenceRow
import com.du.mangajisho.ui.settings.widgets.SwitchPreferenceRow
import com.du.mangajisho.ui.settings.widgets.secondaryItemAlpha
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Sub-screens reachable from the Anki settings root, for the slide transition. */
private enum class AnkiSubScreen { Templates, Screenshot, Source, CardSetup, Browser }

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
    val appearance = rememberAppearanceState()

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

    // Backup & restore: export/import the whole Anki configuration as JSON so
    // it can be recovered after an uninstall/reinstall or a device move (the
    // in-app redundant stores can't survive an uninstall).
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            scope.launch(Dispatchers.IO) {
                val ok = runCatching {
                    context.contentResolver.openOutputStream(uri)?.use {
                        it.write(manager.exportSettingsJson().toByteArray())
                    } != null
                }.getOrDefault(false)
                withContext(Dispatchers.Main) {
                    AppToast.show(
                        context,
                        if (ok) "Anki settings exported" else "Export failed"
                    )
                }
            }
        }
    }
    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch(Dispatchers.IO) {
                val raw = runCatching {
                    context.contentResolver.openInputStream(uri)?.bufferedReader()
                        ?.use { it.readText() }
                }.getOrNull()
                val parsed = raw?.let { manager.importSettingsJson(it) }
                withContext(Dispatchers.Main) {
                    AppToast.show(
                        context,
                        if (parsed != null) "Anki settings imported" else "Could not import settings"
                    )
                }
            }
        }
    }

    // Card setup lives behind its own sub-screen so the Anki menu stays short.
    var showCardSetup by rememberSaveable { mutableStateOf(false) }
    BackHandler(enabled = showCardSetup) { showCardSetup = false }
    var showTemplates by rememberSaveable { mutableStateOf(false) }
    BackHandler(enabled = showTemplates) { showTemplates = false }
    var showScreenshot by rememberSaveable { mutableStateOf(false) }
    BackHandler(enabled = showScreenshot) { showScreenshot = false }
    var showSource by rememberSaveable { mutableStateOf(false) }
    BackHandler(enabled = showSource) { showSource = false }
    var showBrowser by rememberSaveable { mutableStateOf(false) }
    BackHandler(enabled = showBrowser) { showBrowser = false }

    // Decks/models always refresh when this page opens and whenever the
    // backend switches (each backend has its own deck/model space).
    LaunchedEffect(settings.backend) { refreshLists() }

    val subScreen = when {
        showTemplates -> AnkiSubScreen.Templates
        showScreenshot -> AnkiSubScreen.Screenshot
        showSource -> AnkiSubScreen.Source
        showCardSetup -> AnkiSubScreen.CardSetup
        showBrowser -> AnkiSubScreen.Browser
        else -> null
    }

    Box(modifier = Modifier.fillMaxSize()) {
        SettingsScaffoldLocal(title = "Anki", onBack = onBack) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
            ) {
                // Enable + connection ------------------------------------------------
                PreferenceGroupHeader("Connection")
                SwitchPreferenceRow(
                    title = "Enable Anki integration",
                    subtitle = "Show add buttons in dictionary results",
                    checked = settings.enable,
                    onCheckedChange = { update(settings.copy(enable = it)) }
                )
                PreferenceContentRow(title = "Backend") {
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
                }
                if (settings.backend != AnkiBackendKind.ANKIDROID) {
                    PreferenceContentRow(title = "AnkiConnect server") {
                        OutlinedTextField(
                            value = settings.server,
                            onValueChange = { update(settings.copy(server = it)) },
                            label = { Text("Server") },
                            placeholder = { Text("http://127.0.0.1:8765") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(Modifier.height(8.dp))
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
                    }
                } else {
                    PreferenceContentRow(title = "AnkiDroid access") {
                        AnkiDroidAccessRow()
                    }
                }
                PreferenceActionRow {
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
                        },
                        modifier = Modifier.secondaryItemAlpha()
                    )
                }
                PreferenceGroupSpacer()

                // Card setup (sub-screen) ------------------------------------------------
                PreferenceGroupHeader("Card")
                NavigationPreferenceRow(
                    title = "Card setup",
                    subtitle = "${settings.cardFormats.size} format${if (settings.cardFormats.size == 1) "" else "s"} — " +
                            "decks, models, fields and overwrite rules",
                    onClick = { showCardSetup = true }
                )

                // Field templates (sub-screen) -------------------------------------------
                NavigationPreferenceRow(
                    title = "Field templates",
                    subtitle = if (settings.fieldTemplate.isBlank()) {
                        "Yomitan default Handlebars source"
                    } else {
                        "Custom Handlebars source"
                    },
                    onClick = { showTemplates = true }
                )

                // Screenshot (sub-screen) -----------------------------------------------
                NavigationPreferenceRow(
                    title = "Screenshot",
                    subtitle = screenshotSummary(settings),
                    onClick = { showScreenshot = true }
                )

                // Source prompt (sub-screen) --------------------------------------------
                NavigationPreferenceRow(
                    title = "Source prompt",
                    subtitle = sourceSummary(settings),
                    onClick = { showSource = true }
                )

                // Anki browser (sub-screen) ---------------------------------------------
                NavigationPreferenceRow(
                    title = "Anki Browser",
                    subtitle = browserSummary(settings),
                    onClick = { showBrowser = true }
                )
                PreferenceGroupSpacer()

                // Duplicates ------------------------------------------------------------
                PreferenceGroupHeader("Duplicates")
                SwitchPreferenceRow(
                    title = "Check for duplicates",
                    checked = settings.checkForDuplicates,
                    onCheckedChange = { update(settings.copy(checkForDuplicates = it)) }
                )
                PreferenceContentRow(title = "Duplicate scope") {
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
                }
                PreferenceContentRow(title = "When a duplicate is found") {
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
                }
                SwitchPreferenceRow(
                    title = "Check all note types",
                    subtitle = "Otherwise only duplicates of the same model count",
                    checked = settings.checkAllModels,
                    onCheckedChange = { update(settings.copy(checkAllModels = it)) }
                )
                PreferenceGroupSpacer()

                // Tags -------------------------------------------------------------------
                PreferenceGroupHeader("Tags")
                PreferenceContentRow(title = "Card tags") {
                    OutlinedTextField(
                        value = settings.tags.joinToString(", "),
                        onValueChange = { raw ->
                            update(
                                settings.copy(
                                    tags = raw.split(',').map { it.trim() }
                                        .filter { it.isNotEmpty() }
                                )
                            )
                        },
                        label = { Text("Tags (comma-separated)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                PreferenceContentRow(title = "Tag display in results") {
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
                PreferenceGroupSpacer()

                // Advanced ---------------------------------------------------------------
                PreferenceGroupHeader("Advanced")
                SwitchPreferenceRow(
                    title = "Suspend new cards",
                    checked = settings.suspendNewCards,
                    onCheckedChange = { update(settings.copy(suspendNewCards = it)) }
                )
                SwitchPreferenceRow(
                    title = "Sync after adding",
                    subtitle = "Force Anki sync after each note",
                    checked = settings.forceSync,
                    onCheckedChange = { update(settings.copy(forceSync = it)) }
                )
                PreferenceContentRow(title = "Note viewer") {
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
                PreferenceGroupSpacer()

                // Backup & restore ------------------------------------------------------
                PreferenceGroupHeader("Backup & restore")
                InfoPreferenceRow(
                    "Save decks, note types, card fields and Handlebars templates to a " +
                            "JSON file, then load it back after reinstalling the app or " +
                            "moving to another device. Settings also keep an automatic " +
                            "local backup, so updates never reset your setup."
                )
                PreferenceActionRow {
                    FilledTonalButton(
                        onClick = { exportLauncher.launch("mangajisho-anki-settings.json") }
                    ) {
                        Text("Export")
                    }
                    Spacer(Modifier.width(8.dp))
                    OutlinedButton(
                        onClick = {
                            importLauncher.launch(
                                arrayOf(
                                    "application/json",
                                    "text/plain",
                                    "*/*"
                                )
                            )
                        }
                    ) {
                        Text("Import")
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
        }

        AnimatedScreenContent(
            targetState = subScreen,
            forward = subScreen != null,
            animationsEnabled = appearance.animationsEnabled,
            contentKey = { it?.name ?: "root" }
        ) { screen ->
            when (screen) {
                null -> Unit
                AnkiSubScreen.Templates -> TemplateScreen(
                    settings = settings,
                    defaultSource = manager.fieldTemplateSource(),
                    onValidate = manager::validateTemplate,
                    onUpdate = ::update,
                    onBack = { showTemplates = false }
                )

                AnkiSubScreen.Screenshot -> ScreenshotScreen(
                    settings = settings,
                    onUpdate = ::update,
                    onBack = { showScreenshot = false }
                )

                AnkiSubScreen.Source -> SourceScreen(
                    settings = settings,
                    onUpdate = ::update,
                    onBack = { showSource = false }
                )

                AnkiSubScreen.CardSetup -> CardSetupScreen(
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

                AnkiSubScreen.Browser -> BrowserScreen(
                    settings = settings,
                    onUpdate = ::update,
                    onBack = { showBrowser = false }
                )
            }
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
        ) {
            PreferenceGroupHeader("Region prompt")
            SwitchPreferenceRow(
                title = "Prompt in the app dictionary",
                subtitle = "Pick a screen region when adding from the Search tab",
                checked = settings.screenshotPromptInApp,
                onCheckedChange = {
                    onUpdate(settings.copy(screenshotPromptInApp = it))
                }
            )
            SwitchPreferenceRow(
                title = "Prompt in the popup dictionary",
                subtitle = "Pick a screen region when adding from the floating popup",
                checked = settings.screenshotPromptInPopup,
                onCheckedChange = {
                    onUpdate(settings.copy(screenshotPromptInPopup = it))
                }
            )
            PreferenceGroupHeader("Image")
            PreferenceContentRow(title = "Image format") {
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
            }
            PreferenceContentRow(
                title = "Quality",
                subtitle = "${settings.screenshotQuality}"
            ) {
                Slider(
                    value = settings.screenshotQuality.toFloat(),
                    onValueChange = {
                        onUpdate(settings.copy(screenshotQuality = it.toInt().coerceIn(1, 100)))
                    },
                    valueRange = 1f..100f
                )
            }
            InfoPreferenceRow(
                "Only formats using the {screenshot} marker prompt for a region. " +
                        "Pronunciation audio downloads while you pick, so the card " +
                        "is sent as soon as both are ready."
            )
            Spacer(Modifier.height(16.dp))
        }
    }
}

/**
 * Source sub-screen (Settings → Anki → Source prompt): prompts for a free-text
 * source when adding a card, exposed to templates as `{source}`. The prompt
 * fires after the screenshot step (when that is enabled). A master toggle gates
 * the two per-host toggles; the optional "remember last" toggle pre-fills the
 * field with the previous value.
 */
@Composable
private fun SourceScreen(
    settings: AnkiSettings,
    onUpdate: (AnkiSettings) -> Unit,
    onBack: () -> Unit
) {
    SettingsScaffoldLocal(title = "Source prompt", onBack = onBack) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
        ) {
            PreferenceGroupHeader("Source prompt")
            SwitchPreferenceRow(
                title = "Prompt for a source",
                subtitle = "Ask for a source when the app can't work it out " +
                    "itself (available to templates as {source})",
                checked = settings.sourcePromptEnabled,
                onCheckedChange = { onUpdate(settings.copy(sourcePromptEnabled = it)) }
            )
            if (settings.sourcePromptEnabled) {
                SwitchPreferenceRow(
                    title = "Prompt in the app dictionary",
                    subtitle = "Ask when adding from the Search tab",
                    checked = settings.sourcePromptInApp,
                    onCheckedChange = { onUpdate(settings.copy(sourcePromptInApp = it)) }
                )
                SwitchPreferenceRow(
                    title = "Prompt in the popup dictionary",
                    subtitle = "Ask when adding from the floating popup",
                    checked = settings.sourcePromptInPopup,
                    onCheckedChange = { onUpdate(settings.copy(sourcePromptInPopup = it)) }
                )
                SwitchPreferenceRow(
                    title = "Remember last source",
                    subtitle = "Pre-fill the prompt with the previous value; " +
                        "clear it to enter a new one",
                    checked = settings.sourceRememberLast,
                    onCheckedChange = { onUpdate(settings.copy(sourceRememberLast = it)) }
                )
            }
            InfoPreferenceRow(
                "A {source} field fills itself in. When the lookup came from a " +
                    "reader app that names the series and chapter (see " +
                    "Settings → Integrations), the card gets those instead of " +
                    "asking you, so this prompt only appears when there is " +
                    "nothing to read."
            )
            Spacer(Modifier.height(16.dp))
        }
    }
}

/**
 * Anki Browser sub-screen (Settings -> Anki -> Anki Browser): behaviour of the
 * Anki tab's card list - what each swipe direction does and whether deletion
 * asks for confirmation.
 */
@Composable
private fun BrowserScreen(
    settings: AnkiSettings,
    onUpdate: (AnkiSettings) -> Unit,
    onBack: () -> Unit
) {
    SettingsScaffoldLocal(title = "Anki Browser", onBack = onBack) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
        ) {
            PreferenceGroupHeader(
                title = "Swipe actions",
                subtitle = "Choose what each swipe gesture does"
            )
            SwipeActionPreferenceRow(
                title = "Swipe left",
                action = settings.swipeLeftAction,
                onPick = { onUpdate(settings.copy(swipeLeftAction = it)) }
            )
            SwipeActionPreferenceRow(
                title = "Swipe right",
                action = settings.swipeRightAction,
                onPick = { onUpdate(settings.copy(swipeRightAction = it)) }
            )
            SwitchPreferenceRow(
                title = "Confirm before deleting",
                subtitle = "Swipe to reveal the action, then confirm it",
                checked = settings.confirmDelete,
                onCheckedChange = { onUpdate(settings.copy(confirmDelete = it)) }
            )
            Spacer(Modifier.height(16.dp))
        }
    }
}

private fun browserSummary(settings: AnkiSettings): String =
    "Swipe left: ${swipeActionLabel(settings.swipeLeftAction)} · " +
        "Swipe right: ${swipeActionLabel(settings.swipeRightAction)}"

private fun sourceSummary(settings: AnkiSettings): String {
    if (!settings.sourcePromptEnabled) return "off"
    val hosts = listOfNotNull(
        "in-app".takeIf { settings.sourcePromptInApp },
        "popup".takeIf { settings.sourcePromptInPopup }
    )
    val promptText = if (hosts.isEmpty()) "no hosts selected" else hosts.joinToString(" + ")
    val base = "$promptText · when unknown"
    return if (settings.sourceRememberLast) "$base · remember last" else base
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
    val appearance = rememberAppearanceState()

    // Loading a source file replaces the editor text (save explicitly after).
    val openDocument = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch(Dispatchers.IO) {
                val loaded = runCatching {
                    context.contentResolver.openInputStream(uri)?.bufferedReader()
                        ?.use { it.readText() }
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

    Box(modifier = Modifier.fillMaxSize()) {
        SettingsScaffoldLocal(title = "Field templates", onBack = onBack) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
            ) {
                PreferenceGroupHeader("Handlebars source")
                InfoPreferenceRow(
                    "Each {marker} in a card field renders the same-named inline partial " +
                            "against the dictionary entry (Yomitan format). The " +
                            "{{> (lookup . \"marker\")}} dispatch line is added automatically " +
                            "when missing. Unknown markers render as {name-render-error}.\n" +
                            (if (settings.fieldTemplate.isBlank()) "Using the Yomitan default" else "Using a custom source") +
                            " · ${text.lines().size} lines"
                )
                PreferenceActionRow {
                    FilledTonalButton(onClick = { showEditor = true }) {
                        Text("Edit code")
                    }
                    OutlinedButton(
                        onClick = { openDocument.launch(arrayOf("text/plain", "*/*")) }
                    ) {
                        Text("Load from file")
                    }
                }
                PreferenceActionRow {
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
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(horizontal = 16.dp)
                    )

                    validation != null -> Text(
                        "Error: $validation",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(horizontal = 16.dp)
                    )
                }
                if (dirty) {
                    Text(
                        "Unsaved changes.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp)
                    )
                }
                Spacer(Modifier.height(16.dp))
            }
        }

        AnimatedScreenContent(
            targetState = showEditor,
            forward = showEditor,
            animationsEnabled = appearance.animationsEnabled,
            contentKey = { it }
        ) { editing ->
            if (editing) {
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
            }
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
        ) {
            PreferenceGroupHeader("Overwrite rule")
            SwitchPreferenceRow(
                title = "Same overwrite rule for all fields",
                subtitle = "When off, each field has its own rule below",
                checked = settings.useUniversalOverwrite,
                onCheckedChange = {
                    onUpdate(settings.copy(useUniversalOverwrite = it))
                }
            )
            if (settings.useUniversalOverwrite) {
                PreferenceContentRow(title = "Universal rule") {
                    OverwriteModeDropdown(
                        label = "Overwrite rule",
                        selected = settings.universalOverwriteMode,
                        onSelect = {
                            onUpdate(settings.copy(universalOverwriteMode = it))
                        }
                    )
                }
            }

            ScrollableTabRow(
                selectedTabIndex = selected,
                edgePadding = 16.dp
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
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp)
                )
            }
            listsError?.let {
                Text(
                    "Could not load decks/models: $it",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = 16.dp)
                )
            }
            OutlinedButton(
                onClick = onRefreshLists,
                enabled = !listsLoading,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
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
                    modifier = Modifier
                        .size(11.dp)
                        .rotate(-45f)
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
        if (!modelFields.isNullOrEmpty() &&
            format.fields.keys.toList() != modelFields
        ) {
            val next = LinkedHashMap<String, AnkiField>()
            modelFields.forEach { name ->
                next[name] = format.fields[name] ?: AnkiField("")
            }
            onChange(format.copy(fields = next))
        }
    }
    Box(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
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
            if (!modelFields.isNullOrEmpty()) {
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
                                    if (k == fieldName) reordered[nextName] = v else reordered[k] =
                                        v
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
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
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
    val lifecycleOwner = LocalLifecycleOwner.current
    // Re-check after returning from the system "All files access" screen.
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) refreshTick++
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val installed = remember(refreshTick) {
        refreshTick
        AnkiDroidBackend.isAnkiDroidInstalled(context)
    }
    val granted = remember(refreshTick) {
        refreshTick
        installed && AnkiDroidBackend.hasReadWritePermission(context)
    }
    val mediaGranted = remember(refreshTick) {
        refreshTick
        installed && AnkiDroidBackend.canReadExternalMedia(context)
    }
    val safGranted = remember(refreshTick) {
        refreshTick
        installed && AnkiDroidMediaAccess.isGranted(context)
    }
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        refreshTick++
    }
    val treeLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) AnkiDroidMediaAccess.setTreeUri(context, uri)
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
        if (installed) {
            if (mediaGranted) {
                Text(
                    "Card images can be read from AnkiDroid's media" +
                        if (safGranted) " (folder access)." else ".",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary
                )
                if (safGranted) {
                    TextButton(onClick = {
                        AnkiDroidMediaAccess.clear(context)
                        refreshTick++
                    }) {
                        Text("Forget media folder")
                    }
                }
            } else {
                Text(
                    "Allow media access so screenshots on cards created elsewhere " +
                        "(or in AnkiDroid) load in the Anki tab.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                FilledTonalButton(
                    onClick = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                            AnkiDroidBackend.openMediaAccessSettings(context)
                        } else {
                            launcher.launch(AnkiDroidBackend.READ_MEDIA_PERMISSION)
                        }
                    }
                ) {
                    Text("Allow media access")
                }
                TextButton(onClick = { treeLauncher.launch(null) }) {
                    Text("Or pick AnkiDroid's folder")
                }
                Text(
                    "Picking AnkiDroid's folder needs no special permission — " +
                        "choose the AnkiDroid folder (or its collection.media).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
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

@Suppress("unused")
private fun defaultFormatTypes(): List<CardFormatType> = CardFormatType.values().toList()

/** Row whose value is a swipe action; tapping it opens the action chooser. */
@Composable
private fun SwipeActionPreferenceRow(
    title: String,
    action: AnkiSwipeAction,
    onPick: (AnkiSwipeAction) -> Unit
) {
    var showDialog by remember { mutableStateOf(false) }
    NavigationPreferenceRow(
        title = title,
        subtitle = swipeActionLabel(action),
        onClick = { showDialog = true }
    )
    if (showDialog) {
        AlertDialog(
            onDismissRequest = { showDialog = false },
            title = { Text(title) },
            text = {
                Column {
                    AnkiSwipeAction.entries.forEach { option ->
                        RadioPreferenceRow(
                            title = swipeActionLabel(option),
                            selected = action == option,
                            onClick = {
                                onPick(option)
                                showDialog = false
                            }
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showDialog = false }) { Text("Cancel") }
            }
        )
    }
}

private fun swipeActionLabel(action: AnkiSwipeAction): String = when (action) {
    AnkiSwipeAction.NONE -> "None"
    AnkiSwipeAction.DELETE -> "Delete"
}
