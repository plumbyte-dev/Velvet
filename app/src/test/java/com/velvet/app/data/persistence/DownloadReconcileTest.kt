package com.velvet.app.data.persistence

import org.junit.Test
import kotlin.test.assertEquals

class DownloadReconcileTest {

    private fun rows(vararg pairs: Pair<String, String>) =
        pairs.map { (songId, filePath) -> IndexedDownload(songId, filePath) }

    @Test
    fun `saf rows survive only when the file is on disk`() {
        val plan = planDownloadReconcile(
            rows = rows("a" to "a.webm", "b" to "b.m4a"),
            filesOnDisk = setOf("a.webm"),
        )
        assertEquals(listOf("b"), plan.removeSongIds)
    }

    @Test
    fun `legacy rows survive only when the private file exists`() {
        val plan = planDownloadReconcile(
            rows = rows("a" to "/data/user/0/com.velvet.app/files/streams/a.webm", "b" to "/old/b.webm"),
            filesOnDisk = emptySet(),
            legacyFileExists = { it.endsWith("a.webm") },
        )
        assertEquals(listOf("b"), plan.removeSongIds)
    }

    @Test
    fun `every row with a present file is kept`() {
        val plan = planDownloadReconcile(
            rows = rows("a" to "a.webm"),
            filesOnDisk = setOf("a.webm"),
        )
        assertEquals(emptyList(), plan.removeSongIds)
    }
}
