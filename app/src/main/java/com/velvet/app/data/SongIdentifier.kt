package com.velvet.app.data

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.TimeZone
import java.util.UUID
import kotlin.coroutines.coroutineContext

/**
 * "What's playing?" - records a 12 second window from the mic (the window Shazam's
 * own clients send), builds the Shazam audio signature locally
 * ([ShazamFingerprint]) and asks Shazam's public discovery endpoint, the same
 * reverse-engineered route open-source clients like ShazamIO and SongRec use.
 * No API key or account needed.
 */
class SongIdentifier(private val context: Context) {

    data class Match(
        val title: String,
        val artist: String,
        val artworkUrl: String?,
    )

    sealed interface Result {
        data class Found(val match: Match) : Result
        data object NoMatch : Result
        data object Error : Result
    }

    companion object {
        /** Shazam's client window; 15 s or more returns no matches at all. */
        const val WINDOW_SECONDS = 12
    }

    /** Record [seconds] of audio and identify it. */
    suspend fun identify(seconds: Int = WINDOW_SECONDS): Result {
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return Result.Error
        }
        return withContext(Dispatchers.IO) {
            val pcm = record(seconds) ?: return@withContext Result.Error
            val samples = ShortArray(pcm.size / 2) { i ->
                ((pcm[i * 2].toInt() and 0xFF) or (pcm[i * 2 + 1].toInt() shl 8)).toShort()
            }
            val uri = runCatching { ShazamFingerprint.toDataUri(samples) }.getOrNull()
                ?: return@withContext Result.Error
            try {
                recognize(uri, samples.size)
            } catch (e: Exception) {
                Result.Error
            }
        }
    }

    /** 16 kHz mono PCM16 capture; stops early when the coroutine is cancelled. */
    private suspend fun record(seconds: Int): ByteArray? {
        val sampleRate = ShazamFingerprint.SAMPLE_RATE
        val minBuffer = AudioRecord.getMinBufferSize(
            sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
        )
        if (minBuffer <= 0) return null
        val recorder = AudioRecord(
            MediaRecorder.AudioSource.MIC, sampleRate,
            AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
            maxOf(minBuffer, sampleRate),
        )
        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            return null
        }
        val target = sampleRate * 2 * seconds
        val out = ByteArray(target)
        var filled = 0
        try {
            recorder.startRecording()
            while (filled < target) {
                coroutineContext.ensureActive()
                val read = recorder.read(out, filled, minOf(4096, target - filled))
                if (read > 0) filled += read
            }
        } finally {
            runCatching { recorder.stop() }
            recorder.release()
        }
        return out
    }

    /** POST the signature as Shazam's discovery v5 request and parse the matched track. */
    private fun recognize(signatureUri: String, sampleCount: Int): Result {
        val uuid1 = UUID.randomUUID().toString().uppercase()
        val uuid2 = UUID.randomUUID().toString().uppercase()
        val url = "https://amp.shazam.com/discovery/v5/en-US/GB/iphone/-/tag/$uuid1/$uuid2" +
            "?sync=true&webv3=true&sampling=true&connected=&shazamapiversion=v3" +
            "&sharehub=true&hubv5minorversion=v5.1&hidelb=true&video=v3"
        val body = JSONObject()
            .put("timezone", TimeZone.getDefault().id)
            .put(
                "signature",
                JSONObject()
                    .put("uri", signatureUri)
                    .put("samplems", sampleCount * 1000L / ShazamFingerprint.SAMPLE_RATE),
            )
            .put("timestamp", System.currentTimeMillis())
            .put("context", JSONObject())
            .put("geolocation", JSONObject())
            .toString()

        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15_000
            readTimeout = 20_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("X-Shazam-Platform", "IPHONE")
            setRequestProperty("X-Shazam-AppVersion", "14.1.0")
            setRequestProperty("Accept", "*/*")
            setRequestProperty("Accept-Language", "en-US")
            setRequestProperty(
                "User-Agent",
                "Shazam/14.1.0 (iPhone; iOS 17.5.1; Scale/3.00)",
            )
        }
        try {
            conn.outputStream.use { it.write(body.toByteArray()) }
            val text = if (conn.responseCode in 200..299) {
                conn.inputStream.bufferedReader().readText()
            } else {
                return Result.NoMatch
            }
            val root = JSONObject(text)
            val track = root.optJSONObject("track") ?: return Result.NoMatch
            val title = track.optString("title")
            val artist = track.optString("subtitle")
            if (title.isBlank() || artist.isBlank()) return Result.NoMatch
            val artwork = track.optJSONObject("images")
                ?.optString("coverarthq")?.ifBlank { null }
                ?: track.optJSONObject("images")?.optString("coverart")?.ifBlank { null }
            return Result.Found(Match(title = title, artist = artist, artworkUrl = artwork))
        } finally {
            conn.disconnect()
        }
    }
}
