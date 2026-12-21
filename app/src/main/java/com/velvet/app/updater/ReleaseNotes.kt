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
