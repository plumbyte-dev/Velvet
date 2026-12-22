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
import java.io.FileOutputStream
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

    /** The cached APK for [version] when it is already on disk and newer than this app. */
    fun cachedApkIfNewer(version: String): File? =
        cachedApk(version).takeIf { it.exists() && isNewerApk(it) }

    /**
     * Stream the release APK into the cache, reporting downloaded/total bytes.
     * An APK already in the cache is reused as-is. An interrupted download is
     * kept as a `.part` file and resumes with an HTTP Range request instead of
     * starting again from zero. The result is only handed back when the APK
     * inside is genuinely newer than the installed app.
     */
    suspend fun download(info: UpdateInfo, onProgress: (downloaded: Long, total: Long) -> Unit): File =
        withContext(Dispatchers.IO) {
            cachedApkIfNewer(info.versionName)?.let { cached ->
                onProgress(cached.length(), cached.length())
                return@withContext cached
            }
            if (!UpdateChecker.isTrustedApkUrl(info.apkUrl)) {
                error("Update download blocked: untrusted address.")
            }
            val target = cachedApk(info.versionName)
            val partial = File(target.parentFile, target.name + ".part")
            var attempt = 0
            while (true) {
                attempt++
                val existing = if (partial.exists()) partial.length() else 0L
                val connection = (URL(info.apkUrl).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 15_000
                    readTimeout = 30_000
                    setRequestProperty("User-Agent", "Velvet/${info.versionName}")
                    setRequestProperty("Accept-Encoding", "identity")
                    if (existing > 0) setRequestProperty("Range", "bytes=$existing-")
                }
                try {
                    val code = connection.responseCode
                    if (code == 416 && attempt == 1 && existing > 0) {
                        // The server rejected the resume point: start over once.
                        partial.delete()
                        continue
                    }
                    if (code !in 200..299) error("Download failed (HTTP $code)")
                    val resuming = existing > 0 && code == HttpURLConnection.HTTP_PARTIAL
                    if (!resuming) partial.delete()
                    val length = connection.contentLengthLong.takeIf { it > 0 } ?: 0L
                    val total = when {
                        resuming && length > 0 -> existing + length
                        length > 0 -> length
                        else -> info.apkSizeBytes
                    }
                    var copied = if (resuming) existing else 0L
                    if (total > 0) onProgress(copied, total)
                    connection.inputStream.use { input ->
                        FileOutputStream(partial, resuming).use { output ->
                            val buffer = ByteArray(128 * 1024)
                            while (true) {
                                val read = input.read(buffer)
                                if (read < 0) break
                                output.write(buffer, 0, read)
                                copied += read
                                if (total > 0) onProgress(copied, total)
                            }
                        }
                    }
                    break
                } finally {
                    connection.disconnect()
                }
            }
            if (!partial.exists() || !isNewerApk(partial)) {
                partial.delete()
                error("The downloaded file is not a newer Velvet build.")
            }
            if (target.exists()) target.delete()
            if (!partial.renameTo(target)) {
                partial.copyTo(target, overwrite = true)
                partial.delete()
            }
            target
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
