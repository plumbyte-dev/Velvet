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
            version = "1.9.1",
            title = "Cleaner look, live history, no video tab",
            items = listOf(
                "Removed the Video button from Now Playing.",
                "Listening history now updates on Velvet straight away: a song you play " +
                    "appears in Jump back in while it is still playing.",
                "The Home tab is now called Velvet.",
                "New calmer design: neutral ink surfaces, one violet accent, simpler cards and type.",
            ),
        ),
        ReleaseNote(
            version = "1.9.0",
            title = "Watch the video, meet the artist, hear the real studio track",
            items = listOf(
                "New Video pill on Now Playing: watch the song's video while it plays. " +
                    "The play button and seek bar control the video; leaving video continues the music from the same spot.",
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
