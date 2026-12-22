package com.velvet.app.updater

import com.velvet.app.BuildConfig
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** A newer GitHub release with an installable APK asset. */
data class UpdateInfo(
    val versionName: String,
    val notes: String,
    val apkUrl: String,
    val apkSizeBytes: Long,
    val releaseUrl: String,
)

/**
 * In-app updater backed by GitHub Releases of the public Velvet repo.
 *
 * Releases are tagged `vX.Y.Z` and carry the signed APK as an asset
 * (`Velvet-X.Y.Z.apk`). Checking is a plain unauthenticated GitHub API call;
 * downloading and installing live in [UpdateManager].
 */
object UpdateChecker {
    const val REPO_OWNER = "plumbyte-dev"
    const val REPO_NAME = "Velvet"
    private const val API_URL = "https://api.github.com/repos/$REPO_OWNER/$REPO_NAME/releases/latest"
    private const val TRUSTED_DOWNLOAD_PREFIX = "https://github.com/$REPO_OWNER/$REPO_NAME/"

    /**
     * The updater only accepts an APK served over HTTPS by the Velvet GitHub repo.
     * A release entry that points anywhere else (another host, plain http) is ignored,
     * so a tampered release field can never send the download to a stranger's server.
     */
    fun isTrustedApkUrl(url: String): Boolean =
        url.startsWith(TRUSTED_DOWNLOAD_PREFIX) && url.endsWith(".apk", ignoreCase = true)

    /** The newest release when it is newer than [currentVersion], else null. Blocking: call on IO. */
    fun check(currentVersion: String = BuildConfig.VERSION_NAME): UpdateInfo? {
        val connection = (URL(API_URL).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000
            readTimeout = 15_000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "Velvet/$currentVersion")
        }
        try {
            if (connection.responseCode != HttpURLConnection.HTTP_OK) return null
            val json = connection.inputStream.bufferedReader().use { it.readText() }
            return parseRelease(json, currentVersion)
        } finally {
            connection.disconnect()
        }
    }

    /** Pure parser, unit-testable: latest-release JSON -> [UpdateInfo] or null when not newer. */
    fun parseRelease(json: String, currentVersion: String): UpdateInfo? {
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return null
        val tag = root.optString("tag_name").trim().removePrefix("v").removePrefix("V")
        if (tag.isBlank() || !isNewer(tag, currentVersion)) return null
        val assets = root.optJSONArray("assets") ?: return null
        var apkUrl: String? = null
        var apkSize = 0L
        for (i in 0 until assets.length()) {
            val asset = assets.optJSONObject(i) ?: continue
            val name = asset.optString("name")
            if (!name.endsWith(".apk", ignoreCase = true)) continue
            val url = asset.optString("browser_download_url")
            if (url.isBlank() || !isTrustedApkUrl(url)) continue
            // Prefer the canonical Velvet-*.apk over any other APK asset.
            if (apkUrl == null || name.startsWith("Velvet-", ignoreCase = true)) {
                apkUrl = url
                apkSize = asset.optLong("size", 0L)
            }
        }
        val url = apkUrl ?: return null
        return UpdateInfo(
            versionName = tag,
            notes = root.optString("body").trim(),
            apkUrl = url,
            apkSizeBytes = apkSize,
            releaseUrl = root.optString("html_url"),
        )
    }

    fun isNewer(candidate: String, current: String): Boolean =
        compareVersions(candidate, current) > 0

    /** Numeric per-segment comparison: "1.10.0" > "1.9.9", "v1.3.0" == "1.3.0". */
    fun compareVersions(a: String, b: String): Int {
        val left = parseVersion(a)
        val right = parseVersion(b)
        for (i in 0 until maxOf(left.size, right.size)) {
            val diff = left.getOrElse(i) { 0 }.compareTo(right.getOrElse(i) { 0 })
            if (diff != 0) return diff
        }
        return 0
    }

    private fun parseVersion(version: String): List<Int> =
        version.trim()
            .removePrefix("v")
            .removePrefix("V")
            .split('.', '-', '+')
            .map { part -> part.takeWhile { it.isDigit() }.toIntOrNull() ?: 0 }
}
