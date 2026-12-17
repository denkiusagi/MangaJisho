package app.mangajisho.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Book
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.School
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.Book
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.School
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.mangajisho.MangaJishoApp
import app.mangajisho.ocr.CameraOcrBridge
import app.mangajisho.ocr.CameraOcrPrefs
import app.mangajisho.ui.anki.AnkiScreen
import app.mangajisho.ui.ocr.OcrScreen
import app.mangajisho.ui.search.SearchScreen
import app.mangajisho.ui.settings.SETTINGS_DICTIONARIES_CATEGORY
import app.mangajisho.ui.settings.SettingsScreen
import app.mangajisho.ui.update.UpdatePromptScreen
import app.mangajisho.ui.update.WhatsNewScreen

enum class MainTab(
    val label: String,
    val iconFilled: ImageVector,
    val iconOutlined: ImageVector
) {
    Search("Dictionary", Icons.Filled.Book, Icons.Outlined.Book),
    Ocr("OCR", Icons.Filled.PhotoCamera, Icons.Outlined.PhotoCamera),
    Anki("Anki", Icons.Filled.School, Icons.Outlined.School),
    Settings("Settings", Icons.Filled.Settings, Icons.Outlined.Settings)
}

@Composable
fun MainScreen() {
    var selectedTab by rememberSaveable { mutableStateOf(MainTab.Search) }
    val context = LocalContext.current
    val appearanceManager = remember {
        (context.applicationContext as MangaJishoApp).appearanceManager
    }
    val appearance by appearanceManager.state.collectAsState()
    val updateManager = remember {
        (context.applicationContext as MangaJishoApp).updateManager
    }
    val updateState by updateManager.state.collectAsState()

    // One-shot deep link: the Search tab's empty state sends the user to
    // Settings → Dictionaries. SettingsScreen consumes the pending category
    // on arrival (cleared here), so an ordinary tab switch never re-opens it.
    var pendingSettingsCategory by remember { mutableStateOf<String?>(null) }

    // One-shot lookup from the OCR tab: tapping a detected balloon searches
    // its text in the Dictionary tab (the full result host). The flag marks
    // that this tab switch came from the camera flow, so OS back returns to
    // the OCR tab (whose image is still on screen) instead of leaving the
    // app; a manual tab tap clears it. Whether back actually returns is the
    // user's "Return to camera on back" setting.
    var pendingSearchQuery by remember { mutableStateOf<String?>(null) }
    var returnToOcrOnBack by rememberSaveable { mutableStateOf(false) }
    val cameraPrefs = remember {
        context.getSharedPreferences(CameraOcrPrefs.PREFS_NAME, 0)
    }
    // Re-read on every flag/tab change — the only moments the handler can
    // newly become eligible (reaching Settings clears the flag first, so a
    // toggled preference is always picked up before the next lookup).
    val returnOnBack = remember(returnToOcrOnBack, selectedTab) {
        CameraOcrPrefs.returnOnBack(cameraPrefs)
    }

    // Innermost enabled BackHandler wins: the Search tab has none of its
    // own, so this is the only handler there. OCR's own stage handler is
    // deeper and only composed while that tab is up.
    BackHandler(
        enabled = returnToOcrOnBack && selectedTab == MainTab.Search && returnOnBack
    ) {
        returnToOcrOnBack = false
        selectedTab = MainTab.Ocr
    }

    // Deep link from the OCR overlay: a full-screenshot capture there (the
    // button or a double-tap) hands its frame to the Camera OCR view and
    // asks for the OCR tab. The StateFlow replays to a cold MainScreen
    // (activity (re)created by the service's launch) and notifies a warm one
    // (single-top onNewIntent); consume on receipt so it fires once.
    LaunchedEffect(Unit) {
        CameraOcrBridge.openRequest.collect { open ->
            if (open) {
                CameraOcrBridge.consumeOpenRequest()
                returnToOcrOnBack = false
                selectedTab = MainTab.Ocr
            }
        }
    }

    val isTablet = rememberIsTabletUi()
    val selectTab: (MainTab) -> Unit = {
        returnToOcrOnBack = false
        selectedTab = it
    }

    // The tab host is shared by both layouts; only where the tab switcher
    // lives changes (floating bottom bar vs side navigation rail).
    val tabHost: @Composable () -> Unit = {
        Box(modifier = Modifier.fillMaxSize()) {
            // Always an AnimatedContent (never a plain `when`): the structure
            // stays stable when the animation setting is toggled from the
            // Appearance screen, so sub-screen state isn't dropped.
            AnimatedContent(
                targetState = selectedTab,
                transitionSpec = {
                    // Forward (higher-index tab) enters from the right,
                    // backward enters from the left — like a pager.
                    screenTransitionSpec(
                        animationsEnabled = appearance.animationsEnabled,
                        transition = appearance.transition,
                        forward = targetState.ordinal > initialState.ordinal,
                    )
                },
                label = "tabContent"
            ) { tab ->
                MainTabContent(
                    tab,
                    onOpenDictionaries = {
                        pendingSettingsCategory = SETTINGS_DICTIONARIES_CATEGORY
                        selectedTab = MainTab.Settings
                    },
                    pendingSettingsCategory = pendingSettingsCategory,
                    onPendingSettingsCategoryConsumed = { pendingSettingsCategory = null },
                    onReadBlock = { query ->
                        pendingSearchQuery = query
                        returnToOcrOnBack = true
                        selectedTab = MainTab.Search
                    },
                    pendingSearchQuery = pendingSearchQuery,
                    onPendingSearchQueryConsumed = { pendingSearchQuery = null }
                )
            }
        }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        bottomBar = {
            if (!isTablet) {
                FloatingTabBar(selected = selectedTab, onSelect = selectTab)
            }
        }
    ) { innerPadding ->
        // One Row with a single `tabHost()` call site for both layouts: the
        // rail is only *added/removed* as the first child, so toggling Tablet
        // mode from a Settings sub-screen does not move the tab content to a
        // different composition slot (which would recreate it and drop the
        // open sub-screen). Do not split this into a tablet/phone `if`.
        Row(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
            if (isTablet) {
                TabletNavigationRail(selected = selectedTab, onSelect = selectTab)
            }
            Box(modifier = Modifier.weight(1f).fillMaxHeight()) { tabHost() }
        }
    }

    updateState.prompt?.let { prompt ->
        UpdatePromptScreen(
            prompt = prompt,
            phase = updateState.phase,
            installError = updateState.installError,
            onUpdate = { updateManager.onUpdateConfirmed() },
            onDismiss = { updateManager.dismissPrompt() },
            onSkip = { updateManager.skipPromptVersion() },
            onCancelDownload = { updateManager.cancelDownload() },
            onOpenPermissionSettings = { updateManager.openInstallPermissionSettings() },
            onCancelPermission = { updateManager.cancelPermissionRequest() },
            onOpenRelease = {
                runCatching {
                    context.startActivity(
                        Intent(Intent.ACTION_VIEW, Uri.parse(prompt.releaseUrl))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                }
            }
        )
    }
    updateState.whatsNew?.let { entries ->
        WhatsNewScreen(
            entries = entries,
            installedVersion = updateState.installedVersion?.tag,
            onDismiss = { updateManager.dismissWhatsNew() }
        )
    }
}

/**
 * Side navigation rail for the tablet layout: the same four tabs and the same
 * filled/outlined icon swap as [FloatingTabBar], parked in a floating
 * rounded container so it reads as part of the same visual family.
 */
@Composable
private fun TabletNavigationRail(
    selected: MainTab,
    onSelect: (MainTab) -> Unit
) {
    Surface(
        modifier = Modifier
            .padding(start = 12.dp, top = 8.dp, bottom = 12.dp)
            .fillMaxHeight(),
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shadowElevation = 6.dp
    ) {
        NavigationRail(
            // The parent Scaffold already applied the window insets.
            windowInsets = WindowInsets(0, 0, 0, 0),
            containerColor = Color.Transparent
        ) {
            // NavigationRail's content column is top-aligned by default; the
            // weighted spacers centre the items vertically.
            Spacer(Modifier.weight(1f))
            MainTab.entries.forEach { tab ->
                val isSelected = tab == selected
                NavigationRailItem(
                    selected = isSelected,
                    onClick = { onSelect(tab) },
                    icon = {
                        Icon(
                            if (isSelected) tab.iconFilled else tab.iconOutlined,
                            contentDescription = tab.label
                        )
                    },
                    label = { Text(tab.label) },
                    alwaysShowLabel = true
                )
            }
            Spacer(Modifier.weight(1f))
        }
    }
}

@Composable
private fun MainTabContent(
    tab: MainTab,
    onOpenDictionaries: () -> Unit,
    pendingSettingsCategory: String?,
    onPendingSettingsCategoryConsumed: () -> Unit,
    onReadBlock: (String) -> Unit,
    pendingSearchQuery: String?,
    onPendingSearchQueryConsumed: () -> Unit
) {
    when (tab) {
        MainTab.Search -> SearchScreen(
            onOpenDictionaries = onOpenDictionaries,
            pendingExternalQuery = pendingSearchQuery,
            onPendingExternalQueryConsumed = onPendingSearchQueryConsumed
        )
        MainTab.Ocr -> OcrScreen(onReadBlock = onReadBlock)
        MainTab.Anki -> AnkiScreen()
        MainTab.Settings -> SettingsScreen(
            pendingCategory = pendingSettingsCategory,
            onPendingCategoryConsumed = onPendingSettingsCategoryConsumed
        )
    }
}

/**
 * Slim (64dp) floating tab bar: tonal container with 24dp corners floating
 * 16dp above the gesture area, M3-style pill indicator behind the selected
 * icon (filled when selected, outlined otherwise) plus a small label.
 */
@Composable
private fun FloatingTabBar(
    selected: MainTab,
    onSelect: (MainTab) -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shadowElevation = 6.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(64.dp)
                .padding(horizontal = 8.dp, vertical = 6.dp)
                .selectableGroup(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            MainTab.entries.forEach { tab ->
                val isSelected = tab == selected
                // No ripple box: the pill highlight alone marks selection,
                // and it updates the moment the tab is tapped.
                val interactionSource = remember(tab) { MutableInteractionSource() }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(16.dp))
                        .selectable(
                            selected = isSelected,
                            interactionSource = interactionSource,
                            indication = null,
                            role = Role.Tab,
                            onClick = { onSelect(tab) }
                        )
                        .padding(vertical = 2.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Box(
                        modifier = Modifier
                            .width(56.dp)
                            .height(30.dp)
                            .clip(RoundedCornerShape(15.dp))
                            .background(
                                if (isSelected) {
                                    MaterialTheme.colorScheme.secondaryContainer
                                } else {
                                    MaterialTheme.colorScheme.surfaceContainerHigh
                                }
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            if (isSelected) tab.iconFilled else tab.iconOutlined,
                            contentDescription = tab.label,
                            tint = if (isSelected) {
                                MaterialTheme.colorScheme.onSecondaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
                    Text(
                        tab.label,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isSelected) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                }
            }
        }
    }
}
