package com.velvet.app.data.persistence

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.RoomDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.Callable

/** Result of writing a mirror snapshot. */
enum class SnapshotResult { SUCCESS, NO_SOURCE, UNAVAILABLE }

/** Result of staging a restore from the backup folder. */
sealed interface RestoreOutcome {
    data object Restored : RestoreOutcome
    data object NothingToRestore : RestoreOutcome
    data object RefusedNewerSchema : RestoreOutcome
    data object Unavailable : RestoreOutcome
}

/**
 * Copies the live Room database into the SAF mirror and stages restores back.
 *
 * Snapshot: WAL checkpoint -> copy the main DB file while a Room transaction
 * blocks writers -> quick_check + SHA-256 -> publish to the SAF folder ->
 * preferences -> manifest -> prune. Unique file names mean a crash at any point
 * leaves the previous manifest and its files fully valid.
 *
 * Restore: validate the newest usable manifest and stage the snapshot into
 * private files ([PendingRestore]). It is applied on the next process start
 * because Room may already be open when the user picks the folder.
 */
class RoomSnapshotter(
    private val context: Context,
    private val store: SafUserDataStore,
) {

    fun privateDbFile(): File = context.getDatabasePath(DB_NAME)

    /** Write the current database + preferences into the backup folder. */
    suspend fun snapshot(
        database: RoomDatabase,
        currentDatabaseVersion: Int,
        preferencesJson: String?,
    ): SnapshotResult = withContext(Dispatchers.IO) {
        val source = privateDbFile()
        if (!source.isFile || source.length() == 0L) return@withContext SnapshotResult.NO_SOURCE
        if (!store.isAvailable()) return@withContext SnapshotResult.UNAVAILABLE

        val tmp = File(context.cacheDir, "velvet-snapshot.tmp")
        try {
            // Push every committed page into the main file; later writes go to the WAL again.
            runCatching {
                database.query("PRAGMA wal_checkpoint(TRUNCATE)", null).use { it.moveToFirst() }
            }
            // A transaction keeps writes and auto-checkpoints away while we copy.
            database.runInTransaction(
                Callable {
                    source.inputStream().use { input ->
                        FileOutputStream(tmp).use { out ->
                            input.copyTo(out, COPY_BUFFER)
                            out.fd.sync()
                        }
                    }
                    true
                }
            )
            val sha = sha256(tmp) ?: return@withContext fail(tmp)
            if (inspect(tmp)?.integrityOk != true) return@withContext fail(tmp)
            deleteSidecars(tmp)

            val createdAtMs = System.currentTimeMillis()
            val snapshotName = "${SafUserDataStore.SNAPSHOT_PREFIX}$createdAtMs.db"
            if (!store.publishSnapshot(snapshotName, tmp)) return@withContext fail(tmp)
            tmp.delete()
            val preferencesName = if (preferencesJson != null) {
                "${SafUserDataStore.PREFERENCES_PREFIX}$createdAtMs${SafUserDataStore.JSON_SUFFIX}"
                    .takeIf { store.writePreferences(it, preferencesJson) }
            } else {
                null
            }
            val old = store.manifests().firstOrNull()
            val manifest = UserDataManifest(
                backupVersion = UserDataManifest.CURRENT_BACKUP_VERSION,
                databaseVersion = currentDatabaseVersion,
                appVersion = appVersionName(),
                createdAtMs = createdAtMs,
                sha256 = sha,
                sections = buildList {
                    add(SECTION_ROOM_DB)
                    if (preferencesName != null) add(SECTION_PREFERENCES)
                },
                snapshotName = snapshotName,
                previousSnapshotName = old?.snapshotName,
                previousSha256 = old?.sha256,
                preferencesName = preferencesName,
            )
            if (!store.writeManifest(manifest)) return@withContext SnapshotResult.UNAVAILABLE
            store.prune(
                setOfNotNull(
                    snapshotName,
                    preferencesName,
                    // The manifest itself must survive its own prune.
                    "${SafUserDataStore.MANIFEST_PREFIX}$createdAtMs${SafUserDataStore.JSON_SUFFIX}",
                    old?.snapshotName,
                    old?.preferencesName,
                    old?.createdAtMs?.let {
                        "${SafUserDataStore.MANIFEST_PREFIX}$it${SafUserDataStore.JSON_SUFFIX}"
                    },
                )
            )
            SnapshotResult.SUCCESS
        } catch (_: Exception) {
            fail(tmp)
        } finally {
            tmp.delete()
        }
    }

    /**
     * Validate the newest usable snapshot in the configured folder and stage it
     * into private files. The caller restarts the app so it can be applied
     * before Room opens.
     */
    suspend fun stageRestore(currentDatabaseVersion: Int): RestoreOutcome =
        withContext(Dispatchers.IO) {
            if (!store.isAvailable()) return@withContext RestoreOutcome.Unavailable
            val manifests = store.manifests()
            if (manifests.isEmpty()) return@withContext RestoreOutcome.NothingToRestore
            val candidate = File(context.cacheDir, "velvet-restore-candidate.db")
            try {
                manifests.forEachIndexed { index, manifest ->
                    val read = store.readSnapshot(manifest.snapshotName, candidate)
                    val checksumValid = read &&
                        manifest.sha256.equals(sha256(candidate), ignoreCase = true)
                    val inspection = if (checksumValid) inspect(candidate) else null
                    val action = decideRestore(
                        RestoreInputs(
                            persistentDirAvailable = true,
                            // The file's own user_version is authoritative on restore.
                            manifest = manifest.copy(
                                databaseVersion = inspection?.version ?: manifest.databaseVersion,
                            ),
                            checksumValid = checksumValid,
                            integrityCheckPassed = inspection?.integrityOk == true,
                            privateDataPresent = false,
                            currentDatabaseVersion = currentDatabaseVersion,
                            previousSnapshotAvailable = index < manifests.lastIndex,
                        )
                    )
                    when (action) {
                        RestoreAction.RESTORE -> {
                            val staged = File(context.filesDir, PendingRestore.DB_NAME)
                            if (!candidate.copyTo(staged, overwrite = true).exists()) {
                                return@withContext RestoreOutcome.NothingToRestore
                            }
                            manifest.preferencesName?.let { name ->
                                store.readPreferences(name)?.let {
                                    PendingRestore.writePreferences(context, it)
                                }
                            }
                            return@withContext RestoreOutcome.Restored
                        }
                        RestoreAction.REFUSE_NEWER_SCHEMA ->
                            return@withContext RestoreOutcome.RefusedNewerSchema
                        RestoreAction.TRY_PREVIOUS -> Unit
                        else -> Unit
                    }
                }
                RestoreOutcome.NothingToRestore
            } finally {
                candidate.delete()
            }
        }

    /** Package version for the manifest; never includes user identifiers. */
    private fun appVersionName(): String = runCatching {
        @Suppress("DEPRECATION")
        context.packageManager.getPackageInfo(context.packageName, 0).versionName
    }.getOrNull().orEmpty()

    private fun fail(tmp: File): SnapshotResult {
        tmp.delete()
        deleteSidecars(tmp)
        return SnapshotResult.UNAVAILABLE
    }

    private fun deleteSidecars(file: File) {
        File(file.path + "-wal").delete()
        File(file.path + "-shm").delete()
    }

    private data class DbInspection(val version: Int, val integrityOk: Boolean)

    /** Read-only sanity check of a database file: schema version + quick_check. */
    private fun inspect(file: File): DbInspection? = runCatching {
        val db = SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY)
        try {
            val integrityOk = db.rawQuery("PRAGMA quick_check", null).use { cursor ->
                cursor.moveToFirst() && cursor.getString(0).equals("ok", ignoreCase = true)
            }
            val version = db.rawQuery("PRAGMA user_version", null).use { cursor ->
                if (cursor.moveToFirst()) cursor.getInt(0) else -1
            }
            DbInspection(version, integrityOk)
        } finally {
            db.close()
        }
    }.getOrNull()

    private fun sha256(file: File): String? = runCatching {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(COPY_BUFFER)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        digest.digest().joinToString("") { "%02x".format(it) }
    }.getOrNull()

    companion object {
        const val DB_NAME = "velvet.db"
        const val SECTION_ROOM_DB = "room_db"
        const val SECTION_PREFERENCES = "preferences"
        private const val COPY_BUFFER = 64 * 1024
    }
}
