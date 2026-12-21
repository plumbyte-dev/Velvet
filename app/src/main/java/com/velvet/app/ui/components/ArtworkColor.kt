package com.velvet.app.ui.components

import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.core.graphics.drawable.toBitmap
import coil.ImageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Load artwork and return its darkened average color (for gradient backgrounds).
 * Used by the full player background and the Library header band.
 * Returns null while loading or on failure (callers fall back to theme colors).
 */
@Composable
fun rememberDominantColor(url: String?): Color? {
    val context = LocalContext.current
    var color by remember(url) { mutableStateOf<Color?>(null) }
    LaunchedEffect(url) {
        color = if (url.isNullOrBlank()) {
            null
        } else {
            withContext(Dispatchers.IO) {
                runCatching {
                    val loader = ImageLoader.Builder(context).build()
                    val request = ImageRequest.Builder(context)
                        .data(url).size(64).allowHardware(false).build()
                    val result = loader.execute(request)
                    if (result is SuccessResult) {
                        averageColor(result.drawable.toBitmap(24, 24))
                    } else {
                        null
                    }
                }.getOrNull()
            }
        }
    }
    return color
}

private fun averageColor(bitmap: Bitmap): Color {
    val small = Bitmap.createScaledBitmap(bitmap, 24, 24, true)
    val pixels = IntArray(24 * 24)
    small.getPixels(pixels, 0, 24, 0, 0, 24, 24)
    var r = 0L; var g = 0L; var b = 0L; var count = 0L
    for (pixel in pixels) {
        if (AndroidColor.alpha(pixel) == 0) continue
        r += AndroidColor.red(pixel); g += AndroidColor.green(pixel); b += AndroidColor.blue(pixel)
        count++
    }
    if (count == 0L) return Color.Black
    // Darken a little so white text on top stays readable.
    val factor = 0.55f
    return Color(
        red = (r / count * factor) / 255f,
        green = (g / count * factor) / 255f,
        blue = (b / count * factor) / 255f,
        alpha = 1f,
    )
}
