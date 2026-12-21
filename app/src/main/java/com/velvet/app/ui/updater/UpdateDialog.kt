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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.velvet.app.updater.UpdateInfo
import com.velvet.app.updater.UpdateManager
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * "Update available" modal: release notes, then Not now / Update. Update
 * downloads the APK in place (progress bar with size and percent) and opens the
 * system installer. An APK already downloaded earlier is installed directly, and
 * an interrupted download resumes where it stopped. If Android has not allowed
 * installs from Velvet yet, it sends the user to that setting instead of failing.
 */
@Composable
fun UpdateDialog(
    info: UpdateInfo,
    updateManager: UpdateManager,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var downloaded by remember { mutableStateOf<Long?>(null) }
    var total by remember { mutableStateOf(info.apkSizeBytes) }
    var error by remember { mutableStateOf<String?>(null) }
    val busy = downloaded != null
    val percent = if (total > 0) ((downloaded ?: 0L).toFloat() / total).coerceIn(0f, 1f) else 0f

    fun startUpdate() {
        if (!updateManager.canInstallPackages()) {
            error = "Allow \"Install unknown apps\" for Velvet, then tap Update again."
            updateManager.openInstallPermissionSettings()
            return
        }
        error = null
        // Already downloaded earlier: install right away, no second download.
        val cached = updateManager.cachedApkIfNewer(info.versionName)
        if (cached != null) {
            runCatching { updateManager.install(cached) }
                .onSuccess { onDismiss() }
                .onFailure { error = it.message ?: "Couldn't open the installer." }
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
                runCatching { updateManager.install(apk) }
                    .onFailure { error = it.message ?: "Couldn't open the installer." }
                onDismiss()
            }.onFailure { e ->
                downloaded = null
                error = (e.message ?: "Download failed. Check your connection.") +
                    " Tap Update to continue from where it stopped."
            }
        }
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
                    Button(onClick = ::startUpdate, enabled = !busy) { Text("Update") }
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
