package com.velvet.app.playback

import android.graphics.Bitmap
import android.net.Uri
import androidx.media3.common.util.BitmapLoader
import com.google.common.util.concurrent.AsyncFunction
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors

/**
 * Bitmap loader for the media session (notification / lock-screen artwork).
 * The parser keeps the smallest thumbnail of a row, so PlayerConnection rewrites the
 * artwork uri to the sharp variant (see highResArtworkUrl) before handing it to Media3.
 * i.ytimg maxresdefault does not exist for every video though: on load failure retry the
 * always-present hqdefault instead of showing no artwork at all. googleusercontent
 * resized urls always exist, so those simply pass through.
 */
class ArtworkBitmapLoader(private val delegate: BitmapLoader) : BitmapLoader {

    override fun supportsMimeType(mimeType: String): Boolean = delegate.supportsMimeType(mimeType)

    override fun decodeBitmap(data: ByteArray): ListenableFuture<Bitmap> =
        delegate.decodeBitmap(data)

    override fun loadBitmap(uri: Uri): ListenableFuture<Bitmap> {
        val fallback = fallbackUri(uri) ?: return delegate.loadBitmap(uri)
        return Futures.catchingAsync(
            delegate.loadBitmap(uri),
            Exception::class.java,
            object : AsyncFunction<Exception, Bitmap> {
                override fun apply(input: Exception): ListenableFuture<Bitmap> =
                    delegate.loadBitmap(fallback)
            },
            MoreExecutors.directExecutor(),
        )
    }

    /** Known-good lower-resolution variant of [uri], or null when there is nothing to fall back to. */
    private fun fallbackUri(uri: Uri): Uri? {
        val url = uri.toString()
        if (!url.contains("i.ytimg.com/vi/") || !url.contains("maxresdefault")) return null
        return Uri.parse(url.replace("maxresdefault", "hqdefault"))
    }
}
