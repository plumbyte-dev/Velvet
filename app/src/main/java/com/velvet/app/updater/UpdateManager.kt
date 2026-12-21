package com.velvet.app.updater

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Downloads a release APK and hands it to the Android installer.
 *
 * A sideloaded app can never be updated silently: the system always shows its
 * own install confirmation. "Automatic" here means automatic check, in-app
 * download with progress, and one tap on the system prompt.
 */
class UpdateManager(private val context: Context) {

    private fun updatesDir(): File = File(context.cacheDir, "updates").apply { mkdirs() }

    fun cachedApk(version: String): File = File(updatesDir(), "Velvet-$version.apk")

    /**
     * Stream the release APK into the cache, reporting 0..1 progress. The result is
     * only handed back when the APK inside is genuinely newer than the installed app
     * (guards against a wrong/old asset being installed).
     */
    suspend fun download(info: UpdateInfo, onProgress: (Float) -> Unit): File =
        withContext(Dispatchers.IO) {
            val target = cachedApk(info.versionName)
            val partial = File(target.parentFile, target.name + ".part")
            val connection = (URL(info.apkUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 30_000
                setRequestProperty("User-Agent", "Velvet/${info.versionName}")
            }
            try {
                val code = connection.responseCode
                if (code !in 200..299) error("Download failed (HTTP $code)")
                val total = connection.contentLengthLong.takeIf { it > 0 } ?: info.apkSizeBytes
                connection.inputStream.use { input ->
                    partial.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        var copied = 0L
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            output.write(buffer, 0, read)
                            copied += read
                            if (total > 0) onProgress((copied.toFloat() / total).coerceIn(0f, 1f))
                        }
                    }
                }
                if (!isNewerApk(partial)) {
                    partial.delete()
                    error("The downloaded file is not a newer Velvet build.")
                }
                if (target.exists()) target.delete()
                if (!partial.renameTo(target)) {
                    partial.copyTo(target, overwrite = true)
                    partial.delete()
                }
                target
            } finally {
                connection.disconnect()
            }
        }

    private fun isNewerApk(file: File): Boolean {
        val archive = context.packageManager.getPackageArchiveInfo(file.absolutePath, 0) ?: return false
        val installed = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0)
        }.getOrNull() ?: return false
        return if (Build.VERSION.SDK_INT >= 28) {
            archive.longVersionCode > installed.longVersionCode
        } else {
            @Suppress("DEPRECATION")
            archive.versionCode > installed.versionCode
        }
    }

    /** "Install unknown apps" allowed for Velvet? */
    fun canInstallPackages(): Boolean = context.packageManager.canRequestPackageInstalls()

    fun openInstallPermissionSettings() {
        context.startActivity(
            Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}"),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    fun install(apk: File) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apk)
        context.startActivity(
            Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        )
    }
}
