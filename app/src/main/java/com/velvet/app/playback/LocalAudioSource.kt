package com.velvet.app.playback

import android.net.Uri
import java.io.File

/**
 * A downloaded copy of a song that ExoPlayer can read:
 * - [FileSource] is the legacy private-storage file (works, but does not
 *   survive an uninstall);
 * - [UriSource] is a SAF document in the user's backup folder (survives).
 */
sealed interface LocalAudioSource {
    val uri: Uri

    data class FileSource(val file: File) : LocalAudioSource {
        override val uri: Uri get() = Uri.fromFile(file)
    }

    data class UriSource(override val uri: Uri) : LocalAudioSource
}
