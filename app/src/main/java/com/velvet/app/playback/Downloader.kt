package com.velvet.app.playback

import android.content.Context
import android.net.Uri
import androidx.media3.datasource.DataSpec
import com.velvet.app.data.DownloadEntity
import com.velvet.app.data.VelvetDatabase
import com.velvet.app.data.SongEntity
import com.velvet.app.data.persistence.IndexedDownload
import com.velvet.app.data.persistence.SafUserDataStore
import com.velvet.app.data.persistence.planDownloadReconcile
import com.velvet.core.SongItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.io.File
import java.io.OutputStream

/**
 * Downloads: fetch a song's full stream once and keep it on disk.
 *
 * The audio file lives in the persistent SAF backup folder
 * (`<picked>/Velvet/Downloads/<songId>.<webm|m4a>`), so it survives an uninstall
 * together with the Room `downloads` index. Without a backup folder it falls
 * back to the old private `filesDir/streams` (playable, but not persistent).
 *
 * Playback goes through the same fake-URI resolver, which serves the local copy
 * when it exists (see ResolvingDataSource), so a download also works offline.
 */
class Downloader(
    private val context: Context,
    private val resolver: StreamResolver,
    private val database: VelvetDatabase,
    private val store: SafUserDataStore,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Song ids currently downloading (UI can show a spinner). */
    private val _inFlight = MutableStateFlow<Set<String>>(emptySet())
    val inFlight: StateFlow<Set<String>> = _inFlight

    /** Short user-facing result messages ("Downloaded X", "Download failed: X"). */
    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val events: SharedFlow<String> = _events

    init {
        // One-time housekeeping: move legacy private downloads into the backup
        // folder, drop index rows whose file is gone, keep the folder tidy.
        scope.launch {
            runCatching { migrateLegacyDownloads() }
            runCatching { reconcile() }
            runCatching { store.ensureDownloadsNomedia() }
        }
    }

    /** Start downloading [song] (no-op when already downloading). */
    fun download(song: SongItem) {
        if (song.id.isBlank() || _inFlight.value.contains(song.id)) return
        _inFlight.value = _inFlight.value + song.id
        scope.launch {
            try {
                val existing = findLocal(song.id)
                if (existing != null) {
                    // File already on disk (e.g. the index row was lost): re-index, don't re-fetch.
                    indexDownload(song, existing)
                    return@launch
                }
                val format = resolver.resolve(song.id).format
                val ext = if (format.mimeType.startsWith("audio/mp4")) "m4a" else "webm"
                val name = "${song.id}.$ext"
                val source = ResolvingDataSourceFactory(context, resolver) { id ->
                    if (id == song.id) null else localSource(id)
                }.createDataSource()
                source.open(DataSpec(Uri.parse(song.id)))
                var total = 0L
                val writeBlock: (OutputStream) -> Unit = { out ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = source.read(buffer, 0, buffer.size)
                        if (read < 0) break
                        out.write(buffer, 0, read)
                        total += read
                    }
                }
                val saved: String? = try {
                    if (store.isAvailable()) {
                        if (store.writeDownload(name, format.mimeType, writeBlock)) name else null
                    } else {
                        writeLegacyFile(name, writeBlock)
                    }
                } finally {
                    runCatching { source.close() }
                }
                if (saved != null) {
                    indexDownload(song, saved, total)
                    _events.emit("Downloaded ${song.title}")
                } else {
                    android.util.Log.w(TAG, "Download write failed for song=${song.id}")
                    _events.emit("Download failed: ${song.title}")
                }
            } catch (e: Exception) {
                android.util.Log.w(TAG, "Download failed for song=${song.id}: ${e.message}", e)
                _events.emit("Download failed: ${song.title}")
            } finally {
                _inFlight.value = _inFlight.value - song.id
            }
        }
    }

    /** Existing local copy: backup-folder name first, then a legacy private file path. */
    private suspend fun findLocal(songId: String): String? {
        for (ext in listOf("webm", "m4a")) {
            val name = "$songId.$ext"
            if (store.downloadDocument(name) != null) return name
        }
        for (ext in listOf("webm", "m4a")) {
            val file = File(legacyStreamsDir(context), "$songId.$ext")
            if (file.isFile) return file.absolutePath
        }
        return null
    }

    /** Legacy private target, used only when no backup folder is configured. */
    private fun writeLegacyFile(name: String, write: (OutputStream) -> Unit): String? =
        runCatching {
            val dir = legacyStreamsDir(context).apply { mkdirs() }
            val tmp = File(dir, "$name.part")
            tmp.outputStream().use(write)
            val dest = File(dir, name)
            if (dest.exists()) dest.delete()
            check(tmp.renameTo(dest)) { "Could not store the download" }
            dest.absolutePath
        }.getOrNull()

    /** Index the song and its file (filePath = SAF file name or legacy absolute path). */
    private suspend fun indexDownload(song: SongItem, filePath: String, bytes: Long = -1L) {
        database.songDao().upsert(
            SongEntity(
                songId = song.id,
                title = song.title,
                artistName = song.displaySubtitle,
                thumbnailUrl = song.thumbnailUrl,
                durationMs = song.durationMs,
                updatedAtMs = System.currentTimeMillis(),
            )
        )
        val existing = database.downloadDao().byId(song.id)
        database.downloadDao().insert(
            DownloadEntity(
                songId = song.id,
                filePath = filePath,
                mimeType = existing?.mimeType
                    ?: if (filePath.endsWith(".m4a")) "audio/mp4" else "audio/webm",
                bytes = if (bytes >= 0) bytes else existing?.bytes ?: 0L,
                downloadedAtMs = existing?.downloadedAtMs ?: System.currentTimeMillis(),
            )
        )
    }

    /** Delete one download's file and index row. */
    fun remove(songId: String) {
        scope.launch {
            runCatching {
                val row = database.downloadDao().byId(songId)
                row?.filePath?.let { path ->
                    if (path.startsWith("/")) File(path).delete() else store.deleteDownload(path)
                }
                database.downloadDao().remove(songId)
            }
        }
    }

    /**
     * The local copy for [songId], if any: backup folder first, then legacy
     * private storage. Called from ExoPlayer's loader thread, hence runBlocking
     * (SAF lookups are blocking ContentResolver calls).
     */
    fun localSource(songId: String): LocalAudioSource? {
        val safUri = runBlocking {
            listOf("webm", "m4a").firstNotNullOfOrNull { ext ->
                store.downloadDocument("$songId.$ext")?.uri
            }
        }
        if (safUri != null) return LocalAudioSource.UriSource(safUri)
        for (ext in listOf("webm", "m4a")) {
            val file = File(legacyStreamsDir(context), "$songId.$ext")
            if (file.isFile) return LocalAudioSource.FileSource(file)
        }
        return null
    }

    /** Re-check the index against the files on disk (after a restore or folder change). */
    suspend fun reconcile() {
        val names = store.listDownloads().map { it.name }.toSet()
        val rows = database.downloadDao().all()
        val plan = planDownloadReconcile(
            rows = rows.map { IndexedDownload(it.songId, it.filePath) },
            filesOnDisk = names,
            legacyFileExists = { path -> File(path).isFile },
        )
        plan.removeSongIds.forEach { database.downloadDao().remove(it) }
    }

    fun reconcileAsync() {
        scope.launch { runCatching { reconcile() } }
    }

    /** Move private-storage downloads into the backup folder (when one is configured). */
    private suspend fun migrateLegacyDownloads() {
        val files = legacyStreamsDir(context)
            .listFiles()
            ?.filter { it.isFile && !it.name.endsWith(".part") }
            ?: return
        if (files.isEmpty() || !store.isAvailable()) return
        for (file in files) {
            val name = file.name
            val songId = name.substringBeforeLast('.')
            if (store.downloadDocument(name) == null) {
                val mime = if (name.endsWith(".m4a")) "audio/mp4" else "audio/webm"
                val copied = store.writeDownload(name, mime) { out ->
                    file.inputStream().use { it.copyTo(out) }
                }
                if (!copied) continue
            }
            database.downloadDao().byId(songId)?.let { row ->
                database.downloadDao().insert(row.copy(filePath = name))
            }
            file.delete()
        }
    }

    companion object {
        private const val TAG = "Downloader"

        /** Legacy private directory for downloaded audio. */
        fun legacyStreamsDir(context: Context): File = File(context.filesDir, "streams")
    }
}
