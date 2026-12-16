package app.mangajisho.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import app.mangajisho.BuildConfig
import app.mangajisho.MangaJishoApp
import app.mangajisho.ui.settings.widgets.BasePreferenceRow
import app.mangajisho.ui.settings.widgets.NavigationPreferenceRow
import app.mangajisho.ui.settings.widgets.PreferenceGroupHeader
import app.mangajisho.ui.update.ReleaseHistoryScreen
import app.mangajisho.update.UpdateState
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private const val LICENSES_ASSET = "THIRD_PARTY_NOTICES.txt"

@Composable
internal fun AboutSettingsScreen(onBack: () -> Unit) {
    var showLicenses by remember { mutableStateOf(false) }
    var showHistory by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val updateManager = remember {
        (context.applicationContext as MangaJishoApp).updateManager
    }
    val updateState by updateManager.state.collectAsState()

    if (showLicenses) {
        LicensesScreen(onBack = { showLicenses = false })
        return
    }
    if (showHistory) {
        ReleaseHistoryScreen(
            state = updateState,
            onRefresh = { updateManager.refreshHistory() },
            onBack = { showHistory = false }
        )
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
            PreferenceGroupHeader("Updates")
            if (updateState.canUpdate) {
                BasePreferenceRow(
                    title = "Check for updates",
                    subtitle = updateSubtitle(updateState),
                    enabled = !updateState.checking,
                    onClick = { updateManager.checkForUpdatesManually() },
                    trailing = if (updateState.checking) {
                        {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp
                            )
                        }
                    } else null
                )
            } else {
                BasePreferenceRow(
                    title = "Check for updates",
                    subtitle = "Updates are disabled in development builds",
                    enabled = false
                )
            }
            NavigationPreferenceRow(
                title = "Release history",
                subtitle = "What changed in recent versions",
                onClick = { showHistory = true }
            )
            PreferenceGroupHeader("Legal")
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

private fun updateSubtitle(state: UpdateState): String {
    val available = state.updateAvailable
    return when {
        state.checking -> "Checking for updates…"
        available != null -> "${available.displayVersion} is available"
        state.checkError != null -> state.checkError
        state.lastCheckedMs != null ->
            "Up to date · checked ${formatCheckedAt(state.lastCheckedMs)}"
        else -> "Tap to check for a newer release"
    }
}

private fun formatCheckedAt(ms: Long): String = runCatching {
    DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.US)
        .withZone(ZoneId.systemDefault())
        .format(Instant.ofEpochMilli(ms))
}.getOrDefault("")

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
