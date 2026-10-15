package com.du.mangajisho.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MultiChoiceSegmentedButtonRow
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.du.mangajisho.MangaJishoApp
import com.du.mangajisho.overlay.SideTabAccessibilityService
import com.du.mangajisho.ui.settings.widgets.PreferenceContentRow
import com.du.mangajisho.ui.settings.widgets.PreferenceGroupHeader
import com.du.mangajisho.ui.settings.widgets.SwitchPreferenceRow
import com.du.mangajisho.ui.settings.widgets.secondaryItemAlpha
import com.du.mangajisho.ui.theme.AppTheme
import com.du.mangajisho.ui.theme.MangaJishoTheme
import com.du.mangajisho.ui.theme.ScreenTransition
import com.du.mangajisho.ui.theme.ThemeMode

/**
 * Appearance sub-screen (Settings → Appearance), mirroring Komikku's:
 * theme-mode segmented control, a horizontal list of live theme previews, and
 * an AMOLED toggle for dark mode.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AppearanceSettingsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val manager = remember {
        (context.applicationContext as MangaJishoApp).appearanceManager
    }
    val state by manager.state.collectAsState()
    val dark = when (state.themeMode) {
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
    }

    SettingsScaffold(title = "Appearance", onBack = onBack) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
        ) {
            PreferenceGroupHeader("Theme")
            PreferenceContentRow(title = "Theme mode") {
                MultiChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    val options = ThemeMode.entries
                    options.forEachIndexed { index, mode ->
                        SegmentedButton(
                            checked = mode == state.themeMode,
                            onCheckedChange = { manager.setThemeMode(mode) },
                            shape = SegmentedButtonDefaults.itemShape(index, options.size),
                            icon = { SegmentedButtonDefaults.Icon(mode == state.themeMode) {} }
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
                onSelect = { manager.setAppTheme(it) }
            )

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
                "Use the app theme colour behind dictionary text. Turn off to use " +
                    "the dictionary's own background (white / dark grey)."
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
                title = "Thin outline",
                subtitle = "Draw a hairline highlight-coloured border around the popup and bottom sheet",
                checked = state.dictionaryOutline,
                onCheckedChange = { enabled ->
                    manager.setDictionaryOutline(enabled)
                    SideTabAccessibilityService.instance?.setPopupOutlineEnabled(enabled)
                }
            )

            PreferenceGroupHeader(
                "Animations",
                "Animate view changes. Turn off for instant, battery-friendly switching."
            )
            SwitchPreferenceRow(
                title = "Enable animations",
                checked = state.animationsEnabled,
                onCheckedChange = { manager.setAnimationsEnabled(it) }
            )
            PreferenceContentRow(
                title = "Screen transition",
                subtitle = "Applies to tabs and every sub-screen. Slide moves in the direction of travel"
            ) {
                MultiChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    val options = ScreenTransition.entries
                    options.forEachIndexed { index, transition ->
                        SegmentedButton(
                            checked = transition == state.transition,
                            onCheckedChange = { manager.setTransition(transition) },
                            enabled = state.animationsEnabled,
                            shape = SegmentedButtonDefaults.itemShape(index, options.size),
                            icon = {
                                SegmentedButtonDefaults.Icon(transition == state.transition) {}
                            }
                        ) {
                            Text(transition.displayName, maxLines = 1)
                        }
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun AppThemePicker(
    current: AppTheme,
    dark: Boolean,
    amoled: Boolean,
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
                    amoled = amoled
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
