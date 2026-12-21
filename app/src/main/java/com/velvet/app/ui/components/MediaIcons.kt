package com.velvet.app.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * Clean, consistent media transport icons (24dp filled vectors, drawn for Velvet because
 * Pause and SkipNext/SkipPrevious are not in material-icons-core).
 * Play uses the standard material PlayArrow icon at call sites.
 */
private fun filledMediaIcon(name: String, draw: PathBuilder.() -> Unit): ImageVector =
    ImageVector.Builder(
        name = name,
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(fill = SolidColor(Color.Black)) { draw() }
    }.build()

/** Two vertical bars. */
val PauseIcon: ImageVector = filledMediaIcon("Pause") {
    moveTo(6f, 4f)
    horizontalLineTo(10f)
    verticalLineTo(20f)
    horizontalLineTo(6f)
    close()
    moveTo(14f, 4f)
    horizontalLineTo(18f)
    verticalLineTo(20f)
    horizontalLineTo(14f)
    close()
}

/** Right-pointing triangle plus a vertical bar. */
val SkipNextIcon: ImageVector = filledMediaIcon("SkipNext") {
    moveTo(6f, 18f)
    lineTo(14f, 12f)
    lineTo(6f, 6f)
    close()
    moveTo(16f, 6f)
    horizontalLineTo(18f)
    verticalLineTo(18f)
    horizontalLineTo(16f)
    close()
}

/** Filled icon from a standard 24dp material-style path (shuffle/repeat). */
private fun filledPathIcon(name: String, pathData: String): ImageVector =
    ImageVector.Builder(
        name = name,
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        addPath(
            pathData = PathParser().parsePathString(pathData).toNodes(),
            fill = SolidColor(Color.Black),
        )
    }.build()

/** Down arrow into a tray (download action). */
val DownloadIcon: ImageVector = filledMediaIcon("Download") {
    moveTo(11f, 3f)
    horizontalLineTo(13f)
    verticalLineTo(11f)
    horizontalLineTo(11f)
    close()
    moveTo(7f, 8.6f)
    lineTo(12f, 14f)
    lineTo(17f, 8.6f)
    lineTo(15.7f, 7.3f)
    lineTo(12f, 10.8f)
    lineTo(8.3f, 7.3f)
    close()
    moveTo(5f, 19f)
    horizontalLineTo(19f)
    verticalLineTo(21f)
    horizontalLineTo(5f)
    close()
}

/** Microphone (identify music): capsule + stand, stand stroked. */
val MicIcon: ImageVector = ImageVector.Builder(
    name = "Mic",
    defaultWidth = 24.dp,
    defaultHeight = 24.dp,
    viewportWidth = 24f,
    viewportHeight = 24f,
).apply {
    path(fill = SolidColor(Color.Black)) {
        moveTo(12f, 2f)
        curveTo(10.3f, 2f, 9f, 3.3f, 9f, 5f)
        verticalLineTo(11f)
        curveTo(9f, 12.7f, 10.3f, 14f, 12f, 14f)
        curveTo(13.7f, 14f, 15f, 12.7f, 15f, 11f)
        verticalLineTo(5f)
        curveTo(15f, 3.3f, 13.7f, 2f, 12f, 2f)
        close()
    }
    path(
        stroke = SolidColor(Color.Black),
        strokeLineWidth = 2f,
        strokeLineCap = androidx.compose.ui.graphics.StrokeCap.Round,
    ) {
        moveTo(6f, 11f)
        curveTo(6f, 14.3f, 8.7f, 17f, 12f, 17f)
        curveTo(15.3f, 17f, 18f, 14.3f, 18f, 11f)
        moveTo(12f, 17f)
        verticalLineTo(21f)
    }
}.build()

/** Clean filled shuffle: two crossing arrows. */
val ShuffleIcon: ImageVector = filledPathIcon(
    "Shuffle",
    "M10.59 9.17L5.41 4 4 5.41l5.17 5.17 1.42-1.41z" +
            "M14.5 4l2.04 2.04L4 18.59 5.41 20 17.96 7.46 20 9.5V4h-5.5zm" +
            ".33 9.41l-1.41 1.41 3.13 3.13L14.5 20H20v-5.5l-2.04 2.04-3.13-3.13z",
)

/** Clean filled repeat: loop arrows. */
val RepeatIcon: ImageVector = filledPathIcon(
    "Repeat",
    "M7 7h10v3l4-4-4-4v3H5v6h2V7zm10 10H7v-3l-4 4 4 4v-3h12v-6h-2v4z",
)

/**
 * Queue icon: a play triangle followed by three upcoming-track lines (last one shorter).
 * Drawn as filled geometric shapes to match the other media icons.
 */
val QueueIcon: ImageVector = filledMediaIcon("Queue") {
    // Play triangle at left, vertically centered.
    moveTo(3f, 8f)
    lineTo(3f, 16f)
    lineTo(8f, 12f)
    close()
    // Upcoming lines.
    moveTo(10f, 5f)
    lineTo(21f, 5f)
    lineTo(21f, 7f)
    lineTo(10f, 7f)
    close()
    moveTo(10f, 11f)
    lineTo(21f, 11f)
    lineTo(21f, 13f)
    lineTo(10f, 13f)
    close()
    moveTo(10f, 17f)
    lineTo(18f, 17f)
    lineTo(18f, 19f)
    lineTo(10f, 19f)
    close()
}

/** Video icon: a rounded screen with a play triangle (the Now Playing "Video" pill). */
val VideoIcon: ImageVector = filledPathIcon(
    "Video",
    "M21 3H3c-1.1 0-2 .9-2 2v14c0 1.1.9 2 2 2h18c1.1 0 2-.9 2-2V5c0-1.1-.9-2-2-2zm0 16H3V5h18v14z" +
        "M10 8l6 4-6 4V8z",
)

/**
 * Lyrics icon: a speech bubble (stroked) with two lines of words inside.
 * Matches the white "Lyrics" pill it sits in on the artwork corner.
 */
val LyricsIcon: ImageVector = ImageVector.Builder(
    name = "Lyrics",
    defaultWidth = 24.dp,
    defaultHeight = 24.dp,
    viewportWidth = 24f,
    viewportHeight = 24f,
).apply {
    path(
        stroke = SolidColor(Color.Black),
        strokeLineWidth = 2f,
        strokeLineCap = androidx.compose.ui.graphics.StrokeCap.Round,
        strokeLineJoin = androidx.compose.ui.graphics.StrokeJoin.Round,
    ) {
        moveTo(4f, 5f)
        horizontalLineTo(20f)
        verticalLineTo(17f)
        horizontalLineTo(12f)
        lineTo(8f, 21f)
        verticalLineTo(17f)
        horizontalLineTo(4f)
        close()
    }
    path(fill = SolidColor(Color.Black)) {
        moveTo(8f, 9f)
        horizontalLineTo(16f)
        verticalLineTo(10.5f)
        horizontalLineTo(8f)
        close()
        moveTo(8f, 12.5f)
        horizontalLineTo(13f)
        verticalLineTo(14f)
        horizontalLineTo(8f)
        close()
    }
}.build()

private fun PathBuilder.roundedRect(x: Float, y: Float, w: Float, h: Float, r: Float) {
    moveTo(x + r, y)
    lineTo(x + w - r, y)
    curveTo(x + w, y, x + w, y, x + w, y + r)
    lineTo(x + w, y + h - r)
    curveTo(x + w, y + h, x + w, y + h, x + w - r, y + h)
    lineTo(x + r, y + h)
    curveTo(x, y + h, x, y + h, x, y + h - r)
    lineTo(x, y + r)
    curveTo(x, y, x, y, x + r, y)
    close()
}

/**
 * Library icon: records in a shelf with a disc peeking out at the top right.
 * Ties to the Velvet vinyl-disc player identity and reads as a music collection at a glance.
 */
val LibraryIcon: ImageVector = filledMediaIcon("Library") {
    // Disc peeking out at the top right (circle via four cubic curves).
    val cx = 17f;
    val cy = 6f;
    val rad = 3.5f;
    val k = rad * 0.5523f
    moveTo(cx + rad, cy)
    curveTo(cx + rad, cy + k, cx + k, cy + rad, cx, cy + rad)
    curveTo(cx - k, cy + rad, cx - rad, cy + k, cx - rad, cy)
    curveTo(cx - rad, cy - k, cx - k, cy - rad, cx, cy - rad)
    curveTo(cx + k, cy - rad, cx + rad, cy - k, cx + rad, cy)
    close()
    // Shelf bars (records/books) of varying heights.
    roundedRect(3.5f, 9f, 4f, 11f, 1.2f)
    roundedRect(9.5f, 6f, 4f, 14f, 1.2f)
    roundedRect(15.5f, 11f, 4f, 9f, 1.2f)
}

/** Left-pointing triangle plus a vertical bar. */
/** Music note (empty-collage placeholder, A2) — standard material path, drawn locally. */
val MusicNoteIcon: ImageVector = filledPathIcon(
    "MusicNote",
    "M12 3v10.55c-.59-.34-1.27-.55-2-.55-2.21 0-4 1.79-4 4s1.79 4 4 4 4-1.79 4-4V7h4V3h-6z"
)

/** Drag handle dots (playlist reorder rows, A2) — standard material path, drawn locally. */
val DragHandleIcon: ImageVector = filledPathIcon(
    "DragHandle",
    "M6 9c1.1 0 2-.9 2-2s-.9-2-2-2-2 .9-2 2 .9 2 2 2zm6 0c1.1 0 2-.9 2-2s-.9-2-2-2-2 .9-2 2 .9 2 2 2zm6 0c1.1 0 2-.9 2-2s-.9-2-2-2-2 .9-2 2 .9 2 2 2z" +
            "M6 15c1.1 0 2-.9 2-2s-.9-2-2-2-2 .9-2 2 .9 2 2 2zm6 0c1.1 0 2-.9 2-2s-.9-2-2-2-2 .9-2 2 .9 2 2 2zm6 0c1.1 0 2-.9 2-2s-.9-2-2-2-2 .9-2 2 .9 2 2 2z" +
            "M6 21c1.1 0 2-.9 2-2s-.9-2-2-2-2 .9-2 2 .9 2 2 2zm6 0c1.1 0 2-.9 2-2s-.9-2-2-2-2 .9-2 2 .9 2 2 2zm6 0c1.1 0 2-.9 2-2s-.9-2-2-2-2 .9-2 2 .9 2 2 2z"
)

val SkipPreviousIcon: ImageVector = filledMediaIcon("SkipPrevious") {
    moveTo(6f, 6f)
    horizontalLineTo(8f)
    verticalLineTo(18f)
    horizontalLineTo(6f)
    close()
    moveTo(18f, 18f)
    lineTo(10f, 12f)
    lineTo(18f, 6f)
    close()
}
