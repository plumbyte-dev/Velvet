package com.velvet.app.ui.updater

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.velvet.app.updater.UpdateInfo
import com.velvet.app.updater.UpdateManager
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * "Update available" modal: release notes, then Not now / Update. Update downloads the
 * APK in place (progress bar with size and percent) and opens Android's install dialog
 * through PackageInstaller. An APK already downloaded earlier is installed directly, and
 * an interrupted download resumes where it stopped. If Android has not allowed installs
 * from Velvet yet, it opens that setting and continues automatically when the user returns.
 */
@Composable
fun UpdateDialog(
    info: UpdateInfo,
    updateManager: UpdateManager,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current
    var downloaded by remember { mutableStateOf<Long?>(null) }
    var total by remember { mutableStateOf(info.apkSizeBytes) }
    var error by remember { mutableStateOf<String?>(null) }
    var awaitingPermission by remember { mutableStateOf(false) }
    var installing by remember { mutableStateOf(false) }
    val installStatus by UpdateManager.installStatus.collectAsState()
    val busy = downloaded != null || installing
    val percent = if (total > 0) ((downloaded ?: 0L).toFloat() / total).coerceIn(0f, 1f) else 0f

    // Installer failure / cancellation comes back from the system through UpdateInstallReceiver.
    LaunchedEffect(installStatus) {
        val message = installStatus ?: return@LaunchedEffect
        installing = false
        error = message
        UpdateManager.clearInstallStatus()
    }
    // Safety net if the system installer is dismissed without a status broadcast.
    LaunchedEffect(installing) {
        if (installing) {
            delay(60_000)
            installing = false
        }
    }

    fun startUpdate() {
        if (busy) return
        if (!updateManager.canInstallPackages()) {
            awaitingPermission = true
            error = "Allow \"Install unknown apps\" for Velvet. The update continues when you come back."
            updateManager.openInstallPermissionSettings()
            return
        }
        awaitingPermission = false
        error = null
        // Already downloaded earlier: install right away, no second download.
        val cached = updateManager.cachedApkIfNewer(info.versionName)
        if (cached != null) {
            installing = true
            runCatching { updateManager.install(cached) }
                .onFailure {
                    installing = false
                    error = it.message ?: "Couldn't open the installer."
                }
            return
        }
        downloaded = 0L
        total = info.apkSizeBytes
        scope.launch {
            runCatching {
                updateManager.download(info) { got, all ->
                    downloaded = got
                    if (all > 0) total = all
                }
            }.onSuccess { apk ->
                downloaded = null
                installing = true
                UpdateManager.clearInstallStatus()
                runCatching { updateManager.install(apk) }
                    .onFailure {
                        installing = false
                        error = it.message ?: "Couldn't open the installer."
                    }
            }.onFailure { e ->
                downloaded = null
                error = (e.message ?: "Download failed. Check your connection.") +
                    " Tap Update to continue from where it stopped."
            }
        }
    }

    // Returning from "Install unknown apps" with permission granted: continue by itself.
    DisposableEffect(lifecycleOwner, awaitingPermission) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME && awaitingPermission) {
                if (updateManager.canInstallPackages()) {
                    awaitingPermission = false
                    startUpdate()
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Dialog(onDismissRequest = { if (!busy) onDismiss() }) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 6.dp,
        ) {
            Column(modifier = Modifier.padding(24.dp)) {
                Text("Update available", style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "Velvet ${info.versionName} is ready to install" +
                        if (info.apkSizeBytes > 0) " (${formatSize(info.apkSizeBytes)})." else ".",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (info.notes.isNotBlank()) {
                    Spacer(Modifier.height(12.dp))
                    Column(
                        modifier = Modifier
                            .heightIn(max = 220.dp)
                            .verticalScroll(rememberScrollState())
                    ) {
                        Text(
                            text = info.notes,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (error != null) {
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = error.orEmpty(),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                if (downloaded != null) {
                    Spacer(Modifier.height(16.dp))
                    LinearProgressIndicator(
                        progress = { percent },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = if (total > 0) {
                            "Downloading ${formatSize(downloaded ?: 0L)} of ${formatSize(total)} - " +
                                "${(percent * 100).toInt()}%"
                        } else {
                            "Downloading ${formatSize(downloaded ?: 0L)}"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else if (installing) {
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = "Opening the installer. Tap Install to finish. Your downloads and likes stay.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.height(24.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(
                        onClick = onDismiss,
                        enabled = !busy,
                        contentPadding = PaddingValues(horizontal = 12.dp),
                    ) { Text("Not now") }
                    Spacer(Modifier.width(8.dp))
                    Button(onClick = ::startUpdate, enabled = !busy) {
                        Text(if (installing) "Installing..." else "Update")
                    }
                }
            }
        }
    }
}

private fun formatSize(bytes: Long): String = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> String.format(Locale.US, "%.0f KB", bytes / 1024.0)
    else -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
}
