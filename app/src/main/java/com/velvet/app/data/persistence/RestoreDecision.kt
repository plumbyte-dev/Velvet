package com.velvet.app.data.persistence

/** Outcome of comparing the persistent mirror with the current install. */
enum class RestoreAction {
    /** No usable mirror: start a new profile and begin mirroring. */
    FRESH_PROFILE,

    /** Mirror is valid and the private DB holds no user data: restore it. */
    RESTORE,

    /** Latest snapshot failed validation but a previous one exists: try it. */
    TRY_PREVIOUS,

    /** Private data already exists: never overwrite silently, keep mirroring. */
    KEEP_CURRENT,

    /** Mirror was written by a newer app/schema: refuse and keep the files. */
    REFUSE_NEWER_SCHEMA,

    /** Persistent directory cannot be read/written right now: run private-only. */
    UNAVAILABLE,
}

/**
 * Everything [decideRestore] needs to know. All values are produced by the
 * caller (file checks, checksum, SQLite integrity check, Room version).
 */
data class RestoreInputs(
    val persistentDirAvailable: Boolean,
    val manifest: UserDataManifest?,
    val checksumValid: Boolean,
    val integrityCheckPassed: Boolean,
    val privateDataPresent: Boolean,
    val currentDatabaseVersion: Int,
    val previousSnapshotAvailable: Boolean,
)

/**
 * Pure decision table for restoring the persistent mirror.
 *
 * Rules, in order:
 *  1. Directory unavailable -> run private-only, never crash.
 *  2. No manifest -> fresh profile.
 *  3. Snapshot failed validation -> try the previous one, else fresh profile
 *     (the bad files are kept for diagnosis, never deleted).
 *  4. Snapshot schema newer than this app -> refuse (a downgrade cannot be
 *     migrated) and keep the files.
 *  5. Private data already present -> keep it; the mirror stays a backup and a
 *     manual restore can be offered later. Never silently overwrite.
 *  6. Otherwise -> restore.
 */
fun decideRestore(inputs: RestoreInputs): RestoreAction {
    if (!inputs.persistentDirAvailable) return RestoreAction.UNAVAILABLE
    val manifest = inputs.manifest ?: return RestoreAction.FRESH_PROFILE
    if (!inputs.checksumValid || !inputs.integrityCheckPassed) {
        return if (inputs.previousSnapshotAvailable) RestoreAction.TRY_PREVIOUS
        else RestoreAction.FRESH_PROFILE
    }
    if (manifest.databaseVersion > inputs.currentDatabaseVersion) {
        return RestoreAction.REFUSE_NEWER_SCHEMA
    }
    if (inputs.privateDataPresent) return RestoreAction.KEEP_CURRENT
    return RestoreAction.RESTORE
}
