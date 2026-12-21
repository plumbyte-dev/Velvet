package com.velvet.app.data.persistence

/** One `downloads` index row: filePath is either a legacy absolute path or a SAF file name. */
data class IndexedDownload(val songId: String, val filePath: String)

data class DownloadReconcilePlan(val removeSongIds: List<String>)

/**
 * Decide which download index rows are dead.
 *
 * Rows written by older builds hold an absolute private path; rows written by
 * the SAF-backed downloader hold a plain file name inside the backup folder.
 * A row is kept only when its file can still be found:
 *  - absolute path -> [legacyFileExists] on the path;
 *  - plain name    -> present in [filesOnDisk] (names listed from the SAF folder).
 *
 * Pure on purpose: the full matrix is unit-tested without Android.
 */
fun planDownloadReconcile(
    rows: List<IndexedDownload>,
    filesOnDisk: Set<String>,
    legacyFileExists: (String) -> Boolean = { false },
): DownloadReconcilePlan = DownloadReconcilePlan(
    removeSongIds = rows.filter { row ->
        if (row.filePath.startsWith("/")) !legacyFileExists(row.filePath)
        else row.filePath !in filesOnDisk
    }.map { it.songId },
)
