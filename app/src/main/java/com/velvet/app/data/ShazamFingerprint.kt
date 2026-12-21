package com.velvet.app.data

import java.io.ByteArrayOutputStream
import java.util.zip.CRC32
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.sin

/**
 * Shazam audio signature generator, ported from the open-source shazamio-core
 * (Rust, MIT; itself following SongRec). The heavy lifting is Shazam's servers -
 * the client only has to build the same signature the official apps send.
 *
 * Pipeline: 16 kHz mono PCM -> Hann-windowed 2048-sample frames every 128 samples
 * -> power spectrum -> local maxima across frequency/time neighbourhoods inside
 * four frequency bands -> peaks packed into the Shazam signature binary format
 * (data URI, see [toDataUri]).
 */
object ShazamFingerprint {
    const val SAMPLE_RATE = 16_000

    private const val FRAME_LENGTH = 2048
    private const val HOP_LENGTH = 128
    private const val BIN_COUNT = FRAME_LENGTH / 2 + 1

    /** Frames kept by ring index; every lag below stays under it. */
    private const val HISTORY_LENGTH = 256

    /** A frame is judged this many hops after it was computed. */
    private const val PEAK_LAG = 45
    private const val REFERENCE_LAG = 48

    private val FREQUENCY_NEIGHBOUR_DISTANCES = intArrayOf(2, 3, 6, 9)
    private val TIME_NEIGHBOUR_DISTANCES = intArrayOf(4, 7, 14, 21, 28, 35, 42)
    private val SPREAD_BACK_LAGS = intArrayOf(1, 3, 6)

    private const val FIRST_PEAK_BIN = 10
    private const val LAST_PEAK_BIN = 1014
    private const val MIN_PEAK_POWER = 1.0f / 64.0f

    // refined_bin counts 1/64 of a bin; one bin is 8000/1024 Hz.
    private const val REFINED_BIN_HZ_NUMERATOR = 125
    private const val REFINED_BIN_HZ_DENOMINATOR = 1024

    private const val HEADER_MAGIC = 0xcafe2580L
    private const val HEADER_SECOND_MAGIC = 0x94119c00L
    private const val HEADER_FIXED_VALUE = 0x007c0000L
    private const val BODY_MAGIC = 0x40000000L
    private const val BAND_MARKER_BASE = 0x60030040L
    private const val SAMPLE_RATE_ID = 3 // 16 kHz
    private const val FRAME_ESCAPE = 0xff

    private const val DATA_URI_PREFIX = "data:audio/vnd.shazam.sig;base64,"

    private class Peak(val frame: Int, val magnitude: Int, val refinedBin: Int)

    /** The signature for [samples] (16 kHz mono PCM16), without the data-URI prefix. */
    fun signature(samples: ShortArray): ByteArray {
        val peaksByBand = Array(4) { ArrayList<Peak>() }
        val window = FloatArray(FRAME_LENGTH) { i ->
            val position = (i + 1).toDouble()
            sin(PI * position / (FRAME_LENGTH + 1)).let { it * it }.toFloat()
        }
        val fft = Fft(FRAME_LENGTH)
        val frameSamples = ShortArray(FRAME_LENGTH)
        val historyPower = Array(HISTORY_LENGTH) { FloatArray(BIN_COUNT) }
        val historySpread = Array(HISTORY_LENGTH) { FloatArray(BIN_COUNT) }
        var count = 0

        val hops = samples.size / HOP_LENGTH
        val re = FloatArray(FRAME_LENGTH)
        val im = FloatArray(FRAME_LENGTH)
        for (hopIndex in 0 until hops) {
            // Slide the frame buffer by one hop (starts zero-padded, like the reference).
            frameSamples.copyInto(frameSamples, 0, HOP_LENGTH, FRAME_LENGTH)
            samples.copyInto(frameSamples, FRAME_LENGTH - HOP_LENGTH, hopIndex * HOP_LENGTH, hopIndex * HOP_LENGTH + HOP_LENGTH)

            for (i in 0 until FRAME_LENGTH) {
                re[i] = frameSamples[i] * window[i]
                im[i] = 0f
            }
            fft.forward(re, im)

            val power = FloatArray(BIN_COUNT) { bin ->
                max((re[bin] * re[bin] + im[bin] * im[bin]) / 131072.0f, 1e-10f)
            }
            val spread = power.copyOf()
            for (bin in 0 until BIN_COUNT - 2) {
                spread[bin] = max(power[bin], max(power[bin + 1], power[bin + 2]))
            }

            count++
            for (lag in SPREAD_BACK_LAGS) {
                val slot = slot(count, lag)
                val earlier = historySpread[slot]
                for (bin in 0 until BIN_COUNT) earlier[bin] = max(earlier[bin], spread[bin])
            }
            val current = slot(count, 0)
            historyPower[current] = power
            historySpread[current] = spread

            if (count > PEAK_LAG) pickPeaks(count, historyPower, historySpread, peaksByBand)
        }
        return encode(samples.size, peaksByBand)
    }

    /** Full Shazam data URI (`data:audio/vnd.shazam.sig;base64,...`). */
    fun toDataUri(samples: ShortArray): String =
        DATA_URI_PREFIX + android.util.Base64.encodeToString(signature(samples), android.util.Base64.NO_WRAP)

    private fun slot(count: Int, lag: Int): Int = (count + HISTORY_LENGTH - 1 - lag) % HISTORY_LENGTH

    private fun pickPeaks(
        count: Int,
        historyPower: Array<FloatArray>,
        historySpread: Array<FloatArray>,
        peaksByBand: Array<ArrayList<Peak>>,
    ) {
        val frameIndex = count - 1 - PEAK_LAG
        val candidate = historyPower[slot(count, PEAK_LAG)]
        val reference = historySpread[slot(count, REFERENCE_LAG)]
        val timeNeighbours = TIME_NEIGHBOUR_DISTANCES.flatMap { distance ->
            listOf(
                historySpread[slot(count, REFERENCE_LAG - distance)],
                historySpread[slot(count, REFERENCE_LAG + distance)],
            )
        }

        for (bin in FIRST_PEAK_BIN..LAST_PEAK_BIN) {
            val power = candidate[bin]
            val below = bin - 1
            if (power < MIN_PEAK_POWER || power < reference[below]) continue
            val beatsFrequency = FREQUENCY_NEIGHBOUR_DISTANCES.all { distance ->
                power > reference[below - distance] && power > reference[below + distance]
            }
            if (!beatsFrequency) continue
            if (!timeNeighbours.all { power > it[below] }) continue

            val magnitude = logMagnitude(power)
            val refinedBin = refineBin(
                bin,
                logMagnitude(candidate[bin - 1]),
                magnitude,
                logMagnitude(candidate[bin + 1]),
            )
            val frequencyHz = refinedBin * REFINED_BIN_HZ_NUMERATOR / REFINED_BIN_HZ_DENOMINATOR
            val band = bandContaining(frequencyHz) ?: continue
            peaksByBand[band].add(
                Peak(frameIndex, magnitude.toInt() and 0xFFFF, refinedBin)
            )
        }
    }

    private fun bandContaining(frequencyHz: Int): Int? = when (frequencyHz) {
        in 250..519 -> 0
        in 520..1449 -> 1
        in 1450..3499 -> 2
        in 3500..5500 -> 3
        else -> null
    }

    private fun logMagnitude(power: Float): Float =
        max(ln(power), 1.0f / 64.0f) * 1477.3f + 6144.0f

    private fun refineBin(bin: Int, below: Float, peak: Float, above: Float): Int {
        val curvature = peak * 2.0f - below - above
        val vertexOffset = (above - below) * 32.0f / curvature
        return (bin * 64 + vertexOffset.toInt()) and 0xFFFF
    }

    private fun encode(sampleCount: Int, peaksByBand: Array<ArrayList<Peak>>): ByteArray {
        val body = ByteArrayOutputStream()
        for (band in 0..3) {
            val encoded = encodePeaks(peaksByBand[band])
            writeIntLe(body, BAND_MARKER_BASE + band)
            writeIntLe(body, encoded.size.toLong())
            body.write(encoded)
            while (body.size() % 4 != 0) body.write(0)
        }
        val bodyBytes = body.toByteArray()
        val bodyLength = bodyBytes.size + 8L
        // The format pads the sample count by 240 ms.
        val paddedSampleCount = sampleCount.toLong() + SAMPLE_RATE * 24L / 100L

        val out = ByteArrayOutputStream()
        val words = longArrayOf(
            HEADER_MAGIC, 0, bodyLength, HEADER_SECOND_MAGIC,
            0, 0, 0, SAMPLE_RATE_ID.toLong() shl 27,
            0, 0, paddedSampleCount, HEADER_FIXED_VALUE,
            BODY_MAGIC, bodyLength,
        )
        words.forEach { writeIntLe(out, it) }
        out.write(bodyBytes)
        val signature = out.toByteArray()
        val crc = CRC32().apply { update(signature, 8, signature.size - 8) }.value
        signature[4] = (crc and 0xFF).toByte()
        signature[5] = (crc shr 8 and 0xFF).toByte()
        signature[6] = (crc shr 16 and 0xFF).toByte()
        signature[7] = (crc shr 24 and 0xFF).toByte()
        return signature
    }

    private fun encodePeaks(peaks: List<Peak>): ByteArray {
        val out = ByteArrayOutputStream(peaks.size * 5)
        var previousFrame = 0
        for (peak in peaks) {
            var delta = peak.frame - previousFrame
            if (delta >= FRAME_ESCAPE) {
                out.write(FRAME_ESCAPE)
                writeIntLe(out, peak.frame.toLong())
                delta = 0
            }
            out.write(delta)
            out.write(peak.magnitude and 0xFF)
            out.write(peak.magnitude shr 8 and 0xFF)
            out.write(peak.refinedBin and 0xFF)
            out.write(peak.refinedBin shr 8 and 0xFF)
            previousFrame = peak.frame
        }
        return out.toByteArray()
    }

    private fun writeIntLe(out: ByteArrayOutputStream, value: Long) {
        out.write((value and 0xFF).toInt())
        out.write((value shr 8 and 0xFF).toInt())
        out.write((value shr 16 and 0xFF).toInt())
        out.write((value shr 24 and 0xFF).toInt())
    }

    /** In-place iterative radix-2 complex FFT (unnormalized, forward). */
    private class Fft(private val n: Int) {
        private val cosTable = FloatArray(n / 2) { cos(2 * PI * it / n).toFloat() }
        private val sinTable = FloatArray(n / 2) { sin(2 * PI * it / n).toFloat() }

        fun forward(re: FloatArray, im: FloatArray) {
            var j = 0
            for (i in 1 until n) {
                var bit = n shr 1
                while (j and bit != 0) {
                    j = j xor bit
                    bit = bit shr 1
                }
                j = j or bit
                if (i < j) {
                    val tr = re[i]; re[i] = re[j]; re[j] = tr
                    val ti = im[i]; im[i] = im[j]; im[j] = ti
                }
            }
            var size = 2
            while (size <= n) {
                val half = size / 2
                val step = n / size
                var start = 0
                while (start < n) {
                    var k = 0
                    for (i in start until start + half) {
                        val c = cosTable[k]
                        val s = sinTable[k]
                        val oddRe = re[i + half]
                        val oddIm = im[i + half]
                        val tRe = oddRe * c + oddIm * s
                        val tIm = oddIm * c - oddRe * s
                        re[i + half] = re[i] - tRe
                        im[i + half] = im[i] - tIm
                        re[i] += tRe
                        im[i] += tIm
                        k += step
                    }
                    start += size
                }
                size = size shl 1
            }
        }
    }
}
