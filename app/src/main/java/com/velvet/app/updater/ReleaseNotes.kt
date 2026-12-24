package com.velvet.app.updater

/** One shipped version's highlights, shown after updating and in Settings. */
data class ReleaseNote(
    val version: String,
    val title: String,
    val items: List<String>,
)

/**
 * Bundled, offline release notes - one entry per shipped version, newest first.
 * Keep it in sync with the versionName in app/build.gradle.kts: after an update
 * the app shows the entry matching its own version once (see VelvetApp).
 */
object ReleaseNotes {

    val entries: List<ReleaseNote> = listOf(
        ReleaseNote(
            version = "1.9.4",
            title = "Updates install in the app, playlists share by link",
            items = listOf(
                "Playlists now have Share playlist link: copy the link and paste it in Import " +
                    "playlist on another phone. Every song and artist comes across.",
                "App updates now install inside Velvet with the system installer. Your downloaded " +
                    "music and favourite tracks stay after an update.",
                "Fixed songs on an artist page sometimes not playing until the app was restarted.",
                "Fixed lock screen controls losing the music when you change song.",
            ),
        ),
        ReleaseNote(
            version = "1.9.3",
            title = "Your song stays your song",
            items = listOf(
                "Autoplay no longer plays the same song by another singer. After a song, " +
                    "you hear more from the same artist first, then related artists.",
                "Covers, karaoke, sped-up and slowed versions no longer enter autoplay or your " +
                    "For you mix.",
                "Security: other apps can no longer control playback, and the updater " +
                    "downloads only from the Velvet GitHub release page over HTTPS.",
            ),
        ),
        ReleaseNote(
            version = "1.9.2",
            title = "Music plays again, no video, Home is now Velvet",
            items = listOf(
                "Fixed songs failing to play and jumping to the next song: the app now checks " +
                    "a stream works before playing it, and falls back to another stream or source when it does not.",
                "Removed the Video button from Now Playing.",
                "The Home tab is now called Velvet.",
            ),
        ),
        ReleaseNote(
            version = "1.9.0",
            title = "Meet the artist, hear the real studio track",
            items = listOf(
                "New About the artist card: scroll down on Now Playing to see the artist photo, " +
                    "monthly listeners, bio and a View artist button.",
                "Playlist import now picks the studio recording instead of live or other versions " +
                    "(for example Iris by Goo Goo Dolls).",
                "Audio quality always uses the best stream available; switching from Low back to " +
                    "Automatic no longer keeps the lower quality.",
            ),
        ),
        ReleaseNote(
            version = "1.8.1",
            title = "Songs play to the end, imports keep every track",
            items = listOf(
                "Fixed songs stopping at the buffered grey line part-way through. " +
                    "Songs now stream and seek to the end.",
                "Playlist import no longer returns a song with the same title by the wrong artist.",
                "Playlist import keeps every track, even when two songs share the same title, " +
                    "and reads all credited artists from Spotify.",
            ),
        ),
        ReleaseNote(
            version = "1.8.0",
            title = "Smoother updates and playlist import",
            items = listOf(
                "In-app updater: download size and percent, resumes stopped downloads, " +
                    "and reuses an APK already downloaded.",
                "Settings shows when an update check is running.",
                "Playlist import matches the real studio track and artist instead of " +
                    "slowed, sped-up or cover versions.",
                "Autoplay keeps going at the end of a queue and stays in the same genre " +
                    "when you play from a genre or mood page.",
                "The queue number on Now Playing is gone.",
                "The Light theme option is removed from Settings; System default and Dark remain.",
            ),
        ),
        ReleaseNote(
            version = "1.7.0",
            title = "A fresh look",
            items = listOf(
                "New Home layout: Your mix hero card, round shortcuts, ranked For you list, " +
                    "resume cards and playlist cards.",
                "New Now Playing layout: title and actions on one row, left-aligned text, " +
                    "purple play button and lyrics pill.",
                "Purple accents across the app, with light and dark surfaces.",
                "Theme setting in Settings > Appearance: System default, Light or Dark.",
            ),
        ),
        ReleaseNote(
            version = "1.6.0",
            title = "Keep your library",
            items = listOf(
                "Backup and restore: choose a folder once and your likes, playlists, " +
                    "history and settings come back after reinstalling.",
                "Downloaded music is kept in the same folder and plays offline.",
                "Backup and restore now live together in one place in Settings.",
                "Small polish across the downloads list and restore flow.",
            ),
        ),
        ReleaseNote(
            version = "1.5.0",
            title = "Denser Home, mix pages, saved albums",
            items = listOf(
                "Home redesigned: shortcut pager, For you grid, compact shelves, mood chips.",
                "Your mix and Discover open as full pages.",
                "Saved albums in Library and a grouped Settings screen.",
                "Recommendations now learn from listening sessions, not just play counts.",
            ),
        ),
    )

    fun forVersion(version: String): ReleaseNote? =
        entries.firstOrNull { it.version == version }
}
