package ir.navid.butterplayer

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

private const val MEGABYTE_BYTES = 1024.0 * 1024.0
private const val KILOBYTE_BYTES = 1024.0
private const val DEVELOPER_WEBSITE = "https://navidesma.com"

/**
 * The app's settings surface: the two playback behaviours that decide what happens when the app
 * leaves the foreground, and the updater's state. Each switch says plainly what it does; nothing
 * explains what the label already does, per the app's design rules.
 *
 * The updater checks its release feed at launch or when settings open with an idle updater. The **Open GitHub
 * Releases** action stays next to every step as the manual fallback — whenever the automatic
 * check, the download, or the installer handoff is unavailable or declined.
 */
@Composable
internal fun SettingsScreen(
    showUpdatesOnEntry: Boolean,
    onUpdatesShown: () -> Unit,
    miniPlayerEnabled: Boolean,
    backgroundPlaybackEnabled: Boolean,
    onMiniPlayerEnabledChange: (Boolean) -> Unit,
    onBackgroundPlaybackEnabledChange: (Boolean) -> Unit,
    updateState: UpdateState,
    canOpenReleasesPage: Boolean,
    onCheckForUpdates: () -> Unit,
    onDownloadUpdate: () -> Unit,
    onCancelDownload: () -> Unit,
    onInstallUpdate: () -> Unit,
    onOpenReleasesPage: () -> Boolean,
) {
    val uriHandler = LocalUriHandler.current
    var websiteOpenFailed by remember { mutableStateOf(false) }
    val scrollState = rememberScrollState()
    val updatesRequester = remember { BringIntoViewRequester() }
    var updatesHeight by remember { mutableIntStateOf(0) }
    val updatesVisibleHeight = minOf(updatesHeight, scrollState.viewportSize)
    LaunchedEffect(showUpdatesOnEntry, updatesVisibleHeight) {
        if (showUpdatesOnEntry && updatesVisibleHeight > 0) {
            // Request the top of Updates when the whole section cannot fit on screen.
            updatesRequester.bringIntoView(Rect(0f, 0f, 1f, updatesVisibleHeight.toFloat()))
            onUpdatesShown()
        }
    }

    // Normally the launch check has already started. An idle updater can still check here.
    LaunchedEffect(updateState) {
        if (updateState is UpdateState.Idle) onCheckForUpdates()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 24.dp, vertical = 20.dp),
    ) {
        Text(
            text = "Settings",
            style = MaterialTheme.typography.headlineMedium,
            color = MaterialTheme.colorScheme.onBackground,
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 12.dp)
                .widthIn(max = 560.dp)
                .weight(1f)
                .verticalScroll(scrollState),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SettingSwitch(
                title = "Mini player",
                description = "Keep playing in a small window when you leave during playback.",
                checked = miniPlayerEnabled,
                onCheckedChange = onMiniPlayerEnabledChange,
            )
            SettingSwitch(
                title = "Background playback",
                description = "Keep audio playing when the video is not visible.",
                checked = backgroundPlaybackEnabled,
                onCheckedChange = onBackgroundPlaybackEnabledChange,
            )
            HorizontalDivider(modifier = Modifier.padding(top = 8.dp))
            UpdatesSection(
                modifier = Modifier.bringIntoViewRequester(updatesRequester)
                    .onSizeChanged { updatesHeight = it.height },
                state = updateState,
                canOpenReleasesPage = canOpenReleasesPage,
                onCheckForUpdates = onCheckForUpdates,
                onDownloadUpdate = onDownloadUpdate,
                onCancelDownload = onCancelDownload,
                onInstallUpdate = onInstallUpdate,
                onOpenReleasesPage = onOpenReleasesPage,
            )
        }
        if (websiteOpenFailed) {
            Text(
                text = "No app on the device can open the link.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        TextButton(
            onClick = {
                websiteOpenFailed = runCatching { uriHandler.openUri(DEVELOPER_WEBSITE) }.isFailure
            },
        ) {
            Text("Navid Esmaeilzadeh")
        }
    }
}


@Composable
private fun UpdatesSection(
    modifier: Modifier,
    state: UpdateState,
    canOpenReleasesPage: Boolean,
    onCheckForUpdates: () -> Unit,
    onDownloadUpdate: () -> Unit,
    onCancelDownload: () -> Unit,
    onInstallUpdate: () -> Unit,
    onOpenReleasesPage: () -> Boolean,
) {
    var linkOpenFailed by remember { mutableStateOf(false) }
    // The failure message belongs to the tap that failed; the next update step clears it.
    LaunchedEffect(state) { linkOpenFailed = false }
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = "Updates",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onBackground,
        )
        val status = updateStatusText(state)
        if (status != null) {
            Text(
                text = status,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onBackground,
            )
        }
        (state as? UpdateState.Downloading)?.progressPercent?.let { progress ->
            LinearProgressIndicator(
                progress = { progress / 100f },
                modifier = Modifier.fillMaxWidth(),
            )
        }
        (state as? UpdateState.Ready)?.notice?.let { notice ->
            Text(
                text = notice,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        val primary = primaryUpdateAction(
            state = state,
            onCheckForUpdates = onCheckForUpdates,
            onDownloadUpdate = onDownloadUpdate,
            onCancelDownload = onCancelDownload,
            onInstallUpdate = onInstallUpdate,
        )
        if (primary != null) {
            Button(onClick = primary.action, enabled = primary.enabled) {
                Text(text = primary.label)
            }
        }
        if (canOpenReleasesPage && state !is UpdateState.Unavailable) {
            TextButton(onClick = {
                linkOpenFailed = !onOpenReleasesPage()
            }) {
                Text(text = "Open GitHub Releases")
            }
            if (linkOpenFailed) {
                Text(
                    text = "No app on the device can open the link.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

private data class UpdateAction(val label: String, val action: () -> Unit, val enabled: Boolean = true)

private fun primaryUpdateAction(
    state: UpdateState,
    onCheckForUpdates: () -> Unit,
    onDownloadUpdate: () -> Unit,
    onCancelDownload: () -> Unit,
    onInstallUpdate: () -> Unit,
): UpdateAction? = when (state) {
    is UpdateState.Unavailable -> UpdateAction(label = "Check for updates", action = {}, enabled = false)
    is UpdateState.Idle -> UpdateAction(label = "Check for updates", action = onCheckForUpdates)
    is UpdateState.Checking -> UpdateAction(label = "Check for updates", action = {}, enabled = false)
    is UpdateState.UpToDate -> UpdateAction(label = "Check for updates", action = onCheckForUpdates)
    is UpdateState.Available -> UpdateAction(label = "Download", action = onDownloadUpdate)
    is UpdateState.Downloading -> UpdateAction(label = "Cancel", action = onCancelDownload)
    is UpdateState.Verifying -> UpdateAction(label = "Download", action = {}, enabled = false)
    is UpdateState.Ready -> UpdateAction(label = "Install", action = onInstallUpdate)
    is UpdateState.Installing -> UpdateAction(label = "Install", action = {}, enabled = false)
    is UpdateState.Installed -> null
    is UpdateState.Failed -> UpdateAction(label = "Check for updates", action = onCheckForUpdates)
}

private fun updateStatusText(state: UpdateState): String? = when (state) {
    is UpdateState.Unavailable -> "Updates are unavailable for this build."
    is UpdateState.Idle -> null
    is UpdateState.Checking -> "Checking for updates…"
    is UpdateState.UpToDate -> "Butter Player ${state.currentVersion} is up to date."
    is UpdateState.Available -> "Butter Player ${state.version} is available · ${formatDownloadSize(state.sizeBytes)}."
    is UpdateState.Downloading -> if (state.progressPercent != null) {
        "Downloading Butter Player ${state.version} · ${state.progressPercent}%"
    } else {
        "Downloading Butter Player ${state.version}…"
    }
    is UpdateState.Verifying -> "Verifying the download…"
    is UpdateState.Ready -> "Butter Player ${state.version} is ready to install."
    is UpdateState.Installing -> "Installing Butter Player ${state.version}…"
    is UpdateState.Installed -> "Butter Player ${state.version} installed."
    is UpdateState.Failed -> state.message
}

/**
 * The download size the release feed declared, in the interface's digits and units: megabytes
 * with one decimal once a megabyte or more, whole kilobytes below that.
 */
internal fun formatDownloadSize(bytes: Long): String = if (bytes >= MEGABYTE_BYTES) {
    String.format(InterfaceLocale, "%.1f MB", bytes / MEGABYTE_BYTES)
} else {
    String.format(InterfaceLocale, "%.0f kB", bytes / KILOBYTE_BYTES)
}

@Composable
private fun SettingSwitch(
    title: String,
    description: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(value = checked, role = Role.Switch, onValueChange = onCheckedChange)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 16.dp)) {
            Text(text = title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onBackground)
            Text(
                text = description,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = checked, onCheckedChange = null)
    }
}
