package com.velvet.app.data

import com.velvet.core.ItemKind
import com.velvet.core.SongItem
import com.velvet.core.classifiedKind
import kotlinx.coroutines.flow.Flow

/** Map a catalogue row to its songs-table entity (artist display name prefers linked refs). */
fun SongItem.toSongEntity(nowMs: Long = System.currentTimeMillis()): SongEntity = SongEntity(
    songId = id,
    title = title,
    artistName = artistRefs.firstOrNull()?.name ?: artist,
    thumbnailUrl = thumbnailUrl,
    durationMs = durationMs,
    albumBrowseId = albumRef?.browseId,
    albumTitle = albumRef?.title,
    updatedAtMs = nowMs,
)

/** Map a stored song row back to a playable SongItem (kind SONG; subtitle carries the artist). */
fun SongEntity.toSongItem(): SongItem = SongItem(
    id = songId,
    title = title,
    subtitle = artistName,
    durationText = durationMs?.let { ms ->
        val totalSeconds = (ms / 1000).toInt()
        if (totalSeconds >= 3600) {
            "%d:%02d:%02d".format(totalSeconds / 3600, (totalSeconds % 3600) / 60, totalSeconds % 60)
        } else {
            "%d:%02d".format(totalSeconds / 60, totalSeconds % 60)
        }
    },
    thumbnailUrl = thumbnailUrl,
    browseId = albumBrowseId,
    kind = ItemKind.SONG,
    durationMs = durationMs,
    albumRef = albumTitle?.let { com.velvet.core.AlbumRef(it, albumBrowseId) },
)

/**
 * A2 local-library operations over Room v2: song cataloguing from catalogue rows, local
 * playlists (create/rename/delete/add/remove/reorder), likes, and artist follows.
 * All writes are local-only and offline-safe; callers upsert songs before referencing them
 * (foreign keys playlist_songs/likes → songs).
 */
class LibraryRepository(private val database: VelvetDatabase) {
    val playlists: Flow<List<PlaylistWithCount>> = database.playlistDao().observePlaylists()
    val playlistPreviews: Flow<List<PlaylistPreviewThumb>> = database.playlistDao().observePreviewThumbs()
    val likedIds: Flow<List<String>> = database.likeDao().observeLikedIds()
    val likedSongs: Flow<List<SongEntity>> = database.likeDao().observeLikedSongs()
    val followedIds: Flow<List<String>> = database.followDao().observeFollowedIds()
    val likedAlbumIds: Flow<List<String>> = database.likedAlbumDao().observeIds()
    val likedAlbums: Flow<List<LikedAlbumEntity>> = database.likedAlbumDao().observeAll()

    fun playlistSongs(playlistId: Long): Flow<List<SongEntity>> =
        database.playlistDao().observeSongs(playlistId)

    fun playlist(playlistId: Long): Flow<PlaylistEntity?> =
        database.playlistDao().observePlaylist(playlistId)

    /** Catalogue a song row plus its linked artists/album (no-op for non-song rows without an id). */
    suspend fun upsertSong(item: SongItem) {
        if (item.id.isBlank()) return
        val now = System.currentTimeMillis()
        database.songDao().upsert(item.toSongEntity(now))
        val artists = item.artistRefs.mapNotNull { ref ->
            ref.browseId?.let { ArtistEntity(it, ref.name, null, now) }
        }
        if (artists.isNotEmpty()) database.artistDao().upsertAll(artists)
        val albumRef = item.albumRef
        albumRef?.browseId?.let { albumId ->
            database.albumDao().upsert(
                AlbumEntity(
                    browseId = albumId,
                    title = albumRef.title,
                    artistBrowseId = item.artistRefs.firstOrNull()?.browseId,
                    artistName = item.artistRefs.firstOrNull()?.name,
                    thumbnailUrl = item.thumbnailUrl,
                    updatedAtMs = now,
                )
            )
        }
    }

    /** Catalogue an artist row (for follows) and link any artist refs it carries. */
    suspend fun upsertArtist(item: SongItem) {
        val browseId = item.browseId ?: return
        val now = System.currentTimeMillis()
        database.artistDao().upsert(ArtistEntity(browseId, item.title, item.thumbnailUrl, now))
    }

    suspend fun createPlaylist(name: String): Long {
        val now = System.currentTimeMillis()
        return database.playlistDao().create(PlaylistEntity(name = name.trim(), createdAtMs = now, updatedAtMs = now))
    }

    suspend fun renamePlaylist(playlistId: Long, name: String) {
        database.playlistDao().rename(playlistId, name.trim(), System.currentTimeMillis())
    }

    suspend fun deletePlaylist(playlistId: Long) {
        database.playlistDao().delete(playlistId)
    }

    /** Catalogue the song, then append it to the playlist (ignored if already present). */
    suspend fun addToPlaylist(playlistId: Long, item: SongItem) {
        if (item.id.isBlank()) return
        upsertSong(item)
        val now = System.currentTimeMillis()
        database.playlistDao().addSong(playlistId, item.id, now)
        database.playlistDao().touch(playlistId, now)
    }

    suspend fun removeFromPlaylist(playlistId: Long, songId: String) {
        database.playlistDao().removeSong(playlistId, songId)
        database.playlistDao().touch(playlistId, System.currentTimeMillis())
    }

    suspend fun moveInPlaylist(playlistId: Long, fromPosition: Int, toPosition: Int) {
        database.playlistDao().move(playlistId, fromPosition, toPosition, System.currentTimeMillis())
    }

    /** Toggle like state; returns the new liked state. The song is catalogued first (FK). */
    suspend fun toggleLike(item: SongItem, currentlyLiked: Boolean): Boolean {
        if (item.id.isBlank()) return currentlyLiked
        return if (currentlyLiked) {
            database.likeDao().unlike(item.id)
            false
        } else {
            upsertSong(item)
            database.likeDao().like(LikeEntity(item.id, System.currentTimeMillis()))
            true
        }
    }

    /** Toggle artist follow state; returns the new followed state. */
    suspend fun toggleFollow(item: SongItem, currentlyFollowed: Boolean): Boolean {
        val browseId = item.browseId ?: return currentlyFollowed
        return if (currentlyFollowed) {
            database.followDao().unfollow(browseId)
            false
        } else {
            upsertArtist(item)
            database.followDao().follow(FollowEntity(browseId, System.currentTimeMillis()))
            true
        }
    }

    /** Toggle a saved album; returns the new saved state. Display metadata is stored locally. */
    suspend fun toggleAlbumLike(item: SongItem, currentlyLiked: Boolean): Boolean {
        val browseId = item.browseId ?: return currentlyLiked
        return if (currentlyLiked) {
            database.likedAlbumDao().unlike(browseId)
            false
        } else {
            database.likedAlbumDao().like(
                LikedAlbumEntity(
                    browseId = browseId,
                    title = item.title,
                    artistName = item.artist.ifBlank { null },
                    thumbnailUrl = item.thumbnailUrl,
                    likedAtMs = System.currentTimeMillis(),
                )
            )
            true
        }
    }

    /** Kind helper for UI surfaces (keeps classifier imports in one place). */
    fun kindOf(item: SongItem): ItemKind = item.classifiedKind
}
