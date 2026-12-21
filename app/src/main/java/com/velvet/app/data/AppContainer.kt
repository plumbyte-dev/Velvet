package com.velvet.app.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.velvet.core.AudioQuality
import com.velvet.core.ItemKind
import com.velvet.core.SongItem
import com.velvet.core.YouTube
import com.velvet.core.classifiedKind
import com.velvet.app.data.persistence.PendingRestore
import com.velvet.app.data.persistence.PersistenceCoordinator
import com.velvet.app.data.persistence.RestoreOutcome
import com.velvet.app.data.persistence.RoomSnapshotter
import com.velvet.app.data.persistence.SafUserDataStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "velvet_prefs")

/**
 * Manual dependency container (no Hilt, per architecture). Holds the database,
 * the innertube facade, and tiny DataStore-backed local stores (recent searches in M3).
 */
class AppContainer(private val appContext: Context) {
    companion object {
        @Volatile private var shared: AppContainer? = null

        /** One container per process: the UI and the playback service share it. */
        fun get(context: Context): AppContainer = shared ?: synchronized(this) {
            shared ?: AppContainer(context.applicationContext).also { shared = it }
        }

        private const val MAX_MIRRORED_PREFS_CHARS = 4 * 1024 * 1024
        private const val MAX_MIRRORED_VALUE_CHARS = 2_000_000
    }

    val database: VelvetDatabase by lazy { VelvetDatabase.get(appContext) }
    val playEventDao: PlayEventDao by lazy { database.playEventDao() }
    val likeDao: LikeDao by lazy { database.likeDao() }
    val followDao: FollowDao by lazy { database.followDao() }
    val artistDao: ArtistDao by lazy { database.artistDao() }
    val listeningSessionDao: ListeningSessionDao by lazy { database.listeningSessionDao() }
    val recommendationImpressionDao: RecommendationImpressionDao by lazy {
        database.recommendationImpressionDao()
    }
    val likedAlbumDao: LikedAlbumDao by lazy { database.likedAlbumDao() }
    val libraryRepository: LibraryRepository by lazy { LibraryRepository(database) }
    val youTube: YouTube by lazy { YouTube() }

    // ---- Persistent mirror (user-chosen SAF folder, survives uninstall) ----

    private val backupTreeUriKey = stringPreferencesKey("backup_tree_uri")

    /** SAF folder the user picked for the on-device mirror; null until configured. */
    suspend fun backupTreeUri(): Uri? =
        appContext.dataStore.data.first()[backupTreeUriKey]?.let { Uri.parse(it) }

    /**
     * Persist the folder choice and its URI grant. The grant is per install -
     * after a reinstall the user picks the same folder again, one tap.
     */
    suspend fun setBackupFolder(uri: Uri): Boolean {
        val persisted = runCatching {
            appContext.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
            true
        }.getOrDefault(false)
        if (!persisted) return false
        appContext.dataStore.edit { it[backupTreeUriKey] = uri.toString() }
        return true
    }

    /** Mirror into the chosen folder. No-op until a folder is configured. */
    val safUserDataStore: SafUserDataStore by lazy {
        SafUserDataStore(appContext) { backupTreeUri() }
    }

    val roomSnapshotter: RoomSnapshotter by lazy {
        RoomSnapshotter(appContext, safUserDataStore)
    }

    /** Debounced snapshots of the Room DB + preferences into the backup folder. */
    val persistence: PersistenceCoordinator by lazy {
        PersistenceCoordinator(
            snapshotter = roomSnapshotter,
            currentDatabaseVersion = VelvetDatabase.CURRENT_VERSION,
            preferencesExport = { exportUserPreferences() },
        ).also { it.attach(database) }
    }

    /** Validate the configured folder and stage a restore for the next app start. */
    suspend fun stageRestoreFromBackupFolder(): RestoreOutcome =
        roomSnapshotter.stageRestore(VelvetDatabase.CURRENT_VERSION)

    /** Imports a playlist from a pasted Spotify/Deezer/YouTube Music link. */
    val playlistImporter: PlaylistImporter by lazy { PlaylistImporter(youTube) }

    /** Local taste-based recommendations (Home "For you" shelf). */
    val recommendations: RecommendationEngine by lazy { RecommendationEngine(this) }

    /** Synced lyrics: YouTube Music's own tab plus the community databases. */
    val lyrics: com.velvet.core.lyrics.LyricsRepository by lazy {
        com.velvet.core.lyrics.LyricsRepository(
            youTubeLyrics = { videoId -> youTube.lyrics(videoId) },
        )
    }

    /**
     * Stream URL resolver shared by the playback service and the in-player video view
     * (the URL caches are shared across instances, see StreamResolver.companion).
     */
    val streamResolver: com.velvet.app.playback.StreamResolver by lazy {
        com.velvet.app.playback.StreamResolver(qualityProvider = { audioQuality() })
    }

    /** A5 downloads: files live in the SAF backup folder so they survive uninstall. */
    val downloader: com.velvet.app.playback.Downloader by lazy {
        com.velvet.app.playback.Downloader(
            appContext,
            com.velvet.app.playback.StreamResolver(
                qualityProvider = { audioQuality() },
            ),
            database,
            safUserDataStore,
        )
    }

    private val recentSearchesKey = stringPreferencesKey("recent_searches")

    /** Recent searches, newest first. Stored newline-joined (queries are single-line). */
    suspend fun recentSearches(): List<String> {
        val raw = appContext.dataStore.data.first()[recentSearchesKey].orEmpty()
        return raw.split('\n').filter { it.isNotBlank() }
    }

    suspend fun addRecentSearch(query: String) {
        val trimmed = query.trim()
        if (trimmed.isBlank()) return
        val updated = (listOf(trimmed) + recentSearches())
            .distinctBy { it.lowercase() }
            .take(10)
        appContext.dataStore.edit { it[recentSearchesKey] = updated.joinToString("\n") }
    }

    suspend fun clearRecentSearches() {
        appContext.dataStore.edit { it.remove(recentSearchesKey) }
    }

    private val notificationAskedKey = booleanPreferencesKey("notification_permission_asked")

    /** Whether the notification permission has ever been asked (QA-05: ask once, at first play). */
    suspend fun notificationPermissionAsked(): Boolean =
        appContext.dataStore.data.first()[notificationAskedKey] ?: false

    suspend fun setNotificationPermissionAsked() {
        appContext.dataStore.edit { it[notificationAskedKey] = true }
    }

    private val audioQualityKey = stringPreferencesKey("audio_quality")

    private val keepPlayingKey = booleanPreferencesKey("keep_playing_after_close")

    /** Keep the music running when the app is swiped from Recents (Settings toggle). */
    suspend fun keepPlayingAfterClose(): Boolean =
        appContext.dataStore.data.first()[keepPlayingKey] ?: false

    suspend fun setKeepPlayingAfterClose(value: Boolean) {
        appContext.dataStore.edit { it[keepPlayingKey] = value }
    }

    private val checkUpdatesAtLaunchKey = booleanPreferencesKey("check_updates_at_launch")

    /** Automatic update check on launch (Settings toggle); manual checks always work. */
    suspend fun checkUpdatesAtLaunch(): Boolean =
        appContext.dataStore.data.first()[checkUpdatesAtLaunchKey] ?: true

    suspend fun setCheckUpdatesAtLaunch(value: Boolean) {
        appContext.dataStore.edit { it[checkUpdatesAtLaunchKey] = value }
    }

    private val themeModeKey = stringPreferencesKey("theme_mode")

    /** Theme choice (Settings > Appearance > Theme): System default or Dark. */
    val themeMode: kotlinx.coroutines.flow.Flow<com.velvet.app.ui.theme.ThemeMode> =
        appContext.dataStore.data.map { prefs ->
            val stored = prefs[themeModeKey] ?: "SYSTEM"
            // The Light option was removed: anyone who picked it moves to Dark.
            if (stored == "LIGHT") com.velvet.app.ui.theme.ThemeMode.DARK
            else runCatching {
                com.velvet.app.ui.theme.ThemeMode.valueOf(stored)
            }.getOrDefault(com.velvet.app.ui.theme.ThemeMode.SYSTEM)
        }

    suspend fun setThemeMode(mode: com.velvet.app.ui.theme.ThemeMode) {
        appContext.dataStore.edit { it[themeModeKey] = mode.name }
    }

    private val onboardedKey = booleanPreferencesKey("onboarding_done")

    /** First-launch boundary already seen? */
    suspend fun onboarded(): Boolean = appContext.dataStore.data.first()[onboardedKey] ?: false

    suspend fun setOnboarded() {
        appContext.dataStore.edit { it[onboardedKey] = true }
    }

    /** Saved audio quality preference (Settings). Defaults to AUTO. */
    suspend fun audioQuality(): AudioQuality =
        runCatching {
            AudioQuality.valueOf(appContext.dataStore.data.first()[audioQualityKey] ?: "AUTO")
        }.getOrDefault(AudioQuality.AUTO)

    suspend fun setAudioQuality(quality: AudioQuality) {
        val previous = audioQuality()
        appContext.dataStore.edit { it[audioQualityKey] = quality.name }
        // The disk stream cache is keyed per song, not per format: cached chunks of the
        // old quality would be spliced into streams of the new one (audible noise).
        if (previous != quality) com.velvet.app.playback.PlayerCacheHolder.evictAll()
    }

    // New key on purpose: the old key held top search results; this holds songs actually
    // clicked/played from search, which is what the overlay must show now.
    private val previousSongsKey = stringPreferencesKey("played_from_search_songs_json")

    /** Songs the user actually clicked/played from previous searches (compact search overlay). */
    suspend fun previousSongs(): List<SongItem> {
        val raw = appContext.dataStore.data.first()[previousSongsKey].orEmpty()
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).map { i ->
                val obj = array.getJSONObject(i)
                SongItem(
                    id = obj.optString("id"),
                    title = obj.optString("title"),
                    subtitle = obj.optString("subtitle"),
                    durationText = obj.optString("durationText").ifBlank { null },
                    thumbnailUrl = obj.optString("thumbnailUrl").ifBlank { null },
                    // A1: kind persisted when present; older saves classify from the subtitle fallback.
                    kind = runCatching { ItemKind.valueOf(obj.optString("kind")) }.getOrDefault(ItemKind.UNKNOWN),
                )
            }
        }.getOrDefault(emptyList())
    }

    suspend fun clearPreviousSongs() {
        appContext.dataStore.edit { it.remove(previousSongsKey) }
    }

    suspend fun savePreviousSongs(songs: List<SongItem>) {
        val array = JSONArray()
        songs.forEach { song ->
            array.put(
                JSONObject()
                    .put("id", song.id)
                    .put("title", song.title)
                    .put("subtitle", song.subtitle)
                    .put("durationText", song.durationText ?: "")
                    .put("thumbnailUrl", song.thumbnailUrl ?: "")
                    .put("kind", song.classifiedKind.name)
            )
        }
        appContext.dataStore.edit { it[previousSongsKey] = array.toString() }
    }

    // ---- Player queue persistence (A3) ----
    // The queue itself lives in the media session's timeline; this on-disk copy is only
    // read when the process died and a fresh service starts with an empty player.

    /** Queue snapshot: songs in order, current index, playback position and source label. */
    data class SavedQueue(
        val songs: List<SongItem>,
        val index: Int,
        val positionMs: Long,
        val label: String? = null,
    )

    private val queueKey = stringPreferencesKey("player_queue_json")

    suspend fun savedQueue(): SavedQueue? {
        val raw = appContext.dataStore.data.first()[queueKey].orEmpty()
        if (raw.isBlank()) return null
        return runCatching {
            val root = JSONObject(raw)
            val array = root.optJSONArray("songs") ?: return@runCatching null
            val songs = (0 until array.length()).mapNotNull { i ->
                val obj = array.optJSONObject(i) ?: return@mapNotNull null
                val id = obj.optString("id")
                if (id.isBlank()) return@mapNotNull null
                SongItem(
                    id = id,
                    title = obj.optString("title"),
                    subtitle = obj.optString("subtitle"),
                    durationText = obj.optString("durationText").ifBlank { null },
                    thumbnailUrl = obj.optString("thumbnailUrl").ifBlank { null },
                    durationMs = obj.optLong("durationMs").takeIf { it > 0 },
                    kind = runCatching { ItemKind.valueOf(obj.optString("kind")) }
                        .getOrDefault(ItemKind.UNKNOWN),
                )
            }
            SavedQueue(
                songs = songs,
                index = root.optInt("index", 0),
                positionMs = root.optLong("positionMs", 0L),
                label = root.optString("label").ifBlank { null },
            ).takeIf { it.songs.isNotEmpty() }
        }.getOrNull()
    }

    suspend fun saveQueue(
        songs: List<SongItem>,
        index: Int,
        positionMs: Long,
        label: String? = null,
    ) {
        if (songs.isEmpty()) {
            clearSavedQueue()
            return
        }
        val array = JSONArray()
        songs.forEach { song ->
            array.put(
                JSONObject()
                    .put("id", song.id)
                    .put("title", song.title)
                    .put("subtitle", song.subtitle)
                    .put("durationText", song.durationText ?: "")
                    .put("thumbnailUrl", song.thumbnailUrl ?: "")
                    .put("durationMs", song.durationMs ?: -1L)
                    .put("kind", song.classifiedKind.name)
            )
        }
        val root = JSONObject()
            .put("index", index)
            .put("positionMs", positionMs)
            .put("label", label ?: "")
            .put("songs", array)
        appContext.dataStore.edit { it[queueKey] = root.toString() }
    }

    suspend fun clearSavedQueue() {
        appContext.dataStore.edit { it.remove(queueKey) }
    }

    // ---- In-app updater (GitHub Releases) ----

    private val lastUpdateCheckKey = longPreferencesKey("last_update_check_ms")
    private val dismissedUpdateVersionKey = stringPreferencesKey("dismissed_update_version")
    private val lastSeenVersionKey = stringPreferencesKey("last_seen_version")

    /** Version whose "What's new" was already shown (null on a fresh install). */
    suspend fun lastSeenVersion(): String? =
        appContext.dataStore.data.first()[lastSeenVersionKey]

    suspend fun setLastSeenVersion(version: String) {
        appContext.dataStore.edit { it[lastSeenVersionKey] = version }
    }

    /** Minimum gap between automatic release checks (6 hours). */
    private val updateCheckIntervalMs = 6 * 60 * 60 * 1000L

    /** True when the automatic check is due (first run or the interval elapsed). */
    suspend fun shouldCheckForUpdates(): Boolean {
        val last = appContext.dataStore.data.first()[lastUpdateCheckKey] ?: 0L
        return last <= 0L || System.currentTimeMillis() - last >= updateCheckIntervalMs
    }

    suspend fun markUpdateChecked() {
        appContext.dataStore.edit { it[lastUpdateCheckKey] = System.currentTimeMillis() }
    }

    /** Release the user chose "Not now" on - not re-prompted until a newer one ships. */
    suspend fun dismissedUpdateVersion(): String? =
        appContext.dataStore.data.first()[dismissedUpdateVersionKey]

    suspend fun setDismissedUpdateVersion(version: String) {
        appContext.dataStore.edit { it[dismissedUpdateVersionKey] = version }
    }

    // ---- Preference mirror (allow-list only) ----
    // Only user-facing preferences are mirrored into Android/media. Anything
    // install-specific (notification permission bookkeeping, update check
    // timestamps) stays private on purpose.

    private fun mirroredStringKeys() = listOf(
        audioQualityKey, recentSearchesKey, previousSongsKey, queueKey,
    )

    private fun mirroredBooleanKeys() = listOf(
        keepPlayingKey, checkUpdatesAtLaunchKey, onboardedKey,
    )

    /** JSON object with the allow-listed preference values, for the mirror file. */
    suspend fun exportUserPreferences(): String {
        val prefs = appContext.dataStore.data.first()
        val root = JSONObject()
        mirroredStringKeys().forEach { key -> prefs[key]?.let { root.put(key.name, it) } }
        mirroredBooleanKeys().forEach { key -> prefs[key]?.let { root.put(key.name, it) } }
        return root.toString()
    }

    /**
     * Import a mirrored preferences file. Treated as untrusted input: unknown
     * keys are ignored, values are size-capped and typed values are validated.
     */
    suspend fun importUserPreferences(raw: String) {
        if (raw.isBlank() || raw.length > MAX_MIRRORED_PREFS_CHARS) return
        val root = runCatching { JSONObject(raw) }.getOrNull() ?: return
        appContext.dataStore.edit { prefs ->
            mirroredStringKeys().forEach { key ->
                val value = (root.opt(key.name) as? String)
                    ?.takeIf { it.length <= MAX_MIRRORED_VALUE_CHARS }
                    ?: return@forEach
                if (key == audioQualityKey &&
                    runCatching { AudioQuality.valueOf(value) }.isFailure
                ) return@forEach
                prefs[key] = value
            }
            mirroredBooleanKeys().forEach { key ->
                if (root.has(key.name)) prefs[key] = root.optBoolean(key.name)
            }
        }
    }

    /**
     * After a reinstall, bring back preferences only when this install has no
     * profile yet - never overwrite a profile that already exists.
     */
    /**
     * Apply preferences staged by a backup restore. Runs before the onboarding
     * boundary is read so a returning user skips onboarding.
     */
    suspend fun applyPendingRestorePreferences() {
        if (!PendingRestore.hasPreferences(appContext)) return
        val file = File(appContext.filesDir, PendingRestore.PREFS_NAME)
        val raw = runCatching { file.readText() }.getOrNull()
        if (raw != null) importUserPreferences(raw)
        file.delete()
    }
}
