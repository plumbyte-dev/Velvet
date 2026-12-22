package com.velvet.app.playback

import com.velvet.core.AudioFormat
import com.velvet.core.AudioQuality
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamResolverTest {

    private val opus251 = AudioFormat(251, "audio/webm; codecs=\"opus\"", 136_544, "https://a/251")
    private val opus249 = AudioFormat(249, "audio/webm; codecs=\"opus\"", 49_496, "https://a/249")
    private val aac140 = AudioFormat(140, "audio/mp4; codecs=\"mp4a.40.2\"", 130_677, "https://a/140")
    private val ciphered = AudioFormat(250, "audio/webm; codecs=\"opus\"", 65_508, url = null)

    @Test fun `ordered formats puts the preferred stream first and opus fallbacks next`() {
        val ordered = StreamResolver.orderedFormats(listOf(aac140, ciphered, opus249, opus251), AudioQuality.AUTO)
        assertEquals(listOf(251, 249, 140), ordered.map { it.itag })
    }

    @Test fun `ordered formats honours LOW and never lists unplayable formats`() {
        val ordered = StreamResolver.orderedFormats(listOf(opus251, ciphered, opus249, aac140), AudioQuality.LOW)
        assertEquals(249, ordered.first().itag)
        assertEquals(listOf(249, 251, 140), ordered.map { it.itag })
        assertTrue(ordered.all { it.url != null })
    }

    @Test fun `ordered formats is empty when nothing has a url`() {
        assertTrue(StreamResolver.orderedFormats(listOf(ciphered), AudioQuality.AUTO).isEmpty())
    }
}
