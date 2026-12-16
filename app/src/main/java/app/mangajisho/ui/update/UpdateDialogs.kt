package app.mangajisho.ui.update

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.BasicAlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.NewReleases
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import app.mangajisho.net.BoundedStreams
import app.mangajisho.update.ChangelogEntry
import app.mangajisho.update.InstallPhase
import app.mangajisho.update.UpdatePrompt
import app.mangajisho.update.formatReleaseDate

@Composable
fun UpdatePromptScreen(
    prompt: UpdatePrompt,
    phase: InstallPhase,
    installError: String?,
    onUpdate: () -> Unit,
    onDismiss: () -> Unit,
    onSkip: () -> Unit,
    onCancelDownload: () -> Unit,
    onOpenPermissionSettings: () -> Unit,
    onCancelPermission: () -> Unit,
    onOpenRelease: () -> Unit
) {
    BackHandler(enabled = phase == InstallPhase.Idle || phase == InstallPhase.PermissionNeeded) {
        when (phase) {
            InstallPhase.Idle -> onDismiss()
            InstallPhase.PermissionNeeded -> onCancelPermission()
            else -> Unit
        }
    }
    val backgroundColor = MaterialTheme.colorScheme.background
    val outlineColor = MaterialTheme.colorScheme.outline
    Scaffold(
        containerColor = backgroundColor,
        bottomBar = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(backgroundColor)
                    .drawBehind {
                        drawLine(
                            color = outlineColor,
                            start = Offset(0f, 0f),
                            end = Offset(size.width, 0f),
                            strokeWidth = 1f
                        )
                    }
                    .windowInsetsPadding(WindowInsets.navigationBars)
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            ) {
                PromptPhaseContent(
                    prompt = prompt,
                    phase = phase,
                    installError = installError,
                    onUpdate = onUpdate,
                    onDismiss = onDismiss,
                    onSkip = onSkip,
                    onCancelDownload = onCancelDownload,
                    onOpenPermissionSettings = onOpenPermissionSettings,
                    onCancelPermission = onCancelPermission
                )
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(padding)
                .padding(top = 48.dp)
                .padding(horizontal = 16.dp)
        ) {
            Icon(
                imageVector = Icons.Outlined.NewReleases,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(48.dp)
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = "Update available",
                style = MaterialTheme.typography.headlineLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = "Latest ${prompt.release.displayVersion} · Current ${prompt.installedVersion.tag}",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 4.dp)
            )
            if (!installError.isNullOrBlank() && phase == InstallPhase.Idle) {
                Text(
                    text = installError,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(bottom = 8.dp)
                )
            }
            Spacer(Modifier.height(8.dp))
            MarkdownContent(
                markdown = prompt.changelog.ifBlank { "No release notes available." }
            )
            TextButton(
                onClick = onOpenRelease,
                modifier = Modifier.padding(top = 4.dp)
            ) {
                Text("Open on GitHub")
                Spacer(Modifier.width(4.dp))
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.OpenInNew,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun PromptPhaseContent(
    prompt: UpdatePrompt,
    phase: InstallPhase,
    installError: String?,
    onUpdate: () -> Unit,
    onDismiss: () -> Unit,
    onSkip: () -> Unit,
    onCancelDownload: () -> Unit,
    onOpenPermissionSettings: () -> Unit,
    onCancelPermission: () -> Unit
) {
    when (phase) {
        InstallPhase.Idle -> {
            if (!installError.isNullOrBlank()) {
                Text(
                    text = installError,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(bottom = 8.dp)
                )
            }
            val size = prompt.apkSizeBytes?.let { " · ${BoundedStreams.formatBytes(it)}" }.orEmpty()
            Button(
                onClick = onUpdate,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Update to ${prompt.release.displayVersion}$size")
            }
            Spacer(Modifier.height(4.dp))
            OutlinedButton(
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Not now")
            }
            TextButton(
                onClick = onSkip,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Skip this version")
            }
        }
        InstallPhase.PermissionNeeded -> {
            Text(
                text = installError ?: "Android didn't allow the update to install. Allow MangaJisho to install apps, then return to retry.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(Modifier.height(12.dp))
            Button(
                onClick = onOpenPermissionSettings,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Open settings")
            }
            Spacer(Modifier.height(4.dp))
            OutlinedButton(
                onClick = onCancelPermission,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Not now")
            }
        }
        is InstallPhase.Downloading -> {
            val progress = if (phase.bytesTotal > 0L) {
                (phase.bytesDone.toFloat() / phase.bytesTotal.toFloat()).coerceIn(0f, 1f)
            } else 0f
            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = "Downloading… ${BoundedStreams.formatBytes(phase.bytesDone)} / ${BoundedStreams.formatBytes(phase.bytesTotal)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(8.dp))
            OutlinedButton(
                onClick = onCancelDownload,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Cancel")
            }
        }
        InstallPhase.Verifying -> {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
            Text(
                text = "Verifying update…",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        InstallPhase.Installing -> {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
            Text(
                text = "Preparing the installer…",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        InstallPhase.AwaitingConfirmation -> {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
            Text(
                text = "Continue in the system installer…",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WhatsNewDialog(
    entries: List<ChangelogEntry>,
    installedVersion: String?,
    onDismiss: () -> Unit
) {
    BasicAlertDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = Modifier
            .widthIn(max = 440.dp)
            .fillMaxWidth(0.92f)
    ) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh
        ) {
            Column(modifier = Modifier.padding(20.dp)) {
                Text(
                    text = "What's new",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                if (installedVersion != null) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "You're now on $installedVersion.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(Modifier.height(12.dp))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    entries.forEachIndexed { index, entry ->
                        if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = entry.displayVersion,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                formatReleaseDate(entry.publishedAt)?.let { date ->
                                    Text(
                                        text = "  $date",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            MarkdownContent(entry.notes.ifBlank { "No release notes available." })
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(onClick = onDismiss) { Text("Done") }
                }
            }
        }
    }
}
