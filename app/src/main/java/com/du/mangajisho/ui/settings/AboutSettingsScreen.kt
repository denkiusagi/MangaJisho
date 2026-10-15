package com.du.mangajisho.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.du.mangajisho.BuildConfig
import com.du.mangajisho.ui.settings.widgets.BasePreferenceRow
import com.du.mangajisho.ui.settings.widgets.NavigationPreferenceRow
import com.du.mangajisho.ui.settings.widgets.PreferenceGroupHeader

private const val LICENSES_ASSET = "THIRD_PARTY_NOTICES.txt"

/**
 * About sub-screen: app version plus the open-source license notices that must
 * accompany the distributed APK (GPL-3.0 for the app/Yomitan-derived code,
 * Apache-2.0 for the Komikku themes, MIT for the palettes and libraries).
 */
@Composable
internal fun AboutSettingsScreen(onBack: () -> Unit) {
    var showLicenses by remember { mutableStateOf(false) }
    if (showLicenses) {
        LicensesScreen(onBack = { showLicenses = false })
        return
    }

    SettingsScaffold(title = "About", onBack = onBack) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
        ) {
            PreferenceGroupHeader("MangaJisho")
            BasePreferenceRow(
                title = "Version",
                subtitle = BuildConfig.VERSION_NAME
            )
            NavigationPreferenceRow(
                title = "Open-source licenses",
                subtitle = "GPL-3.0, Apache-2.0, MIT and other third-party notices",
                onClick = { showLicenses = true }
            )
            BasePreferenceRow(
                title = "License",
                subtitle = "GNU General Public License v3.0 or later"
            )
        }
    }
}

/** Renders the bundled `THIRD_PARTY_NOTICES.txt` (scrollable + selectable). */
@Composable
private fun LicensesScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val notices = remember {
        runCatching {
            context.assets.open(LICENSES_ASSET).bufferedReader().use { it.readText() }
        }.getOrElse { "Licenses could not be loaded: ${it.message}" }
    }

    SettingsScaffold(title = "Licenses", onBack = onBack) {
        SelectionContainer(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp)
        ) {
            Text(
                text = notices,
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}
