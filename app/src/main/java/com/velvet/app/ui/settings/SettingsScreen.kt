package com.velvet.app.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import coil.Coil
import coil.ImageLoader
import com.velvet.app.BuildConfig
import com.velvet.app.data.AppContainer
import com.velvet.app.data.persistence.RestoreOutcome
import com.velvet.app.data.persistence.backupFolderPickerUri
import com.velvet.app.playback.StreamResolver
import com.velvet.app.ui.components.BackButton
import com.velvet.app.ui.components.ConfirmDialog
import com.velvet.app.ui.components.screenInsets
import com.velvet.core.AudioQuality
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

/**
 * Settings, grouped-row style: uppercase section labels, plain rows with a
 * title + subtitle, segmented option rows, real toggles, and icon-only actions.
 *
 * Every row is actionable or clearly informational - no fake toggles. Sections
 * the app cannot back (notifications, downloads, language) are not shown.
 */
@OptIn(coil.annotation.ExperimentalCoilApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    container: AppContainer,
    onBack: () -> Unit,
    onCheckForUpdates: () -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var themeMode by remember { mutableStateOf(com.velvet.app.ui.theme.ThemeMode.SYSTEM) }
    var showThemeSheet by remember { mutableStateOf(false) }
    var quality by remember { mutableStateOf(AudioQuality.AUTO) }
    var cacheBytes by remember { mutableLongStateOf(-1L) }
    var keepPlaying by remember { mutableStateOf(false) }
    var checkUpdates by remember { mutableStateOf(true) }
    var mirrorAvailable by remember { mutableStateOf<Boolean?>(null) }
    var backupFolderName by remember { mutableStateOf<String?>(null) }
    var backupFolderUri by remember { mutableStateOf<android.net.Uri?>(null) }
    var pendingOldFolder by remember { mutableStateOf<android.net.Uri?>(null) }
    var oldFolderName by remember { mutableStateOf<String?>(null) }
    var pickForRestore by remember { mutableStateOf(false) }
    var pendingRestoreConfirm by remember { mutableStateOf(false) }
    var restoreBackupDate by remember { mutableStateOf<String?>(null) }
    var restoreStatus by remember { mutableStateOf<String?>(null) }
    var showBackupSheet by remember { mutableStateOf(false) }
    var showWhatsNewSheet by remember { mutableStateOf(false) }
    var mirrorBytes by remember { mutableLongStateOf(-1L) }
    var showClearCache by remember { mutableStateOf(false) }
    var showClearHistory by remember { mutableStateOf(false) }
    var showDeleteMirror by remember { mutableStateOf(false) }
    var showQualitySheet by remember { mutableStateOf(false) }
    val themeSheetState = androidx.compose.material3.rememberModalBottomSheetState(
        skipPartiallyExpanded = true
    )
    val qualitySheetState = androidx.compose.material3.rememberModalBottomSheetState(
        skipPartiallyExpanded = true
    )
    val backupSheetState = androidx.compose.material3.rememberModalBottomSheetState(
        skipPartiallyExpanded = true
    )
    val whatsNewSheetState = androidx.compose.material3.rememberModalBottomSheetState(
        skipPartiallyExpanded = true
    )
    val folderLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) scope.launch {
            val previous = container.backupTreeUri()
            if (!container.setBackupFolder(uri)) {
                restoreStatus = "Couldn't access that folder."
                return@launch
            }
            backupFolderUri = uri
            backupFolderName = container.safUserDataStore.treeName()
            if (pickForRestore) {
                pickForRestore = false
                restoreStatus = null
                when (container.stageRestoreFromBackupFolder()) {
                    RestoreOutcome.Restored -> {
                        restoreBackupDate = withContext(Dispatchers.IO) {
                            container.safUserDataStore.manifests().firstOrNull()?.createdAtMs
                        }?.let {
                            java.text.DateFormat.getDateTimeInstance()
                                .format(java.util.Date(it))
                        }
                        pendingRestoreConfirm = true
                    }
                    RestoreOutcome.RefusedNewerSchema ->
                        restoreStatus = "That backup is from a newer Velvet version."
                    RestoreOutcome.Unavailable ->
                        restoreStatus = "That folder isn't accessible right now."
                    RestoreOutcome.NothingToRestore ->
                        restoreStatus = "No Velvet backup found in that folder."
                }
                return@launch
            }
            // Snapshot into the new folder right away.
            container.persistence.requestImmediateFlush()
            mirrorBytes = withContext(Dispatchers.IO) {
                container.safUserDataStore.totalSizeBytes()
            }
            // The old folder keeps its copy - offer to remove the duplicate.
            if (previous != null && previous != uri) {
                oldFolderName = withContext(Dispatchers.IO) {
                    com.velvet.app.data.persistence.SafUserDataStore(context) { previous }
                        .treeName()
                }
                pendingOldFolder = previous
            }
        }
    }

    suspend fun loadCacheSize(): Long = withContext(Dispatchers.IO) {
        // Disk cache on disk (memory cache is process-bound and not counted here).
        val dirs = listOf(File(context.cacheDir, "coil_disk_cache"), File(context.cacheDir, "image_cache"))
        dirs.filter { it.exists() }.sumOf { dir -> dir.walkTopDown().sumOf { it.length() } }
    }

    LaunchedEffect(Unit) {
        themeMode = container.themeMode.first()
        quality = container.audioQuality()
        cacheBytes = loadCacheSize()
        keepPlaying = container.keepPlayingAfterClose()
        checkUpdates = container.checkUpdatesAtLaunch()
        withContext(Dispatchers.IO) {
            mirrorAvailable = container.safUserDataStore.isAvailable()
            mirrorBytes = container.safUserDataStore.totalSizeBytes()
        }
        backupFolderName = container.safUserDataStore.treeName()
        backupFolderUri = container.backupTreeUri()
    }

    Column(
        modifier = Modifier.fillMaxSize().screenInsets()
    ) {
        // Fixed header: stays put while the settings list scrolls under it.
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
        ) {
            BackButton(onClick = onBack)
            Spacer(Modifier.width(8.dp))
            Text("Settings", style = MaterialTheme.typography.headlineLarge)
        }
        Column(
            modifier = Modifier.fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
        ) {

        // ---- Appearance
        SectionLabel("Appearance")
        NavRow(
            title = "Theme",
            subtitle = themeModeLabel(themeMode),
            onClick = { showThemeSheet = true },
        )

        // ---- Playback
        SectionLabel("Playback")
        NavRow(
            title = "Audio quality",
            subtitle = "${qualityLabel(quality)} - ${qualityDescription(quality)}",
            onClick = { showQualitySheet = true },
        )
        RowDivider()
        ToggleRow(
            title = "Keep playing after closing the app",
            subtitle = "When off, swiping Velvet from recent apps stops the music",
            checked = keepPlaying,
            onCheckedChange = {
                keepPlaying = it
                scope.launch { container.setKeepPlayingAfterClose(it) }
            },
        )

        // ---- Storage
        SectionLabel("Storage")
        ActionRow(
            title = "Cache",
            subtitle = if (cacheBytes < 0) "Calculating..."
            else "Artwork and streams: ${formatBytes(cacheBytes)}",
        ) {
            IconButton(onClick = { showClearCache = true }) {
                Icon(
                    Icons.Filled.Delete,
                    contentDescription = "Clear cache",
                    tint = MaterialTheme.colorScheme.onSurface,
                )
            }
        }

        // ---- Listening history
        SectionLabel("Listening history")
        ActionRow(
            title = "Listening history",
            subtitle = "Clears play history, most-played stats and the favourites built from them.",
        ) {
            IconButton(onClick = { showClearHistory = true }) {
                Icon(
                    Icons.Filled.Delete,
                    contentDescription = "Clear listening history",
                    tint = MaterialTheme.colorScheme.onSurface,
                )
            }
        }

        // ---- Your data
        SectionLabel("Your data")
        NavRow(
            title = "Backup & restore",
            subtitle = when {
                restoreStatus != null -> restoreStatus.orEmpty()
                backupFolderName != null && mirrorBytes >= 0 ->
                    "$backupFolderName - ${formatBytes(mirrorBytes)} - tap to manage"
                backupFolderName != null -> "$backupFolderName - tap to manage"
                else -> "Save your library outside the app so a reinstall keeps it"
            },
            onClick = { showBackupSheet = true },
        )

        // ---- App
        SectionLabel("App")
        ToggleRow(
            title = "Check for updates at launch",
            subtitle = "Off: no check when the app starts. The manual check below still works.",
            checked = checkUpdates,
            onCheckedChange = {
                checkUpdates = it
                scope.launch { container.setCheckUpdatesAtLaunch(it) }
            },
        )
        RowDivider()
        NavRow(
            title = "Check for updates now",
            subtitle = "Looks for a newer version and offers to install it",
            onClick = onCheckForUpdates,
        )
        RowDivider()
        NavRow(
            title = "What's new",
            subtitle = "Release notes for every version",
            onClick = { showWhatsNewSheet = true },
        )

        // ---- About
        SectionLabel("About")
        InfoRow("Velvet ${BuildConfig.VERSION_NAME}")
        InfoRow("by neferine")

        Spacer(Modifier.height(96.dp))
        }
    }

    if (showThemeSheet) {
        androidx.compose.material3.ModalBottomSheet(
            onDismissRequest = { showThemeSheet = false },
            sheetState = themeSheetState,
        ) {
            Column(
                Modifier.fillMaxWidth()
                    .padding(start = 20.dp, end = 20.dp, bottom = 24.dp)
            ) {
                Text("Theme", style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(8.dp))
                listOf(
                    com.velvet.app.ui.theme.ThemeMode.SYSTEM to "Follows your phone's dark mode",
                    com.velvet.app.ui.theme.ThemeMode.LIGHT to "Bright background with dark text",
                    com.velvet.app.ui.theme.ThemeMode.DARK to "Dark purple-black background",
                ).forEach { (option, description) ->
                    OptionRow(
                        title = themeModeOptionLabel(option),
                        subtitle = description,
                        selected = themeMode == option,
                        onClick = {
                            themeMode = option
                            showThemeSheet = false
                            scope.launch { container.setThemeMode(option) }
                        },
                    )
                }
            }
        }
    }

    if (showQualitySheet) {
        androidx.compose.material3.ModalBottomSheet(
            onDismissRequest = { showQualitySheet = false },
            sheetState = qualitySheetState,
        ) {
            Column(
                Modifier.fillMaxWidth()
                    .padding(start = 20.dp, end = 20.dp, bottom = 24.dp)
            ) {
                Text("Audio quality", style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(8.dp))
                AudioQuality.entries.forEach { option ->
                    OptionRow(
                        title = qualityLabel(option),
                        subtitle = qualityDescription(option),
                        selected = quality == option,
                        onClick = {
                            quality = option
                            showQualitySheet = false
                            scope.launch { container.setAudioQuality(option) }
                        },
                    )
                }
            }
        }
    }

    if (showBackupSheet) {
        androidx.compose.material3.ModalBottomSheet(
            onDismissRequest = { showBackupSheet = false },
            sheetState = backupSheetState,
        ) {
            Column(
                Modifier.fillMaxWidth()
                    .padding(start = 20.dp, end = 20.dp, bottom = 24.dp)
            ) {
                Text("Backup & restore", style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(4.dp))
                Text(
                    text = when {
                        backupFolderName == null -> "No backup folder chosen yet"
                        mirrorAvailable == false ->
                            "$backupFolderName - not accessible right now"
                        else -> "$backupFolderName - ${formatBytes(mirrorBytes.coerceAtLeast(0))}"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                OptionRow(
                    title = if (backupFolderUri != null) "Change backup folder"
                    else "Choose backup folder",
                    subtitle = "Velvet keeps a copy of your library there",
                    selected = false,
                    onClick = {
                        showBackupSheet = false
                        folderLauncher.launch(backupFolderPickerUri())
                    },
                )
                OptionRow(
                    title = "Restore from backup folder",
                    subtitle = restoreStatus
                        ?: "Replaces the current library with one saved earlier",
                    selected = false,
                    onClick = {
                        showBackupSheet = false
                        pickForRestore = true
                        restoreStatus = null
                        folderLauncher.launch(backupFolderPickerUri())
                    },
                )
                OptionRow(
                    title = "Delete backup contents",
                    subtitle = "Keeps the folder; removes the saved copy",
                    selected = false,
                    onClick = {
                        showBackupSheet = false
                        showDeleteMirror = true
                    },
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "Nothing is uploaded - backups stay on this device.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }

    if (showWhatsNewSheet) {
        androidx.compose.material3.ModalBottomSheet(
            onDismissRequest = { showWhatsNewSheet = false },
            sheetState = whatsNewSheetState,
        ) {
            Column(
                Modifier.fillMaxWidth()
                    .padding(start = 20.dp, end = 20.dp, bottom = 24.dp)
            ) {
                Text("What's new", style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(8.dp))
                Column(
                    Modifier.heightIn(max = 460.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    com.velvet.app.updater.ReleaseNotes.entries.forEach { note ->
                        Text(
                            text = "Velvet ${note.version}",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            text = note.title,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        note.items.forEach { item ->
                            Text(
                                text = "- $item",
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.padding(top = 4.dp),
                            )
                        }
                        Spacer(Modifier.height(16.dp))
                    }
                }
            }
        }
    }

    if (showClearCache) {
        ConfirmDialog(
            title = "Clear cache?",
            message = "Downloaded artwork and stream files are removed. They come back as you play.",
            onDismiss = { showClearCache = false },
            onConfirm = {
                showClearCache = false
                scope.launch {
                    withContext(Dispatchers.IO) {
                        runCatching {
                            val loader: ImageLoader = Coil.imageLoader(context)
                            loader.memoryCache?.clear()
                            loader.diskCache?.clear()
                        }
                        StreamResolver.clearCaches()
                        com.velvet.app.playback.PlayerCacheHolder.evictAll()
                    }
                    cacheBytes = loadCacheSize()
                }
            },
        )
    }
    if (pendingRestoreConfirm) {
        ConfirmDialog(
            title = "Restore this backup?",
            message = (restoreBackupDate?.let { "Backup from $it. " } ?: "") +
                "Your current library is replaced and Velvet restarts to apply it.",
            confirmLabel = "Restore",
            onDismiss = {
                pendingRestoreConfirm = false
                scope.launch {
                    withContext(Dispatchers.IO) {
                        com.velvet.app.data.persistence.PendingRestore.discard(context)
                    }
                }
            },
            onConfirm = {
                pendingRestoreConfirm = false
                (context as? android.app.Activity)?.finishAffinity()
                android.os.Process.killProcess(android.os.Process.myPid())
            },
        )
    }
    pendingOldFolder?.let { oldUri ->
        ConfirmDialog(
            title = "Delete the old backup?",
            message = "Your library now backs up to the new folder. The copy in " +
                "${oldFolderName ?: "the previous folder"} is no longer used.",
            confirmLabel = "Delete",
            onDismiss = { pendingOldFolder = null },
            onConfirm = {
                pendingOldFolder = null
                scope.launch {
                    withContext(Dispatchers.IO) {
                        com.velvet.app.data.persistence.SafUserDataStore(context) { oldUri }
                            .deleteAll()
                    }
                }
            },
        )
    }
    if (showDeleteMirror) {
        ConfirmDialog(
            title = "Delete backup contents?",
            message = "The copy in your backup folder is removed. Your current library stays, " +
                "but a reinstall would no longer restore it.",
            onDismiss = { showDeleteMirror = false },
            onConfirm = {
                showDeleteMirror = false
                scope.launch {
                    withContext(Dispatchers.IO) {
                        container.safUserDataStore.deleteAll()
                    }
                    mirrorBytes = 0
                }
            },
        )
    }
    if (showClearHistory) {
        ConfirmDialog(
            title = "Clear listening history?",
            message = "Play history, most-played stats and the favourites built from them are reset.",
            onDismiss = { showClearHistory = false },
            onConfirm = {
                showClearHistory = false
                scope.launch {
                    runCatching {
                        container.playEventDao.clearAllHistory()
                        // Taste inputs are derived from these: clear them together so the
                        // recommender actually forgets (otherwise sessions keep scoring).
                        container.listeningSessionDao.clearAll()
                        container.recommendationImpressionDao.clearAll()
                    }
                }
            },
        )
    }
}

/** Uppercase group label, the only separator between sections. */
@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text.uppercase(),
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 24.dp, bottom = 4.dp),
    )
}

/** Selectable option row (audio quality): check mark on the right when selected. */
@Composable
private fun OptionRow(
    title: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth()
            .clickable { onClick() }
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.bodyLarge,
                color = if (selected) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurface,
            )
            RowSubtitle(subtitle)
        }
        if (selected) {
            Icon(
                Icons.Filled.Check,
                contentDescription = "Selected",
                tint = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

/** Row with a switch (a real persisted setting). */
@Composable
private fun ToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            RowSubtitle(subtitle)
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

/** Row that navigates or triggers something, with a trailing chevron. */
@Composable
private fun NavRow(title: String, subtitle: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth()
            .clickable { onClick() }
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            RowSubtitle(subtitle)
        }
        Icon(
            Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Row with an icon-only trailing action (clear cache / history). */
@Composable
private fun ActionRow(
    title: String,
    subtitle: String,
    action: @Composable () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            RowSubtitle(subtitle)
        }
        Spacer(Modifier.width(12.dp))
        action()
    }
}

/** Informational line (About). */
@Composable
private fun InfoRow(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyLarge,
        modifier = Modifier.padding(vertical = 4.dp),
    )
}

@Composable
private fun RowSubtitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 2.dp),
    )
}

/** Thin divider between rows of the same group. */
@Composable
private fun RowDivider() {
    HorizontalDivider(
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f),
    )
}

private fun formatBytes(bytes: Long): String = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
    else -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
}

private fun themeModeOptionLabel(mode: com.velvet.app.ui.theme.ThemeMode): String = when (mode) {
    com.velvet.app.ui.theme.ThemeMode.SYSTEM -> "System default"
    com.velvet.app.ui.theme.ThemeMode.LIGHT -> "Light"
    com.velvet.app.ui.theme.ThemeMode.DARK -> "Dark"
}

private fun themeModeLabel(mode: com.velvet.app.ui.theme.ThemeMode): String = when (mode) {
    com.velvet.app.ui.theme.ThemeMode.SYSTEM -> "System default - follows your phone"
    com.velvet.app.ui.theme.ThemeMode.LIGHT -> "Light"
    com.velvet.app.ui.theme.ThemeMode.DARK -> "Dark"
}

private fun qualityLabel(quality: AudioQuality): String = when (quality) {
    AudioQuality.AUTO -> "Automatic"
    AudioQuality.HIGH -> "High"
    AudioQuality.LOW -> "Low"
}

private fun qualityDescription(quality: AudioQuality): String = when (quality) {
    AudioQuality.AUTO -> "Adapts to your connection"
    AudioQuality.HIGH -> "Best available bitrate"
    AudioQuality.LOW -> "Saves data"
}
