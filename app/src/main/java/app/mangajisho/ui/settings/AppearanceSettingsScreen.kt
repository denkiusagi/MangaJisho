package app.mangajisho.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MultiChoiceSegmentedButtonRow
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.github.skydoves.colorpicker.compose.AlphaTile
import com.github.skydoves.colorpicker.compose.BrightnessSlider
import com.github.skydoves.colorpicker.compose.HsvColorPicker
import com.github.skydoves.colorpicker.compose.rememberColorPickerController
import app.mangajisho.MangaJishoApp
import app.mangajisho.overlay.SideTabAccessibilityService
import app.mangajisho.ui.settings.widgets.BasePreferenceRow
import app.mangajisho.ui.settings.widgets.CompactAlertDialog
import app.mangajisho.ui.settings.widgets.PreferenceContentRow
import app.mangajisho.ui.settings.widgets.PreferenceGroupHeader
import app.mangajisho.ui.settings.widgets.RadioPreferenceRow
import app.mangajisho.ui.settings.widgets.SwitchPreferenceRow
import app.mangajisho.ui.settings.widgets.secondaryItemAlpha
import app.mangajisho.ui.theme.AppTheme
import app.mangajisho.ui.theme.CustomThemeStyle
import app.mangajisho.ui.theme.MangaJishoTheme
import app.mangajisho.ui.theme.ScreenTransition
import app.mangajisho.ui.theme.TabletUiMode
import app.mangajisho.ui.theme.ThemeMode
import kotlinx.coroutines.launch

/**
 * Appearance sub-screen (Settings → Appearance), mirroring Komikku's:
 * theme-mode segmented control, a horizontal list of live theme previews, an
 * AMOLED toggle for dark mode, and — for the Custom theme — a seed-colour
 * picker and palette-style list (the same Material Design generator Komikku
 * uses).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AppearanceSettingsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val manager = remember {
        (context.applicationContext as MangaJishoApp).appearanceManager
    }
    val state by manager.state.collectAsState()
    // The Anki tab's own tablet toggle lives here, right under the app-wide
    // Tablet mode setting, even though it is persisted with the Anki config.
    val ankiManager = remember {
        (context.applicationContext as MangaJishoApp).ankiManager
    }
    val ankiSettings by ankiManager.settings.collectAsState()
    val dark = when (state.themeMode) {
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
    }

    var showColorDialog by remember { mutableStateOf(false) }
    var showStyleDialog by remember { mutableStateOf(false) }

    SettingsScaffold(title = "Appearance", onBack = onBack) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
        ) {
            PreferenceGroupHeader("Theme")
            Box(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                MultiChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    val options = ThemeMode.entries
                    options.forEachIndexed { index, mode ->
                        SegmentedButton(
                            checked = mode == state.themeMode,
                            onCheckedChange = { manager.setThemeMode(mode) },
                            shape = SegmentedButtonDefaults.itemShape(index, options.size),
                            icon = {}
                        ) {
                            Text(mode.displayName, maxLines = 1)
                        }
                    }
                }
            }

            PreferenceGroupHeader("Color theme")
            AppThemePicker(
                current = state.appTheme,
                dark = dark,
                amoled = state.amoled,
                customColor = state.customColor,
                customStyle = state.customThemeStyle,
                onSelect = { manager.setAppTheme(it) }
            )

            if (state.appTheme == AppTheme.CUSTOM) {
                PreferenceGroupHeader("Custom theme", "Used by the Custom colour theme above")
                CustomColorRow(
                    color = Color(state.customColor),
                    onClick = { showColorDialog = true }
                )
                BasePreferenceRow(
                    title = "Palette style",
                    subtitle = state.customThemeStyle.displayName,
                    onClick = { showStyleDialog = true }
                )
            }

            PreferenceGroupHeader("Dark theme")
            SwitchPreferenceRow(
                title = "Pure black (AMOLED)",
                subtitle = if (dark) {
                    "Use a black background in dark mode"
                } else {
                    "Only applies when the app is in dark mode"
                },
                checked = state.amoled,
                enabled = dark,
                onCheckedChange = { manager.setAmoled(it) }
            )

            PreferenceGroupHeader(
                "Dictionary background",
                "Use the app theme color behind dictionary text"
            )
            SwitchPreferenceRow(
                title = "Search tab",
                checked = state.mainUseAppBackground,
                onCheckedChange = { manager.setMainUseAppBackground(it) }
            )
            SwitchPreferenceRow(
                title = "Popup dictionary",
                checked = state.popupUseAppBackground,
                onCheckedChange = { manager.setPopupUseAppBackground(it) }
            )

            PreferenceGroupHeader("Popup window")
            SwitchPreferenceRow(
                title = "Outline",
                subtitle = "Draw a hairline highlight-coloured border around the popup and bottom sheet",
                checked = state.dictionaryOutline,
                onCheckedChange = { enabled ->
                    manager.setDictionaryOutline(enabled)
                    SideTabAccessibilityService.instance?.setPopupOutlineEnabled(enabled)
                }
            )

            PreferenceGroupHeader("Animations")
            SwitchPreferenceRow(
                title = "Enable animations",
                checked = state.animationsEnabled,
                onCheckedChange = { manager.setAnimationsEnabled(it) }
            )
            PreferenceContentRow(title = "Screen transition") {
                MultiChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    val options = ScreenTransition.entries
                    options.forEachIndexed { index, transition ->
                        SegmentedButton(
                            checked = transition == state.transition,
                            onCheckedChange = { manager.setTransition(transition) },
                            enabled = state.animationsEnabled,
                            shape = SegmentedButtonDefaults.itemShape(index, options.size),
                            icon = {}
                        ) {
                            Text(transition.displayName, maxLines = 1)
                        }
                    }
                }
            }

            PreferenceContentRow(title = "Tablet mode") {
                MultiChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    val options = TabletUiMode.entries
                    options.forEachIndexed { index, mode ->
                        SegmentedButton(
                            checked = mode == state.tabletUiMode,
                            onCheckedChange = { manager.setTabletUiMode(mode) },
                            shape = SegmentedButtonDefaults.itemShape(index, options.size),
                            icon = {}
                        ) {
                            Text(mode.displayName, maxLines = 1)
                        }
                    }
                }
            }
            SwitchPreferenceRow(
                title = "Anki tablet mode",
                checked = ankiSettings.ankiTabletMode,
                onCheckedChange = { enabled ->
                    ankiManager.updateSettings(ankiSettings.copy(ankiTabletMode = enabled))
                }
            )
            Spacer(Modifier.height(16.dp))
        }
    }

    if (showColorDialog) {
        CustomColorDialog(
            initial = Color(state.customColor),
            onDismiss = { showColorDialog = false },
            onConfirm = {
                manager.setCustomColor(it)
                showColorDialog = false
            }
        )
    }
    if (showStyleDialog) {
        PaletteStyleDialog(
            current = state.customThemeStyle,
            onDismiss = { showStyleDialog = false },
            onSelect = {
                manager.setCustomThemeStyle(it)
                showStyleDialog = false
            }
        )
    }
}

@Composable
private fun AppThemePicker(
    current: AppTheme,
    dark: Boolean,
    amoled: Boolean,
    customColor: Int,
    customStyle: CustomThemeStyle,
    onSelect: (AppTheme) -> Unit
) {
    LazyRow(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        items(AppTheme.entries.toList(), key = { it.name }) { theme ->
            Column(
                modifier = Modifier
                    .width(104.dp)
                    .padding(top = 8.dp)
            ) {
                MangaJishoTheme(
                    themeMode = if (dark) ThemeMode.DARK else ThemeMode.LIGHT,
                    appTheme = theme,
                    amoled = amoled,
                    customColor = customColor,
                    customThemeStyle = customStyle
                ) {
                    AppThemePreviewItem(
                        selected = current == theme,
                        onClick = { onSelect(theme) }
                    )
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    text = theme.displayName,
                    modifier = Modifier
                        .fillMaxWidth()
                        .secondaryItemAlpha(),
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    minLines = 2,
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        }
    }
}

/** Row showing the current custom seed colour, tapped to open the picker. */
@Composable
private fun CustomColorRow(
    color: Color,
    onClick: () -> Unit
) {
    BasePreferenceRow(
        title = "Custom colour",
        subtitle = "#%06X".format(color.toArgb() and 0xFFFFFF),
        onClick = onClick,
        trailing = {
            Box(
                modifier = Modifier
                    .size(width = 44.dp, height = 28.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(color)
                    .border(
                        width = 1.dp,
                        color = MaterialTheme.colorScheme.outlineVariant,
                        shape = RoundedCornerShape(8.dp)
                    )
            )
        }
    )
}

/**
 * Colour picker for the custom-theme seed, ported from Komikku's
 * `AppCustomThemeColorPickerScreen`: an HSV wheel + brightness slider plus the
 * named palette presets.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CustomColorDialog(
    initial: Color,
    onDismiss: () -> Unit,
    onConfirm: (Int) -> Unit
) {
    val scope = rememberCoroutineScope()
    val scrollState = rememberScrollState()
    val controller = rememberColorPickerController()
    var selected by remember { mutableStateOf(initial) }
    var hex by remember { mutableStateOf(hexString(initial)) }

    CompactAlertDialog(
        onDismissRequest = onDismiss,
        title = "Custom colour",
        modifier = Modifier.heightIn(max = 640.dp),
        confirmButton = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = onDismiss) { Text("Cancel") }
                Button(onClick = { onConfirm(selected.toArgb()) }) { Text("Apply") }
            }
        }
    ) {
        Column(
            modifier = Modifier
                .heightIn(max = 520.dp)
                .verticalScroll(scrollState),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            HsvColorPicker(
                modifier = Modifier
                    .padding(top = 8.dp)
                    .size(280.dp),
                controller = controller,
                initialColor = initial,
                onColorChanged = { envelope ->
                    selected = envelope.color
                    hex = hexString(envelope.color)
                }
            )
            BrightnessSlider(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
                    .height(24.dp),
                controller = controller,
                borderRadius = 12.dp,
                initialColor = initial
            )
            Row(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                AlphaTile(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(8.dp)),
                    selectedColor = selected
                )
                Text(
                    text = "#$hex",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
            CustomPalettes.forEach { (name, colors) ->
                Text(
                    text = name,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, top = 12.dp, bottom = 4.dp)
                )
                FlowRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    colors.forEach { preset ->
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(preset)
                                .clickable {
                                    controller.selectByColor(preset, true)
                                    selected = preset
                                    hex = hexString(preset)
                                    scope.launch { scrollState.animateScrollTo(0) }
                                }
                        )
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PaletteStyleDialog(
    current: CustomThemeStyle,
    onDismiss: () -> Unit,
    onSelect: (CustomThemeStyle) -> Unit
) {
    CompactAlertDialog(
        onDismissRequest = onDismiss,
        title = "Palette style",
        modifier = Modifier.heightIn(max = 560.dp),
        confirmButton = {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                TextButton(onClick = onDismiss) { Text("Close") }
            }
        }
    ) {
        Column(
            modifier = Modifier
                .heightIn(max = 460.dp)
                .verticalScroll(rememberScrollState())
        ) {
            CustomThemeStyle.entries.forEach { style ->
                RadioPreferenceRow(
                    title = style.displayName,
                    selected = style == current,
                    onClick = { onSelect(style) }
                )
            }
        }
    }
}

private fun hexString(color: Color): String =
    "%06X".format(color.toArgb() and 0xFFFFFF)

/** Named seed-colour presets, ported from Komikku's custom-theme picker. */
private val CustomPalettes: List<Pair<String, List<Color>>> = listOf(
    "Sunset" to listOf(
        Color(0xFF3E9CBF), Color(0xFFA7ECF2), Color(0xFFF2C43D), Color(0xFFF17C37), Color(0xFFF26D50),
    ),
    "Outrun" to listOf(
        Color(0xFFFFFC40), Color(0xFFFABA61), Color(0xFFFF8172), Color(0xFFFF2FA9), Color(0xFF3A579A),
    ),
    "Raspberry" to listOf(
        Color(0xFF730517), Color(0xFFF44560), Color(0xFF44D1DF), Color(0xFF32A4A7), Color(0xFF1E7069),
    ),
    "Cathode" to listOf(
        Color(0xFFA8216B), Color(0xFFF1184C), Color(0xFFF36943), Color(0xFFF7DC66), Color(0xFF2E9599),
    ),
    "Bubblegum" to listOf(
        Color(0xFFF8CD82), Color(0xFFF65B74), Color(0xFFF72078), Color(0xFF23B0BD), Color(0xFF0DF7DB),
    ),
    "Springfield" to listOf(
        Color(0xFF89D1DC), Color(0xFFF89CFA), Color(0xFFC386F1), Color(0xFFF0D689), Color(0xFFAFF28B),
    ),
    "Spectral" to listOf(
        Color(0xFF471337), Color(0xFFB13254), Color(0xFFFF5349), Color(0xFFFF7249), Color(0xFFFF9248),
    ),
    "Night at the beach" to listOf(
        Color(0xFF262335), Color(0xFF503C52), Color(0xFF9F6C66), Color(0xFFD4896A), Color(0xFFFFBB6C),
    ),
    "Casual" to listOf(
        Color(0xFF4F6A8F), Color(0xFF88A2BC), Color(0xFFF0DBB0), Color(0xFFEFB680), Color(0xFFD99477),
    ),
    "Patagonia" to listOf(
        Color(0xFF202E32), Color(0xFF85937A), Color(0xFF586C5C), Color(0xFFA9AF90), Color(0xFFDFDCB9),
    ),
    "LCD" to listOf(
        Color(0xFF0F370E), Color(0xFF30622F), Color(0xFF8BAD0D), Color(0xFF9BBC0E),
    ),
    "Pop" to listOf(
        Color(0xFF00FF3F), Color(0xFF35B5FF), Color(0xFFFF479C), Color(0xFFFFFB38),
    ),
    "Pico" to listOf(
        Color(0xFF1D2B53), Color(0xFF7E2453), Color(0xFF008751), Color(0xFFAB5236),
        Color(0xFF5F574E), Color(0xFFC2C3C7), Color(0xFFFF004D), Color(0xFFFFA300),
        Color(0xFFFFEC27), Color(0xFF00E536), Color(0xFF29AEFF), Color(0xFF83769C),
        Color(0xFFFF77A8), Color(0xFFFFCDAA),
    ),
)

/** Miniature phone mockup rendered in the theme's own colours. */
@Composable
private fun AppThemePreviewItem(
    selected: Boolean,
    onClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(9f / 16f)
            .border(
                width = 3.dp,
                color = if (selected) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.outlineVariant
                },
                shape = RoundedCornerShape(16.dp)
            )
            .padding(3.dp)
            .clip(RoundedCornerShape(13.dp))
            .background(MaterialTheme.colorScheme.background)
            .clickable(onClick = onClick)
    ) {
        // App bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(28.dp)
                .padding(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .fillMaxHeight(0.5f)
                    .weight(0.7f)
                    .background(
                        color = MaterialTheme.colorScheme.onSurface,
                        shape = MaterialTheme.shapes.small
                    )
            )
            Box(
                modifier = Modifier.weight(0.3f),
                contentAlignment = Alignment.CenterEnd
            ) {
                if (selected) {
                    Icon(
                        imageVector = Icons.Filled.CheckCircle,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }

        // Cover with accent chips
        Box(
            modifier = Modifier
                .padding(start = 6.dp, top = 2.dp)
                .background(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = MaterialTheme.shapes.small
                )
                .fillMaxWidth(0.5f)
                .aspectRatio(2f / 3f)
        ) {
            Row(
                modifier = Modifier
                    .padding(3.dp)
                    .size(width = 20.dp, height = 12.dp)
                    .clip(RoundedCornerShape(4.dp))
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .weight(1f)
                        .background(MaterialTheme.colorScheme.tertiary)
                )
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .weight(1f)
                        .background(MaterialTheme.colorScheme.secondary)
                )
            }
        }

        // Bottom bar
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            contentAlignment = Alignment.BottomCenter
        ) {
            Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
                Row(
                    modifier = Modifier
                        .height(26.dp)
                        .fillMaxWidth()
                        .padding(horizontal = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(14.dp)
                            .background(
                                color = MaterialTheme.colorScheme.primary,
                                shape = CircleShape
                            )
                    )
                    Box(
                        modifier = Modifier
                            .padding(start = 6.dp)
                            .alpha(0.6f)
                            .height(14.dp)
                            .weight(1f)
                            .background(
                                color = MaterialTheme.colorScheme.onSurface,
                                shape = MaterialTheme.shapes.small
                            )
                    )
                }
            }
        }
    }
}
