package app.mangajisho.ui.settings

import android.content.Context
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SettingsBackupRestore
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalMinimumInteractiveComponentEnforcement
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
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.mangajisho.MangaJishoApp
import app.mangajisho.anki.AddNoteIcon
import app.mangajisho.anki.AnkiBackendKind
import app.mangajisho.anki.AnkiCardFormat
import app.mangajisho.anki.AnkiField
import app.mangajisho.anki.AnkiPreviewField
import app.mangajisho.anki.AnkiSettings
import app.mangajisho.anki.AnkiSwipeAction
import app.mangajisho.anki.backend.AnkiDroidBackend
import app.mangajisho.anki.backend.AnkiDroidMediaAccess
import app.mangajisho.anki.CardFormatType
import app.mangajisho.anki.DisplayTagsAndFlags
import app.mangajisho.anki.DuplicateBehavior
import app.mangajisho.anki.DuplicateScope
import app.mangajisho.anki.NoteGuiMode
import app.mangajisho.anki.OverwriteMode
import app.mangajisho.anki.template.AnkiFieldMarkers
import app.mangajisho.overlay.AppToast
import app.mangajisho.ui.AnimatedScreenContent
import app.mangajisho.ui.settings.widgets.CompactAlertDialog
import app.mangajisho.ui.settings.widgets.HandlebarsCodeEditor
import app.mangajisho.ui.settings.widgets.HandlebarsEditorController
import app.mangajisho.ui.settings.widgets.InfoPreferenceRow
import app.mangajisho.ui.settings.widgets.NavigationPreferenceRow
import app.mangajisho.ui.settings.widgets.PreferenceActionRow
import app.mangajisho.ui.settings.widgets.PreferenceContentRow
import app.mangajisho.ui.settings.widgets.PreferenceGroupHeader
import app.mangajisho.ui.settings.widgets.PreferenceGroupSpacer
import app.mangajisho.ui.settings.widgets.RadioPreferenceRow
import app.mangajisho.ui.settings.widgets.SwitchPreferenceRow
import app.mangajisho.ui.settings.widgets.secondaryItemAlpha
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Sub-screens reachable from the Anki settings root, for the slide transition. */
private enum class AnkiSubScreen { Handlebars, Screenshot, Source, CardSetup, Browser, PreviewFields }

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
    var fieldLoadError by remember { mutableStateOf<String?>(null) }
    var listsLoading by remember { mutableStateOf(false) }
    var listsError by remember { mutableStateOf<String?>(null) }

    var listsJob by remember { mutableStateOf<Job?>(null) }

    fun refreshLists(force: Boolean = false) {
        // Paint instantly from the last fetch so re-opening never flashes an
        // empty picker, then refresh in the background.
        manager.cachedDeckAndModelLists()?.let { (cachedDecks, cachedModels) ->
            decks = cachedDecks
            models = cachedModels
        }
        listsJob?.cancel()
        listsJob = scope.launch {
            listsLoading = decks == null
            try {
                val (fetchedDecks, fetchedModels) = manager.deckAndModelLists(force)
                decks = fetchedDecks
                models = fetchedModels
                listsError = null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (decks == null) listsError = e.message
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
                // A later success must clear an earlier failure's message, or
                // the card-setup screen keeps showing an error that is gone.
                fieldLoadError = null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // The picker is disabled with a retry button while a model has
                // no fetched field list — record *why* the retry prints instead
                // of pretending the model simply has no fields. Not inserted
                // into [modelFields]: that map keys the "already fetched, don't
                // retry" check, so a failure must leave the model refetchable.
                fieldLoadError = e.message?.ifBlank { e.toString() } ?: "Anki error"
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
    var showPreviewFields by rememberSaveable { mutableStateOf(false) }
    BackHandler(enabled = showPreviewFields) { showPreviewFields = false }

    // Decks/models refresh when this page opens and whenever the backend
    // switches (each backend has its own deck/model space). Cached results
    // paint instantly; the fetch itself is off the UI thread and cancellable.
    LaunchedEffect(settings.backend) { refreshLists() }

    val subScreen = when {
        showTemplates -> AnkiSubScreen.Handlebars
        showScreenshot -> AnkiSubScreen.Screenshot
        showSource -> AnkiSubScreen.Source
        showCardSetup -> AnkiSubScreen.CardSetup
        showBrowser -> AnkiSubScreen.Browser
        showPreviewFields -> AnkiSubScreen.PreviewFields
        else -> null
    }

    Box(modifier = Modifier.fillMaxSize()) {
        SettingsScaffold(title = "Anki", onBack = onBack) {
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
                                icon = {}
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
                                IconButton(onClick = { showKey = !showKey }) {
                                    Icon(
                                        imageVector = if (showKey) {
                                            Icons.Filled.VisibilityOff
                                        } else {
                                            Icons.Filled.Visibility
                                        },
                                        contentDescription = if (showKey) {
                                            "Hide API key"
                                        } else {
                                            "Show API key"
                                        }
                                    )
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                } else {
                    AnkiDroidAccessRow()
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

                // Handlebars (sub-screen) -----------------------------------------------
                NavigationPreferenceRow(
                    title = "Handlebars",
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

                // Preview fields (sub-screen) --------------------------------------------
                NavigationPreferenceRow(
                    title = "Preview fields",
                    subtitle = previewFieldsSummary(settings),
                    onClick = { showPreviewFields = true }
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
                                icon = {}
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
                                icon = {}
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
                                icon = {}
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
                                icon = {}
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
            contentKey = { it?.name ?: "root" }
        ) { screen ->
            when (screen) {
                null -> Unit
                AnkiSubScreen.Handlebars -> HandlebarsScreen(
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
                    fieldLoadError = fieldLoadError,
                    listsLoading = listsLoading,
                    listsError = listsError,
                    onUpdate = ::update,
                    onRefreshLists = { refreshLists(force = true) },
                    onRefreshFields = ::refreshFields,
                    onBack = { showCardSetup = false }
                )

                AnkiSubScreen.Browser -> BrowserScreen(
                    settings = settings,
                    onUpdate = ::update,
                    onBack = { showBrowser = false }
                )

                AnkiSubScreen.PreviewFields -> PreviewFieldsScreen(
                    settings = settings,
                    modelFields = modelFields,
                    onRefreshFields = ::refreshFields,
                    onUpdate = ::update,
                    onBack = { showPreviewFields = false }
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
    SettingsScaffold(title = "Screenshot", onBack = onBack) {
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
                            icon = {}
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
    SettingsScaffold(title = "Source prompt", onBack = onBack) {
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
    SettingsScaffold(title = "Anki Browser", onBack = onBack) {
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

/** Placeholder label for a line the user hasn't named yet. */
private const val AUTO_LABEL_PREFIX = "Line "

/**
 * Preview fields sub-screen (Settings → Anki → Preview fields): decides what
 * the duplicate-card preview (the note-card icon in dictionary results) shows.
 * Each row is one line of the preview. The row's label is what the line is
 * called and its field names are the candidate Anki fields for it — the first
 * one the card actually has is displayed, so a single "Word" line correlated
 * to `Expression`, `Word` and `Vocab` serves every note type in the deck.
 *
 * With no rows the preview lists every field the card has, which is why the
 * FAB adds a *named* line rather than a field directly: a new line starts
 * unusable and only becomes part of the preview once it has a candidate field,
 * so a half-configured row can never silently blank a line out.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PreviewFieldsScreen(
    settings: AnkiSettings,
    modelFields: Map<String, List<String>>,
    onRefreshFields: (String) -> Unit,
    onUpdate: (AnkiSettings) -> Unit,
    onBack: () -> Unit
) {
    val rows = settings.previewFields
    // Index of the row whose field picker is open; null when none.
    var picking by remember { mutableStateOf<Int?>(null) }
    var showClearDialog by remember { mutableStateOf(false) }

    // The candidate list comes from the note types the card formats actually
    // use, so it is the user's real collection rather than a guess. Missing
    // models fetch in the background; `onRefreshFields` is a no-op when cached.
    LaunchedEffect(settings.cardFormats) {
        settings.cardFormats.map { it.model }
            .filter { it.isNotBlank() }
            .distinct()
            .forEach(onRefreshFields)
    }

    fun updateRow(index: Int, row: AnkiPreviewField) {
        val next = rows.toMutableList()
        if (index !in next.indices) return
        next[index] = row
        onUpdate(settings.copy(previewFields = next))
    }

    fun move(from: Int, to: Int) {
        if (from == to || from !in rows.indices || to !in rows.indices) return
        val next = rows.toMutableList()
        next.add(to, next.removeAt(from))
        onUpdate(settings.copy(previewFields = next))
    }

    SettingsScaffold(
        title = "Preview fields",
        onBack = onBack,
        floatingActionButton = {
            FloatingActionButton(
                onClick = {
                    onUpdate(
                        settings.copy(
                            previewFields = rows + AnkiPreviewField(
                                label = AUTO_LABEL_PREFIX + (rows.size + 1),
                                fieldNames = emptyList()
                            )
                        )
                    )
                }
            ) {
                Icon(Icons.Filled.Add, contentDescription = "Add preview line")
            }
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Clear fields: remove every line the user configured.
                Button(
                    onClick = { showClearDialog = true },
                    enabled = rows.isNotEmpty(),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    ),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Filled.Delete, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Clear Fields")
                }
                // Use Default: toggle between the lines configured below and
                // every field the card has. When default is in force the
                // configured lines stay (greyed out), they just don't drive
                // the preview.
                Button(
                    onClick = {
                        onUpdate(settings.copy(previewUseDefault = !settings.previewUseDefault))
                    },
                    enabled = rows.isNotEmpty(),
                    colors = if (settings.previewUseDefault) {
                        // Filled (highlight) only while default is in force.
                        ButtonDefaults.buttonColors()
                    } else {
                        ButtonDefaults.outlinedButtonColors()
                    },
                    border = if (settings.previewUseDefault) {
                        null
                    } else {
                        ButtonDefaults.outlinedButtonBorder()
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Use Default")
                }
            }
            PreferenceGroupSpacer()
            val rowsEnabled = !settings.previewUseDefault
            rows.forEachIndexed { index, row ->
                PreviewFieldRow(
                    row = row,
                    enabled = rowsEnabled,
                    onLabelChange = { updateRow(index, row.copy(label = it)) },
                    onRemoveField = { name ->
                        updateRow(index, row.copy(fieldNames = row.fieldNames - name))
                    },
                    onPickFields = { picking = index },
                    onDelete = {
                        onUpdate(settings.copy(previewFields = rows.filterIndexed { i, _ -> i != index }))
                    },
                    onMoveUp = { move(index, index - 1) },
                    onMoveDown = { move(index, index + 1) },
                    canMoveUp = index > 0,
                    canMoveDown = index < rows.lastIndex
                )
            }
            if (rows.isEmpty()) {
                Text(
                    "No preview lines — the preview shows every field the card has.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                )
            }
            Spacer(Modifier.height(96.dp))
        }
    }

    if (showClearDialog) {
        AlertDialog(
            onDismissRequest = { showClearDialog = false },
            title = { Text("Clear fields?") },
            text = {
                Text(
                    "Remove all ${rows.size} preview line${if (rows.size == 1) "" else "s"} " +
                        "and show every field the card has? This cannot be undone."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showClearDialog = false
                        onUpdate(
                            settings.copy(
                                previewFields = emptyList(),
                                previewUseDefault = true
                            )
                        )
                    }
                ) { Text("Clear") }
            },
            dismissButton = {
                TextButton(onClick = { showClearDialog = false }) { Text("Cancel") }
            }
        )
    }

    val index = picking
    if (index != null && index < rows.size) {
        val knownFields = modelFields.values.flatten().distinct().sorted()
        PreviewFieldPickerDialog(
            knownFields = knownFields,
            selected = rows[index].fieldNames,
            onDismiss = { picking = null },
            onConfirm = { chosen ->
                val row = rows[index]
                // A line the user hasn't named yet takes the name of the field
                // they just picked, so a new line is usable straight away
                // instead of reading "Line 3" forever.
                val autoLabel = !row.isConfigured &&
                    row.label.startsWith(AUTO_LABEL_PREFIX) &&
                    chosen.isNotEmpty()
                updateRow(
                    index,
                    row.copy(
                        label = if (autoLabel) chosen.first() else row.label,
                        fieldNames = chosen
                    )
                )
                picking = null
            }
        )
    }
}

/**
 * One configured preview line: its label in a *filled* text box (delete icon
 * inside, trailing), the stacked move arrows next to it, and the Anki fields
 * feeding it as removable chips on a single horizontally scrollable line.
 *
 * [enabled] is false when "Use Default" is in force: the row is greyed out
 * (its stored value keeps previewing nothing) but never deleted, so flipping
 * the toggle back restores the user's own lines untouched.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PreviewFieldRow(
    row: AnkiPreviewField,
    enabled: Boolean,
    onLabelChange: (String) -> Unit,
    onRemoveField: (String) -> Unit,
    onPickFields: () -> Unit,
    onDelete: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    canMoveUp: Boolean,
    canMoveDown: Boolean
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (enabled) 1f else 0.38f)
            .padding(horizontal = 16.dp, vertical = 6.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            TextField(
                value = row.label,
                onValueChange = onLabelChange,
                label = { Text("Label") },
                singleLine = true,
                enabled = enabled,
                trailingIcon = {
                    IconButton(onClick = onDelete, enabled = enabled) {
                        Icon(Icons.Filled.Delete, contentDescription = "Delete line")
                    }
                },
                modifier = Modifier.weight(1f)
            )
            // Stacked (vertical) arrows instead of side-by-side IconButtons:
            // one narrow control column instead of a wide button row.
            CompositionLocalProvider(
                LocalMinimumInteractiveComponentEnforcement provides false
            ) {
                Column {
                    IconButton(
                        onClick = onMoveUp,
                        enabled = enabled && canMoveUp,
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            Icons.Filled.KeyboardArrowUp,
                            contentDescription = "Move up",
                            modifier = Modifier.size(24.dp)
                        )
                    }
                    IconButton(
                        onClick = onMoveDown,
                        enabled = enabled && canMoveDown,
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            Icons.Filled.KeyboardArrowDown,
                            contentDescription = "Move down",
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }
            }
        }
        // Chips scroll horizontally; the `+` picker button stays parked at the
        // right. The scroll viewport fades its content out at the trailing
        // edge with an alpha (DstIn) blend, so chips dissolve into whatever is
        // behind them — true transparency, no background-color match needed.
        if (row.fieldNames.isEmpty()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    "No Anki fields — this line is not shown in the preview",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = onPickFields, enabled = enabled) {
                    Icon(Icons.Filled.Add, contentDescription = "Choose Anki fields")
                }
            }
        } else {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .graphicsLayer {
                            compositingStrategy = CompositingStrategy.Offscreen
                        }
                        .drawWithContent {
                            drawContent()
                            drawRect(brush = fadeToTransparent, blendMode = BlendMode.DstIn)
                        }
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                    ) {
                        row.fieldNames.forEach { name ->
                            FilterChip(
                                selected = true,
                                onClick = { onRemoveField(name) },
                                enabled = enabled,
                                label = { Text(name, maxLines = 1) },
                                trailingIcon = {
                                    Icon(
                                        Icons.Filled.Close,
                                        contentDescription = null,
                                        modifier = Modifier.size(FilterChipDefaults.IconSize)
                                    )
                                }
                            )
                        }
                    }
                }
                IconButton(onClick = onPickFields, enabled = enabled) {
                    Icon(Icons.Filled.Add, contentDescription = "Choose Anki fields")
                }
            }
        }
    }
}

/**
 * Multi-select over the union of the configured note types' fields, with a
 * free-text box for a field name the backend hasn't reported (or a collection
 * we can't list). Selection order is the order they were picked, which is the
 * order the preview tries them in.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PreviewFieldPickerDialog(
    knownFields: List<String>,
    selected: List<String>,
    onDismiss: () -> Unit,
    onConfirm: (List<String>) -> Unit
) {
    var custom by remember { mutableStateOf("") }
    var chosen by remember(selected) { mutableStateOf(selected) }

    CompactAlertDialog(
        onDismissRequest = onDismiss,
        title = "Anki fields",
        confirmButton = {
            TextButton(onClick = { onConfirm(chosen) }) { Text("Done") }
        }
    ) {
        OutlinedTextField(
            value = custom,
            onValueChange = { custom = it },
            label = { Text("Other field name") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(8.dp))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 320.dp)
                .verticalScroll(rememberScrollState())
        ) {
            (knownFields + chosen.filter { it !in knownFields }).forEach { name ->
                val isOn = chosen.contains(name)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clickable {
                            chosen = if (isOn) {
                                chosen - name
                            } else {
                                chosen + name
                            }
                        }
                        .padding(end = 8.dp)
                ) {
                    Checkbox(
                        checked = isOn,
                        // The whole row toggles (same reason as RadioPreferenceRow):
                        // the box itself is layout, not the hit target.
                        onCheckedChange = null
                    )
                    Text(
                        name,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(start = 8.dp)
                    )
                }
            }
            if (knownFields.isEmpty()) {
                Text(
                    "No note-type fields loaded yet. Configure a deck and model in Card " +
                            "setup, or type the field name above.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 8.dp)
                )
            }
        }
        if (custom.isNotBlank()) {
            Spacer(Modifier.height(8.dp))
            TextButton(
                onClick = {
                    val name = custom.trim()
                    if (name.isNotEmpty() && name !in chosen) chosen = chosen + name
                    custom = ""
                }
            ) {
                Text("Add \"$custom\"")
            }
        }
    }
}

private fun browserSummary(settings: AnkiSettings): String =
    "Swipe left: ${swipeActionLabel(settings.swipeLeftAction)} · " +
        "Swipe right: ${swipeActionLabel(settings.swipeRightAction)}"

private fun previewFieldsSummary(settings: AnkiSettings): String {
    if (settings.previewUseDefault || settings.previewFields.isEmpty()) {
        return "All card fields"
    }
    val rows = settings.previewFields
    val lines = "${rows.size} line${if (rows.size == 1) "" else "s"}"
    val inactive = rows.count { !it.isConfigured }
    // Surfaced here because a line with no Anki field silently shows nothing,
    // which otherwise reads as the setting not being applied.
    return if (inactive > 0) "$lines · $inactive with no field" else lines
}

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
 * Handlebars sub-screen (Settings → Anki → Handlebars): a full-screen code
 * editor for the Yomitan field template. It opens straight into the editor; the
 * top toolbar carries Find, Save, Load file and Restore defaults (left to
 * right). Find opens a case-insensitive search bar over the editor.
 */
@Composable
private fun HandlebarsScreen(
    settings: AnkiSettings,
    defaultSource: String,
    onValidate: (String) -> String?,
    onUpdate: (AnkiSettings) -> Unit,
    onBack: () -> Unit
) {
    val effectiveSaved = settings.fieldTemplate.ifBlank { defaultSource }
    var text by remember { mutableStateOf(effectiveSaved) }
    var warning by remember { mutableStateOf<String?>(null) }
    var showResetDialog by remember { mutableStateOf(false) }
    var showUnsavedDialog by remember { mutableStateOf(false) }
    val dirty = text != effectiveSaved
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f

    // Find (Ctrl+F-style): CodeView holds the match list, this screen owns the
    // query and the "3 / 12" counter shown next to the search field.
    val editorController = remember { HandlebarsEditorController() }
    var searchOpen by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var matchCount by remember { mutableStateOf(0) }
    var matchIndex by remember { mutableStateOf(0) }
    val searchFocus = remember { FocusRequester() }

    fun runSearch(query: String) {
        searchQuery = query
        matchCount = editorController.search(query)
        matchIndex = if (matchCount > 0) 1 else 0
    }

    fun stepSearch(forward: Boolean) {
        if (matchCount == 0) return
        if (forward) {
            editorController.next()
            matchIndex = if (matchIndex >= matchCount) 1 else matchIndex + 1
        } else {
            editorController.prev()
            matchIndex = if (matchIndex <= 1) matchCount else matchIndex - 1
        }
    }

    fun closeSearch() {
        searchOpen = false
        searchQuery = ""
        matchCount = 0
        matchIndex = 0
        editorController.clear()
    }

    LaunchedEffect(searchOpen) {
        if (searchOpen) searchFocus.requestFocus()
    }

    // Save validates first: an invalid template is never persisted and instead
    // surfaces its compile error so the user can fix it.
    fun save(): Boolean {
        val error = onValidate(text)
        if (error != null) {
            warning = error
            return false
        }
        onUpdate(settings.copy(fieldTemplate = text))
        return true
    }

    val openDocument = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch(Dispatchers.IO) {
                val loaded = runCatching {
                    context.contentResolver.openInputStream(uri)?.bufferedReader()
                        ?.use { it.readText() }
                }.getOrNull()
                withContext(Dispatchers.Main) {
                    if (loaded == null) {
                        warning = "Could not read the selected file"
                    } else {
                        // Loading replaces the editor and immediately saves
                        // (validating first), so an invalid file is refused with
                        // its error shown instead of being silently kept.
                        text = loaded
                        save()
                    }
                }
            }
        }
    }

    BackHandler { if (dirty) showUnsavedDialog = true else onBack() }

    SettingsScaffold(
        title = "Handlebars",
        onBack = { if (dirty) showUnsavedDialog = true else onBack() },
        actions = {
            IconButton(onClick = { if (searchOpen) closeSearch() else searchOpen = true }) {
                Icon(Icons.Filled.Search, contentDescription = "Find")
            }
            IconButton(onClick = { save() }) {
                Icon(Icons.Filled.Save, contentDescription = "Save")
            }
            IconButton(onClick = { openDocument.launch(arrayOf("text/plain", "*/*")) }) {
                Icon(Icons.Filled.FileOpen, contentDescription = "Load file")
            }
            IconButton(onClick = { showResetDialog = true }) {
                Icon(
                    Icons.Filled.SettingsBackupRestore,
                    contentDescription = "Restore defaults"
                )
            }
        }
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            if (searchOpen) {
                HandlebarsSearchBar(
                    query = searchQuery,
                    matchIndex = matchIndex,
                    matchCount = matchCount,
                    focusRequester = searchFocus,
                    onQueryChange = { runSearch(it) },
                    onPrev = { stepSearch(false) },
                    onNext = { stepSearch(true) },
                    onClose = { closeSearch() }
                )
            }
            HandlebarsCodeEditor(
                value = text,
                onValueChange = { text = it },
                isDark = isDark,
                controller = editorController,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .imePadding()
            )
        }
    }

    warning?.let { message ->
        AlertDialog(
            onDismissRequest = { warning = null },
            title = { Text("Template not saved") },
            text = { Text(message) },
            confirmButton = {
                TextButton(onClick = { warning = null }) { Text("OK") }
            }
        )
    }

    if (showResetDialog) {
        AlertDialog(
            onDismissRequest = { showResetDialog = false },
            title = { Text("Restore defaults?") },
            text = {
                Text(
                    "This replaces the editor with the bundled Yomitan template " +
                        "and saves it. Any custom source is lost."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showResetDialog = false
                        text = defaultSource
                        onUpdate(settings.copy(fieldTemplate = ""))
                    }
                ) { Text("Restore") }
            },
            dismissButton = {
                TextButton(onClick = { showResetDialog = false }) { Text("Cancel") }
            }
        )
    }

    if (showUnsavedDialog) {
        AlertDialog(
            onDismissRequest = { showUnsavedDialog = false },
            title = { Text("Discard changes?") },
            text = { Text("You have unsaved changes to this template.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showUnsavedDialog = false
                        onBack()
                    }
                ) { Text("Discard") }
            },
            dismissButton = {
                TextButton(onClick = { showUnsavedDialog = false }) {
                    Text("Keep editing")
                }
            }
        )
    }
}

/**
 * Find bar for the Handlebars editor: a case-insensitive query field, a
 * `current / total` counter and previous/next/close buttons. Matches are
 * highlighted in the editor and the current one is scrolled into view.
 */
@Composable
private fun HandlebarsSearchBar(
    query: String,
    matchIndex: Int,
    matchCount: Int,
    focusRequester: FocusRequester,
    onQueryChange: (String) -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onClose: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        OutlinedTextField(
            value = query,
            onValueChange = onQueryChange,
            singleLine = true,
            placeholder = { Text("Find") },
            textStyle = MaterialTheme.typography.bodyMedium,
            modifier = Modifier
                .weight(1f)
                .focusRequester(focusRequester)
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = if (matchCount == 0) "0/0" else "$matchIndex/$matchCount",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 4.dp)
        )
        IconButton(onClick = onPrev, enabled = matchCount > 0) {
            Icon(Icons.Filled.KeyboardArrowUp, contentDescription = "Previous match")
        }
        IconButton(onClick = onNext, enabled = matchCount > 0) {
            Icon(Icons.Filled.KeyboardArrowDown, contentDescription = "Next match")
        }
        IconButton(onClick = onClose) {
            Icon(Icons.Filled.Close, contentDescription = "Close search")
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
    fieldLoadError: String?,
    listsLoading: Boolean,
    listsError: String?,
    onUpdate: (AnkiSettings) -> Unit,
    onRefreshLists: () -> Unit,
    onRefreshFields: (String) -> Unit,
    onBack: () -> Unit
) {
    var selectedTab by remember { mutableIntStateOf(0) }
    var showDeleteDialog by remember { mutableStateOf(false) }
    val formats = settings.cardFormats
    val selected = selectedTab.coerceIn(0, (formats.size - 1).coerceAtLeast(0))

    SettingsScaffold(title = "Card setup", onBack = onBack) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
        ) {
            PreferenceGroupHeader("Overwrite rule")
            SwitchPreferenceRow(
                title = "Universal Overwrite Rule",
                checked = settings.useUniversalOverwrite,
                onCheckedChange = {
                    onUpdate(settings.copy(useUniversalOverwrite = it))
                }
            )
            if (settings.useUniversalOverwrite) {
                OverwriteModeDropdown(
                    label = "Overwrite rule",
                    selected = settings.universalOverwriteMode,
                    onSelect = {
                        onUpdate(settings.copy(universalOverwriteMode = it))
                    },
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                )
            }

            ScrollableTabRow(
                selectedTabIndex = selected,
                edgePadding = 0.dp,
                // Drawn outside the tab row: the row's own divider only spans the
                // tabs, so with one or two formats it stopped mid-page.
                divider = {}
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
            HorizontalDivider(modifier = Modifier.fillMaxWidth())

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
            fieldLoadError?.let {
                Text(
                    "Could not load fields: $it",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = 16.dp)
                )
            }
            // Delete sits on the same line as the reload button and removes
            // the currently selected format; a single format cannot be
            // deleted. The two split the width 50/50 when both are visible.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (formats.size > 1) {
                    val formatToDelete = formats.getOrNull(selected)
                    Button(
                        onClick = { showDeleteDialog = true },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        ),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Filled.Delete, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Delete")
                    }
                }
                OutlinedButton(
                    onClick = onRefreshLists,
                    enabled = !listsLoading,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Filled.Refresh, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Refresh Anki")
                }
            }

            if (showDeleteDialog) {
                AlertDialog(
                    onDismissRequest = { showDeleteDialog = false },
                    title = { Text("Delete format?") },
                    text = {
                        Text(
                            "Delete \"${formats.getOrNull(selected)?.name ?: "this format"}\" " +
                                "and its card configuration? This cannot be undone."
                        )
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            showDeleteDialog = false
                            onUpdate(
                                settings.copy(
                                    cardFormats = formats.filterIndexed { i, _ -> i != selected }
                                )
                            )
                            selectedTab = (selected - 1).coerceAtLeast(0)
                        }) { Text("Delete") }
                    },
                    dismissButton = {
                        TextButton(onClick = { showDeleteDialog = false }) {
                            Text("Cancel")
                        }
                    }
                )
            }

            formats.getOrNull(selected)?.let { format ->
                SwitchPreferenceRow(
                    title = "Load in Anki browser",
                    subtitle = "Include this format in the Anki tab",
                    checked = format.enabledInBrowser,
                    onCheckedChange = { enabled ->
                        val list = formats.toMutableList()
                        list[selected] = list[selected].copy(enabledInBrowser = enabled)
                        onUpdate(settings.copy(cardFormats = list))
                    }
                )
                CardFormatEditor(
                    format = format,
                    decks = decks,
                    models = models,
                    modelFields = modelFields[format.model],
                    listsLoading = listsLoading,
                    markers = settings.availableMarkers,
                    useUniversalOverwrite = settings.useUniversalOverwrite,
                    onLoadFields = { onRefreshFields(format.model) },
                    onRefreshLists = onRefreshLists,
                    onChange = { next ->
                        val list = formats.toMutableList()
                        list[selected] = next
                        onUpdate(settings.copy(cardFormats = list))
                    }
                )
            }
            Spacer(Modifier.height(4.dp))
        }
    }
}

/**
 * Overwrite-rule dropdown: the universal rule here, one field's rule in its picker.
 * It always spans its container so it lines up with the search box above it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OverwriteModeDropdown(
    label: String,
    selected: OverwriteMode,
    onSelect: (OverwriteMode) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    var modesExpanded by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(
        expanded = modesExpanded && enabled,
        onExpandedChange = { modesExpanded = it },
        modifier = modifier
    ) {
        OutlinedTextField(
            value = selected.label,
            onValueChange = {},
            readOnly = true,
            enabled = enabled,
            singleLine = true,
            label = { Text(label) },
            trailingIcon = {
                if (enabled) ExposedDropdownMenuDefaults.TrailingIcon(modesExpanded)
            },
            modifier = Modifier
                .fillMaxWidth()
                .menuAnchor(MenuAnchorType.PrimaryNotEditable)
        )
        if (enabled) {
            ExposedDropdownMenu(
                expanded = modesExpanded,
                onDismissRequest = { modesExpanded = false }
            ) {
                OverwriteMode.values().forEach { mode ->
                    DropdownMenuItem(
                        text = { Text(mode.label) },
                        onClick = {
                            onSelect(mode)
                            modesExpanded = false
                        }
                    )
                }
            }
        }
    }
}

/**
 * Button-style picker shown at the start of each card format: the small
 * Material-3 "+" options (one glyph, only the container differs) so every
 * choice looks like it belongs to the same UI. Each shape (circle, diamond,
 * rounded square, square) comes in filled / tonal / outlined, plus Minimal
 * (bare plus) and None (no button). The button color in results follows the
 * card state (new / duplicate / overwrite), not the theme.
 */
@Composable
private fun ButtonStylePicker(
    selected: AddNoteIcon,
    onSelect: (AddNoteIcon) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("Button style", style = MaterialTheme.typography.titleSmall)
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

/** Alpha ramp for the chip scroll fade: stays fully visible until the last
 *  ~12% of the viewport, then dissolves to nothing at the right edge. */
private val fadeToTransparent = Brush.horizontalGradient(
    0f to Color.Black,
    0.88f to Color.Black,
    1f to Color.Transparent
)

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
private fun AnkiDiamondPreview(filled: Boolean, outlined: Boolean) {
    Box(
        modifier = Modifier.size(18.dp),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .rotate(45f)
                .clip(RoundedCornerShape(4.dp))
                .then(
                    when {
                        outlined -> Modifier.border(
                            1.5.dp, AnkiPreviewGreen, RoundedCornerShape(4.dp)
                        )
                        filled -> Modifier.background(AnkiPreviewGreen)
                        else -> Modifier.background(AnkiPreviewGreenContainer)
                    }
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                Icons.Filled.Add,
                contentDescription = null,
                tint = if (filled) Color.White else AnkiPreviewGreen,
                modifier = Modifier
                    .size(11.dp)
                    .rotate(-45f)
            )
        }
    }
}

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
    // The diamond's rotated box: filled/tonal/outlined container variants.
    when (style) {
        AddNoteIcon.DIAMOND_FILLED -> AnkiDiamondPreview(filled = true, outlined = false)
        AddNoteIcon.DIAMOND -> AnkiDiamondPreview(filled = false, outlined = false)
        AddNoteIcon.DIAMOND_OUTLINED -> AnkiDiamondPreview(filled = false, outlined = true)
        AddNoteIcon.NONE -> Icon(
            Icons.Filled.Block,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
            modifier = Modifier.size(20.dp)
        )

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

        AddNoteIcon.ROUNDED_FILLED -> Box(
            modifier = box
                .clip(RoundedCornerShape(7.dp))
                .background(AnkiPreviewGreen),
            contentAlignment = Alignment.Center
        ) { glyph(Color.White) }

        AddNoteIcon.ROUNDED -> Box(
            modifier = box
                .clip(RoundedCornerShape(7.dp))
                .background(AnkiPreviewGreenContainer),
            contentAlignment = Alignment.Center
        ) { glyph(AnkiPreviewGreen) }

        AddNoteIcon.ROUNDED_OUTLINED -> Box(
            modifier = box
                .clip(RoundedCornerShape(7.dp))
                .border(1.5.dp, AnkiPreviewGreen, RoundedCornerShape(7.dp)),
            contentAlignment = Alignment.Center
        ) { glyph(AnkiPreviewGreen) }

        AddNoteIcon.SQUARE_FILLED -> Box(
            modifier = box
                .clip(RoundedCornerShape(0.dp))
                .background(AnkiPreviewGreen),
            contentAlignment = Alignment.Center
        ) { glyph(Color.White) }

        AddNoteIcon.SQUARE -> Box(
            modifier = box
                .clip(RoundedCornerShape(0.dp))
                .background(AnkiPreviewGreenContainer),
            contentAlignment = Alignment.Center
        ) { glyph(AnkiPreviewGreen) }

        AddNoteIcon.SQUARE_OUTLINED -> Box(
            modifier = box
                .clip(RoundedCornerShape(0.dp))
                .border(1.5.dp, AnkiPreviewGreen, RoundedCornerShape(0.dp)),
            contentAlignment = Alignment.Center
        ) { glyph(AnkiPreviewGreen) }

        AddNoteIcon.MINIMAL -> Box(
            modifier = box,
            contentAlignment = Alignment.Center
        ) { glyph(AnkiPreviewGreen) }
    }
}

private fun buttonStyleLabel(style: AddNoteIcon): String = when (style) {
    AddNoteIcon.NONE -> "None"
    AddNoteIcon.FILLED, AddNoteIcon.TONAL, AddNoteIcon.OUTLINED -> "Circle"
    AddNoteIcon.DIAMOND_FILLED, AddNoteIcon.DIAMOND, AddNoteIcon.DIAMOND_OUTLINED -> "Diamond"
    AddNoteIcon.ROUNDED_FILLED, AddNoteIcon.ROUNDED, AddNoteIcon.ROUNDED_OUTLINED -> "Rounded"
    AddNoteIcon.SQUARE_FILLED, AddNoteIcon.SQUARE, AddNoteIcon.SQUARE_OUTLINED -> "Square"
    AddNoteIcon.MINIMAL -> "Minimal"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CardFormatEditor(
    format: AnkiCardFormat,
    decks: List<String>?,
    models: List<String>?,
    modelFields: List<String>?,
    listsLoading: Boolean,
    markers: List<String>,
    useUniversalOverwrite: Boolean,
    onLoadFields: () -> Unit,
    onRefreshLists: () -> Unit,
    onChange: (AnkiCardFormat) -> Unit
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
            OutlinedTextField(
                value = format.name,
                onValueChange = { onChange(format.copy(name = it)) },
                label = { Text("Format name") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            NamePicker(
                label = "Deck",
                value = format.deck,
                options = decks,
                loading = listsLoading,
                onSelect = { onChange(format.copy(deck = it)) },
                onRetry = onRefreshLists
            )
            NamePicker(
                label = "Model (note type)",
                value = format.model,
                options = models,
                loading = listsLoading,
                onSelect = { onChange(format.copy(model = it)) },
                onRetry = onRefreshLists
            )
            if (!modelFields.isNullOrEmpty()) {
                modelFields.forEach { fieldName ->
                    ModelFieldEditor(
                        fieldName = fieldName,
                        field = format.fields[fieldName] ?: AnkiField(),
                        markers = markers,
                        useUniversalOverwrite = useUniversalOverwrite,
                        onChange = { next ->
                            onChange(format.copy(fields = format.fields + (fieldName to next)))
                        }
                    )
                }
            } else {
                // No model fields to edit. When a model IS selected this is a
                // load/fetch problem — offer the retry. When no deck/model is
                // selected there is nothing to configure against: manual
                // field editing is gone (it invited names the note type does
                // not have), so just say what is needed.
                if (format.model.isNotBlank()) {
                    OutlinedButton(onClick = onLoadFields) {
                        Text("Load model fields")
                    }
                } else {
                    Text(
                        "Select a deck and note type to start adding fields",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

/**
 * One model field row: the field name, a clickable element showing what will be
 * sent, and nothing else — the overwrite rule moved into the picker so the
 * whole configuration for a field lives in one place.
 */
@Composable
private fun ModelFieldEditor(
    fieldName: String,
    field: AnkiField,
    markers: List<String>,
    useUniversalOverwrite: Boolean,
    onChange: (AnkiField) -> Unit
) {
    var pickerOpen by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            fieldName,
            style = MaterialTheme.typography.titleSmall
        )
        FieldValueButton(field = field) { pickerOpen = true }
    }
    if (pickerOpen) {
        MarkerPickerDialog(
            title = "Send to $fieldName",
            field = field,
            markers = markers,
            useUniversalOverwrite = useUniversalOverwrite,
            onDismiss = { pickerOpen = false },
            onConfirm = {
                onChange(it)
                pickerOpen = false
            }
        )
    }
}

/**
 * The clickable stand-in for what used to be a text box. It is a button
 * because the value is a *choice* out of the template's markers — an editable
 * box invites typing a marker name by hand and getting it subtly wrong, which
 * renders as `{exprssion-render-error}` on every card with no hint why. The
 * custom entry in the picker still allows free text for the cases where a
 * template needs it.
 */
@Composable
private fun FieldValueButton(field: AnkiField, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .clickable(onClick = onClick)
            .padding(start = 12.dp, end = 8.dp, top = 12.dp, bottom = 12.dp)
    ) {
        Text(
            text = field.value.ifBlank { "Choose what to send" },
            style = MaterialTheme.typography.bodyMedium,
            fontFamily = if (field.value.isBlank()) null else FontFamily.Monospace,
            color = if (field.value.isBlank()) {
                MaterialTheme.colorScheme.onSurfaceVariant
            } else {
                MaterialTheme.colorScheme.onSurface
            },
            modifier = Modifier.weight(1f)
        )
        Icon(
            Icons.Filled.ArrowDropDown,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/**
 * Field picker (Settings → Anki → Card setup): this field's overwrite rule at
 * the top, a search box under it, then the markers themselves — the custom
 * entry first, as the first option in the list rather than a separate control
 * above it, so free text reads as one more choice instead of a different kind
 * of thing.
 *
 * The list is whatever `AnkiFieldMarkers` extracted from the template plus the
 * app's own markers — no baked-in list — so a marker the user wrote into their
 * template is offered here, and one they deleted from it disappears.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MarkerPickerDialog(
    title: String,
    field: AnkiField,
    markers: List<String>,
    useUniversalOverwrite: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (AnkiField) -> Unit
) {
    var query by remember { mutableStateOf("") }
    var overwriteMode by remember { mutableStateOf(field.overwriteMode) }

    // The saved value belongs to exactly one of the two kinds of choice, so it
    // seeds one and not the other: a listed marker selects its radio and leaves
    // the custom box empty, anything else is the custom text.
    val savedIsListed = remember(field.value, markers) { markers.any { field.value == "{$it}" } }
    var chosenMarker by remember { mutableStateOf(if (savedIsListed) field.value else null) }
    var customText by remember { mutableStateOf(if (savedIsListed) "" else field.value) }
    var customActive by remember { mutableStateOf(!savedIsListed) }

    val shown = remember(query, markers) { AnkiFieldMarkers.filter(markers, query) }
    val result = if (customActive) customText else chosenMarker ?: ""

    CompactAlertDialog(
        onDismissRequest = onDismiss,
        title = title,
        modifier = Modifier.heightIn(max = 560.dp),
        confirmButton = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(
                    onClick = { onConfirm(field.copy(value = "", overwriteMode = overwriteMode)) }
                ) {
                    Text("Clear")
                }
                TextButton(
                    onClick = { onConfirm(field.copy(value = result, overwriteMode = overwriteMode)) }
                ) {
                    Text("Done")
                }
            }
        }
    ) {
        Column(
            modifier = Modifier.heightIn(max = 460.dp)
        ) {
            // Universal rule covers every field, so a per-field rule would be a
            // lie — hide the dropdown entirely when it is in force.
            if (!useUniversalOverwrite) {
                OverwriteModeDropdown(
                    label = "On duplicate",
                    selected = overwriteMode,
                    onSelect = { overwriteMode = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                )
            }
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("Search fields") },
                singleLine = true,
                shape = RoundedCornerShape(28.dp),
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { query = "" }) {
                            Icon(Icons.Filled.Close, contentDescription = "Clear search")
                        }
                    }
                },
                colors = OutlinedTextFieldDefaults.colors(
                    unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            )
            HorizontalDivider()

            // Only the list under the rule scrolls: the rule and the search box
            // above it stay put, so the field being edited never scrolls away.
            Column(
                modifier = Modifier
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState())
            ) {
                CustomMarkerRow(
                    value = customText,
                    selected = customActive,
                    onChange = {
                        customText = it
                        // Typing *is* choosing the custom entry; the listed
                        // marker it may have been shadowing stops being the answer.
                        customActive = true
                        chosenMarker = null
                    },
                    onSelect = {
                        customActive = true
                        chosenMarker = null
                    },
                    onConfirm = {
                        customActive = true
                        chosenMarker = null
                        onConfirm(field.copy(value = customText, overwriteMode = overwriteMode))
                    },
                    modifier = Modifier.padding(top = 8.dp)
                )
                if (shown.isEmpty()) {
                    Text(
                        text = if (query.isBlank()) {
                            "No fields available. Check your Handlebars template."
                        } else {
                            "No field matches \"$query\"."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
                    )
                } else {
                    shown.forEach { marker ->
                        RadioPreferenceRow(
                            title = "{$marker}",
                            selected = !customActive && chosenMarker == "{$marker}",
                            onClick = {
                                chosenMarker = "{$marker}"
                                customActive = false
                            },
                            // Double tap is the shortcut for "pick this and apply
                            // it now", equivalent to tapping Done.
                            onDoubleClick = {
                                onConfirm(
                                    field.copy(
                                        value = "{$marker}",
                                        overwriteMode = overwriteMode
                                    )
                                )
                            }
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
            }
        }
    }
}

/**
 * The custom entry, drawn as the first option in the list.
 *
 * It keeps its own text: picking a listed marker never writes itself into this
 * box, because the box is where the user *types* — mirroring a radio choice
 * into it made a hand-written marker look like it had been picked from the
 * list, and made the next keystroke silently discard the choice.
 *
 * The field is underline-only and carries no padding of its own, so its text
 * starts on the same 16dp the marker titles below use and the rule runs out to
 * the radio: the row reads as one more line of the list rather than a control
 * dropped into it.
 *
 * The radio matches the marker rows exactly (same slot, same `onClick = null`
 * so it is not inflated to the 48dp touch target the rows themselves provide),
 * and the whole row selects the custom entry, as [RadioPreferenceRow] does.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CustomMarkerRow(
    value: String,
    selected: Boolean,
    onChange: (String) -> Unit,
    onSelect: () -> Unit,
    onConfirm: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .sizeIn(minHeight = 56.dp)
            .combinedClickable(onClick = onSelect, onDoubleClick = onConfirm),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(start = 16.dp, end = 16.dp)
        ) {
            BasicTextField(
                value = value,
                onValueChange = onChange,
                singleLine = true,
                textStyle = MaterialTheme.typography.titleLarge.copy(
                    fontSize = 16.sp,
                    color = MaterialTheme.colorScheme.onSurface
                ),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 10.dp),
                decorationBox = { innerTextField ->
                    Box {
                        if (value.isEmpty()) {
                            Text(
                                text = "{custom-field}",
                                fontSize = 16.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                            )
                        }
                        innerTextField()
                    }
                }
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outline)
        }
        Spacer(Modifier.width(4.dp))
        RadioButton(
            selected = selected,
            onClick = null,
            modifier = Modifier.padding(end = 16.dp)
        )
    }
}


/**
 * Deck / note-type picker: a choice, not a text field.
 *
 * This used to be an `ExposedDropdownMenuBox` anchored as
 * [MenuAnchorType.PrimaryEditable] that persisted whatever was typed, on every
 * keystroke, so a name Anki had never heard of was accepted and only surfaced
 * at add time as "Deck \"…\" not found in AnkiDroid — create it there first",
 * after the screenshot prompt, the source prompt and the OCR. A deck or note
 * type is something the backend has to already know about, so the only valid
 * input is one it reported.
 *
 * When the lists cannot be fetched the picker is disabled and offers a retry
 * beside it rather than degrading back into free text; the saved value stays
 * visible so the user can see what they had.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NamePicker(
    label: String,
    value: String,
    options: List<String>?,
    loading: Boolean,
    onSelect: (String) -> Unit,
    onRetry: () -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    val selectable = !loading && options != null && options.isNotEmpty()
    Row(verticalAlignment = Alignment.CenterVertically) {
        ExposedDropdownMenuBox(
            expanded = expanded && selectable,
            onExpandedChange = { expanded = it },
            modifier = Modifier.weight(1f)
        ) {
            OutlinedTextField(
                value = value,
                onValueChange = {},
                readOnly = true,
                enabled = selectable,
                label = { Text(label) },
                singleLine = true,
                placeholder = {
                    Text(
                        when {
                            loading -> "Loading…"
                            options.isNullOrEmpty() -> "None found"
                            else -> "Choose…"
                        }
                    )
                },
                trailingIcon = {
                    ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded && selectable)
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .menuAnchor(MenuAnchorType.PrimaryNotEditable)
            )
            if (selectable) {
                ExposedDropdownMenu(
                    expanded = expanded,
                    onDismissRequest = { expanded = false }
                ) {
                    options.orEmpty().forEach { option ->
                        DropdownMenuItem(
                            text = { Text(option) },
                            onClick = {
                                onSelect(option)
                                expanded = false
                            }
                        )
                    }
                }
            }
        }
        if (!selectable && !loading) {
            Spacer(Modifier.width(4.dp))
            IconButton(onClick = onRetry) {
                Icon(
                    Icons.Filled.Refresh,
                    contentDescription = "Reload ${label.lowercase()}s",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

/**
 * AnkiDroid access state, always probed off the main thread: the checks hit
 * `PackageManager` and `ContentResolver.persistedUriPermissions`, both binder
 * round-trips into `system_server`, and doing four of them inline during
 * composition was a measurable part of the Settings → Anki stutter.
 */
private data class AnkiDroidAccessState(
    val installed: Boolean = false,
    val granted: Boolean = false,
    val mediaGranted: Boolean = false,
    val safGranted: Boolean = false
)

private fun probeAnkiDroidAccess(context: Context): AnkiDroidAccessState {
    if (!AnkiDroidBackend.isAnkiDroidInstalled(context)) return AnkiDroidAccessState()
    val safGranted = AnkiDroidMediaAccess.isGranted(context)
    return AnkiDroidAccessState(
        installed = true,
        granted = AnkiDroidBackend.hasReadWritePermission(context),
        mediaGranted = AnkiDroidBackend.canReadExternalMedia(context),
        safGranted = safGranted
    )
}

/**
 * AnkiDroid access (Settings → Anki → Connection): a single menu row whose
 * subtitle summarizes the current grant state; tapping it opens a popup with
 * the grant/revoke controls.
 */
@Composable
private fun AnkiDroidAccessRow() {
    val context = LocalContext.current
    var showAccessDialog by remember { mutableStateOf(false) }
    val lifecycleOwner = LocalLifecycleOwner.current
    // Re-probe on resume (returning from the system permission screens) and
    // after in-dialog grant/revoke actions.
    var refreshTick by remember { mutableIntStateOf(0) }
    DisposableEffect(lifecycleOwner, refreshTick) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) refreshTick++
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val access by produceState<AnkiDroidAccessState?>(null, refreshTick) {
        value = withContext(Dispatchers.IO) { probeAnkiDroidAccess(context) }
    }
    val state = access
    NavigationPreferenceRow(
        title = "AnkiDroid Access",
        subtitle = "Configure AnkiDroid permissions",
        onClick = { showAccessDialog = true }
    )
    if (showAccessDialog) {
        if (state != null) {
            AnkiDroidAccessDialog(
                state = state,
                onRefresh = { refreshTick++ },
                onDismiss = { showAccessDialog = false }
            )
        }
    }
}

/** Popup with the grant/revoke controls for AnkiDroid access + media. */
@Composable
private fun AnkiDroidAccessDialog(
    state: AnkiDroidAccessState,
    onRefresh: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { onRefresh() }
    val treeLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) AnkiDroidMediaAccess.setTreeUri(context, uri)
        onRefresh()
    }
    CompactAlertDialog(
        onDismissRequest = onDismiss,
        title = "AnkiDroid Access",
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } }
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            when {
                !state.installed -> Text(
                    "AnkiDroid is not installed — install it, or switch to AnkiConnect.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                else -> {
                    if (state.granted) {
                        Text(
                            "AnkiDroid access granted.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    } else {
                        Text(
                            "AnkiDroid is installed but MangaJisho cannot access it yet.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        FilledTonalButton(
                            onClick = {
                                launcher.launch(AnkiDroidBackend.READ_WRITE_PERMISSION)
                            }
                        ) {
                            Text("Grant access")
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    // Media access stays configurable independently of the
                    // database permission.
                    if (state.mediaGranted) {
                        Text(
                            "Card images can be read from AnkiDroid's media" +
                                if (state.safGranted) " (folder access)." else ".",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                        // Revoke: the SAF folder grant is cleared in-app; the
                        // "All files access" grant can only be turned off in
                        // the system screen we can open for the user.
                        if (state.safGranted) {
                            TextButton(onClick = {
                                AnkiDroidMediaAccess.clear(context)
                                onRefresh()
                            }) {
                                Text("Revoke folder access")
                            }
                        } else {
                            TextButton(onClick = {
                                AnkiDroidBackend.openMediaAccessSettings(context)
                            }) {
                                Text("Revoke media access")
                            }
                        }
                    } else {
                        Text(
                            "Allow media access so screenshots on cards created " +
                                "elsewhere (or in AnkiDroid) load in the Anki tab.",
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
                    Text(
                        "If adds still fail, enable Settings → Advanced → AnkiDroid API " +
                            "inside AnkiDroid.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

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
