package com.velvet.app.data.persistence

import org.junit.Test
import kotlin.test.assertEquals

/**
 * The full restore matrix from the plan. Every row must be covered so a future
 * change cannot silently start overwriting existing user data.
 */
class RestoreDecisionTest {

    private val manifest = UserDataManifest(
        backupVersion = UserDataManifest.CURRENT_BACKUP_VERSION,
        databaseVersion = 5,
        appVersion = "1.5.0",
        createdAtMs = 1_766_000_000_000L,
        sha256 = "a".repeat(64),
        sections = listOf("room_db"),
        snapshotName = "velvet.db",
    )

    private fun inputs(
        persistentDirAvailable: Boolean = true,
        manifest: UserDataManifest? = this.manifest,
        checksumValid: Boolean = true,
        integrityCheckPassed: Boolean = true,
        privateDataPresent: Boolean = false,
        currentDatabaseVersion: Int = 5,
        previousSnapshotAvailable: Boolean = false,
    ) = RestoreInputs(
        persistentDirAvailable = persistentDirAvailable,
        manifest = manifest,
        checksumValid = checksumValid,
        integrityCheckPassed = integrityCheckPassed,
        privateDataPresent = privateDataPresent,
        currentDatabaseVersion = currentDatabaseVersion,
        previousSnapshotAvailable = previousSnapshotAvailable,
    )

    @Test
    fun `no persistent data means a fresh profile`() {
        assertEquals(RestoreAction.FRESH_PROFILE, decideRestore(inputs(manifest = null)))
    }

    @Test
    fun `unavailable directory degrades to private-only`() {
        assertEquals(
            RestoreAction.UNAVAILABLE,
            decideRestore(inputs(persistentDirAvailable = false)),
        )
    }

    @Test
    fun `valid mirror and empty private database restores`() {
        assertEquals(RestoreAction.RESTORE, decideRestore(inputs()))
    }

    @Test
    fun `older schema restores and lets Room migrate`() {
        assertEquals(
            RestoreAction.RESTORE,
            decideRestore(inputs(currentDatabaseVersion = 6)),
        )
    }

    @Test
    fun `newer schema is refused and files are kept`() {
        assertEquals(
            RestoreAction.REFUSE_NEWER_SCHEMA,
            decideRestore(inputs(currentDatabaseVersion = 4)),
        )
    }

    @Test
    fun `existing private data is never overwritten`() {
        assertEquals(
            RestoreAction.KEEP_CURRENT,
            decideRestore(inputs(privateDataPresent = true)),
        )
    }

    @Test
    fun `failed checksum falls back to the previous snapshot`() {
        assertEquals(
            RestoreAction.TRY_PREVIOUS,
            decideRestore(inputs(checksumValid = false, previousSnapshotAvailable = true)),
        )
        assertEquals(
            RestoreAction.FRESH_PROFILE,
            decideRestore(inputs(checksumValid = false, previousSnapshotAvailable = false)),
        )
    }

    @Test
    fun `failed integrity check falls back to the previous snapshot`() {
        assertEquals(
            RestoreAction.TRY_PREVIOUS,
            decideRestore(inputs(integrityCheckPassed = false, previousSnapshotAvailable = true)),
        )
        assertEquals(
            RestoreAction.FRESH_PROFILE,
            decideRestore(inputs(integrityCheckPassed = false, previousSnapshotAvailable = false)),
        )
    }
}
