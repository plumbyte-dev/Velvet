package com.velvet.app.updater

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build

/**
 * Receives the PackageInstaller result for an in-app update.
 * - PENDING_USER_ACTION: opens Android's install confirmation dialog.
 * - SUCCESS: the app is being replaced; data stays.
 * - Any failure: a short message goes back to the update dialog.
 */
class UpdateInstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm = if (Build.VERSION.SDK_INT >= 33) {
                    intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_INTENT)
                }
                if (confirm == null) {
                    UpdateManager.reportInstallStatus("Couldn't open the installer.")
                    return
                }
                confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                runCatching { context.startActivity(confirm) }
                    .onFailure { UpdateManager.reportInstallStatus("Couldn't open the installer.") }
            }
            PackageInstaller.STATUS_SUCCESS -> UpdateManager.reportInstallStatus(null)
            else -> {
                val detail = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()
                UpdateManager.reportInstallStatus(installErrorMessage(status, detail))
            }
        }
    }

    companion object {
        const val EXTRA_SESSION_ID = "velvet_update_session_id"

        fun installErrorMessage(status: Int, detail: String): String = when (status) {
            PackageInstaller.STATUS_FAILURE_CONFLICT ->
                "This update has a different signer than the Velvet build on this phone. " +
                    "Uninstall that build once, then install Velvet from GitHub. Later updates install in the app."
            PackageInstaller.STATUS_FAILURE_STORAGE ->
                "Not enough free space to install the update. Free some space and tap Update again."
            PackageInstaller.STATUS_FAILURE_BLOCKED ->
                "Android blocked the install. Check Play Protect, then tap Update again."
            PackageInstaller.STATUS_FAILURE_INCOMPATIBLE ->
                "This update is not compatible with this phone."
            PackageInstaller.STATUS_FAILURE_TIMEOUT ->
                "The installer timed out. Tap Update again."
            else ->
                "Couldn't install the update" + if (detail.isNotBlank()) " ($detail)." else "."
        }
    }
}
