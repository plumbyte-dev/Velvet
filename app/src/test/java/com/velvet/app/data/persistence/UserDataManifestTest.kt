package com.velvet.app.data.persistence

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Manifest is untrusted input from shared storage: parsing must be strict. */
class UserDataManifestTest {

    private val validSha = "a".repeat(64)

    private fun manifest(
        snapshotName: String = "velvet.db",
        previousSnapshotName: String? = null,
        preferencesName: String? = "preferences.json",
    ) = UserDataManifest(
        backupVersion = UserDataManifest.CURRENT_BACKUP_VERSION,
        databaseVersion = 5,
        appVersion = "1.5.0",
        createdAtMs = 1_766_000_000_000L,
        sha256 = validSha,
        sections = listOf("room_db", "preferences"),
        snapshotName = snapshotName,
        previousSnapshotName = previousSnapshotName,
        preferencesName = preferencesName,
    )

    @Test
    fun `round trip keeps every field`() {
        val original = manifest(previousSnapshotName = "velvet.db.prev")
        val parsed = UserDataManifest.parse(original.toJson())
        assertEquals(original, parsed)
    }

    @Test
    fun `round trip keeps the previous snapshot checksum`() {
        val original = manifest(previousSnapshotName = "velvet.db.prev")
            .copy(previousSha256 = "b".repeat(64))
        assertEquals(original, UserDataManifest.parse(original.toJson()))
    }

    @Test
    fun `absent or malformed json is rejected`() {
        assertNull(UserDataManifest.parse(null))
        assertNull(UserDataManifest.parse(""))
        assertNull(UserDataManifest.parse("not json"))
        assertNull(UserDataManifest.parse("{}"))
    }

    @Test
    fun `path traversal in any file name is rejected`() {
        assertNull(UserDataManifest.parse(manifest(snapshotName = "../velvet.db").toJson()))
        assertNull(UserDataManifest.parse(manifest(snapshotName = "sub/velvet.db").toJson()))
        assertNull(
            UserDataManifest.parse(manifest(previousSnapshotName = "..\\secret.db").toJson())
        )
        assertNull(
            UserDataManifest.parse(manifest(preferencesName = "../../prefs.json").toJson())
        )
    }

    @Test
    fun `bad checksum or version is rejected`() {
        val badSha = manifest().copy(sha256 = "xyz").toJson()
        assertNull(UserDataManifest.parse(badSha))
        val badVersion = manifest().copy(databaseVersion = 0).toJson()
        assertNull(UserDataManifest.parse(badVersion))
    }

    @Test
    fun `safe file name check`() {
        assertTrue(UserDataManifest.isSafeFileName("velvet.db"))
        assertTrue(UserDataManifest.isSafeFileName("velvet.db.prev"))
        assertFalse(UserDataManifest.isSafeFileName(null))
        assertFalse(UserDataManifest.isSafeFileName(""))
        assertFalse(UserDataManifest.isSafeFileName("."))
        assertFalse(UserDataManifest.isSafeFileName(".."))
        assertFalse(UserDataManifest.isSafeFileName("a/b"))
        assertFalse(UserDataManifest.isSafeFileName("a\\b"))
    }
}
