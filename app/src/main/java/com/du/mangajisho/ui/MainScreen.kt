package com.du.mangajisho.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.du.mangajisho.MangaJishoApp
import com.du.mangajisho.ui.anki.AnkiScreen
import com.du.mangajisho.ui.search.SearchScreen
import com.du.mangajisho.ui.settings.SettingsScreen
import com.du.mangajisho.ui.theme.TabTransition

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

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        bottomBar = {
            FloatingTabBar(
                selected = selectedTab,
                onSelect = { selectedTab = it }
            )
        }
    ) { innerPadding ->
        Box(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
            // Always an AnimatedContent (never a plain `when`): the structure
            // stays stable when the animation setting is toggled from the
            // Appearance screen, so sub-screen state isn't dropped.
            AnimatedContent(
                targetState = selectedTab,
                transitionSpec = {
                    if (!appearance.animationsEnabled) {
                        EnterTransition.None togetherWith ExitTransition.None
                    } else {
                        when (appearance.tabTransition) {
                            TabTransition.FADE -> {
                                val spec = tween<Float>(ScreenAnimationDurationMs)
                                fadeIn(spec) togetherWith fadeOut(spec)
                            }
                            TabTransition.SLIDE -> {
                                // Forward (higher-index tab) enters from the right,
                                // backward enters from the left — like a pager.
                                val direction =
                                    if (targetState.ordinal > initialState.ordinal) 1 else -1
                                val slideSpec = tween<IntOffset>(ScreenAnimationDurationMs)
                                (slideInHorizontally(slideSpec) { it * direction } +
                                    fadeIn(tween(ScreenAnimationDurationMs)))
                                    .togetherWith(
                                        slideOutHorizontally(slideSpec) { it * -direction } +
                                            fadeOut(tween(ScreenAnimationDurationMs))
                                    )
                            }
                        }
                    }
                },
                label = "tabContent"
            ) { tab ->
                MainTabContent(tab)
            }
        }
    }
}

@Composable
private fun MainTabContent(tab: MainTab) {
    when (tab) {
        MainTab.Search -> SearchScreen()
        MainTab.Ocr -> OcrScreen()
        MainTab.Anki -> AnkiScreen()
        MainTab.Settings -> SettingsScreen()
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
