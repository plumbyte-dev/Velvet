package com.velvet.app.data.persistence

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant

/**
 * Metadata stored next to the persistent Room snapshot in
 * `Android/media/<pkg>/UserData/manifest.json`.
 *
 * SECURITY: this file lives in shared storage and is UNTRUSTED on restore.
 * Only allow-listed fields are accepted, and every file name must stay inside
 * the UserData directory (see [isSafeFileName]) before it is touched on disk.
 */
data class UserDataManifest(
    val backupVersion: Int,
    val databaseVersion: Int,
    val appVersion: String,
    val createdAtMs: Long,
    val sha256: String,
    val sections: List<String>,
    val snapshotName: String,
    val previousSnapshotName: String? = null,
    val previousSha256: String? = null,
    val preferencesName: String? = null,
) {
    fun toJson(): String = JSONObject()
        .put(KEY_BACKUP_VERSION, backupVersion)
        .put(KEY_DATABASE_VERSION, databaseVersion)
        .put(KEY_APP_VERSION, appVersion)
        .put(KEY_CREATED_AT, Instant.ofEpochMilli(createdAtMs).toString())
        .put(KEY_SHA256, sha256)
        .put(KEY_SECTIONS, JSONArray(sections))
        .put(KEY_SNAPSHOT, snapshotName)
        .apply {
            previousSnapshotName?.let { put(KEY_PREVIOUS_SNAPSHOT, it) }
            previousSha256?.let { put(KEY_PREVIOUS_SHA256, it) }
            preferencesName?.let { put(KEY_PREFERENCES, it) }
        }
        .toString(2)

    companion object {
        /** Bumped only when the on-disk layout changes incompatibly. */
        const val CURRENT_BACKUP_VERSION = 1

        const val FILE_NAME = "manifest.json"

        private const val KEY_BACKUP_VERSION = "backup_version"
        private const val KEY_DATABASE_VERSION = "database_version"
        private const val KEY_APP_VERSION = "app_version"
        private const val KEY_CREATED_AT = "created_at"
        private const val KEY_SHA256 = "sha256"
        private const val KEY_SECTIONS = "data_sections"
        private const val KEY_SNAPSHOT = "snapshot"
        private const val KEY_PREVIOUS_SNAPSHOT = "previous_snapshot"
        private const val KEY_PREVIOUS_SHA256 = "previous_sha256"
        private const val KEY_PREFERENCES = "preferences"

        /**
         * Parse a manifest read from disk. Returns null when it is absent,
         * malformed, or references anything that is not a plain file name.
         */
        fun parse(raw: String?): UserDataManifest? {
            if (raw.isNullOrBlank()) return null
            val obj = runCatching { JSONObject(raw) }.getOrNull() ?: return null

            val snapshotName = obj.optString(KEY_SNAPSHOT)
            if (!isSafeFileName(snapshotName)) return null
            val previousSnapshotName = obj.optString(KEY_PREVIOUS_SNAPSHOT).ifBlank { null }
            if (previousSnapshotName != null && !isSafeFileName(previousSnapshotName)) return null
            val previousSha256 = obj.optString(KEY_PREVIOUS_SHA256).ifBlank { null }?.lowercase()
            if (previousSha256 != null && !isSha256Hex(previousSha256)) return null
            val preferencesName = obj.optString(KEY_PREFERENCES).ifBlank { null }
            if (preferencesName != null && !isSafeFileName(preferencesName)) return null

            val sha256 = obj.optString(KEY_SHA256)
            if (!isSha256Hex(sha256)) return null

            val backupVersion = obj.optInt(KEY_BACKUP_VERSION, -1)
            val databaseVersion = obj.optInt(KEY_DATABASE_VERSION, -1)
            if (backupVersion <= 0 || databaseVersion <= 0) return null

            val createdAtMs = runCatching {
                Instant.parse(obj.getString(KEY_CREATED_AT)).toEpochMilli()
            }.getOrNull() ?: return null

            val sectionsArray = obj.optJSONArray(KEY_SECTIONS) ?: JSONArray()
            val sections = (0 until sectionsArray.length()).mapNotNull { index ->
                sectionsArray.optString(index).takeIf { it.isNotBlank() }
            }

            return UserDataManifest(
                backupVersion = backupVersion,
                databaseVersion = databaseVersion,
                appVersion = obj.optString(KEY_APP_VERSION),
                createdAtMs = createdAtMs,
                sha256 = sha256.lowercase(),
                sections = sections,
                snapshotName = snapshotName,
                previousSnapshotName = previousSnapshotName,
                previousSha256 = previousSha256,
                preferencesName = preferencesName,
            )
        }

        /**
         * True when [name] is a plain file name: no path separators, no
         * traversal, no NUL. Everything read from the manifest is validated
         * with this before touching the filesystem.
         */
        fun isSafeFileName(name: String?): Boolean =
            !name.isNullOrBlank() &&
                name != "." && name != ".." &&
                !name.contains('/') && !name.contains('\\') && !name.contains('\u0000')

        private fun isSha256Hex(value: String): Boolean =
            value.length == 64 && value.all { it in "0123456789abcdefABCDEF" }
    }
}
