package com.velvet.app.data.persistence

import android.content.Context
import java.io.File

/**
 * A validated backup waiting to be applied at the next process start.
 *
 * Staged from the SAF folder by [RoomSnapshotter.stageRestore]; applied by
 * `VelvetDatabase.get` (database) and `VelvetApp` (preferences) before anything
 * reads them, because Room may already be open when the user picks the folder.
 *
 * This is the only path allowed to replace an existing private database, and
 * only because the user explicitly asked to restore - the old file is still
 * kept aside as `velvet.db.before-restore`.
 */
object PendingRestore {
    const val DB_NAME = "pending-restore.db"
    const val PREFS_NAME = "pending-restore-preferences.json"

    fun hasDatabase(context: Context): Boolean = File(context.filesDir, DB_NAME).isFile

    fun hasPreferences(context: Context): Boolean = File(context.filesDir, PREFS_NAME).isFile

    fun writePreferences(context: Context, json: String) {
        runCatching { File(context.filesDir, PREFS_NAME).writeText(json) }
    }

    /** Drop a staged restore the user chose not to apply. */
    fun discard(context: Context) {
        File(context.filesDir, DB_NAME).delete()
        File(context.filesDir, PREFS_NAME).delete()
    }

    /** Install the staged DB over the private one. Must run before Room is built. */
    fun applyDatabase(context: Context): Boolean {
        val pending = File(context.filesDir, DB_NAME)
        if (!pending.isFile) return false
        val destination = context.getDatabasePath("velvet.db")
        destination.parentFile?.mkdirs()
        val aside = File(destination.parentFile, "velvet.db.before-restore")
        val hadExisting = destination.isFile
        if (hadExisting) {
            aside.delete()
            if (!destination.renameTo(aside)) return false
        }
        File(destination.path + "-wal").delete()
        File(destination.path + "-shm").delete()
        val installed = pending.renameTo(destination) || runCatching {
            pending.copyTo(destination, overwrite = true)
            pending.delete()
            true
        }.getOrDefault(false)
        if (!installed && hadExisting) aside.renameTo(destination)
        return installed
    }
}
