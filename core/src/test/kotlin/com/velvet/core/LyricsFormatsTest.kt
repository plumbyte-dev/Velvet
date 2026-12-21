package com.velvet.core

import com.velvet.core.lyrics.decodeEntities
import com.velvet.core.lyrics.parseLrc
import com.velvet.core.lyrics.parseLyricsDocument
import com.velvet.core.lyrics.parsePlainLyrics
import com.velvet.core.lyrics.parseTimeExpression
import com.velvet.core.lyrics.parseTtml
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Pure parser tests for the lyrics formats (no network). */
class LyricsFormatsTest {

    // ---- LRC ----

    @Test
    fun `plain lrc keeps stamps and ignores metadata`() {
        val lines = parseLrc(
            """
            [ar:Artist]
            [ti:Title]
            [00:12.34]First line
            [00:15.00]Second line
            """.trimIndent()
        )
        assertEquals(2, lines.size)
        assertEquals(12_340L, lines[0].timeMs)
        assertEquals("First line", lines[0].text)
        assertEquals(15_000L, lines[1].timeMs)
    }

    @Test
    fun `compressed stamps repeat the same body`() {
        val lines = parseLrc("[00:10.00][01:00.00]Chorus")
        assertEquals(listOf(10_000L, 60_000L), lines.map { it.timeMs })
        assertEquals(listOf("Chorus", "Chorus"), lines.map { it.text })
    }

    @Test
    fun `enhanced lrc carries word timings`() {
        val lines = parseLrc("[00:27.39]<00:27.39>I <00:27.54>been <00:28.07>call")
        val line = lines.single()
        assertEquals(3, line.words.size)
        assertEquals("I been call", line.text)
        assertEquals(27_390L, line.words[0].startMs)
        // A word runs until the next one starts.
        assertEquals(27_540L, line.words[0].endMs)
        assertEquals(27_540L, line.words[1].startMs)
    }

    @Test
    fun `offset tag shifts stamps`() {
        val lines = parseLrc("[offset:+500]\n[00:10.00]Late")
        assertEquals(10_500L, lines.single().timeMs)
    }

    @Test
    fun `no stamps means no lrc lines`() {
        assertTrue(parseLrc("just some words\nand more words").isEmpty())
    }

    // ---- TTML ----

    @Test
    fun `ttml paragraphs and spans parse`() {
        val ttml = """
            <tt xmlns="http://www.w3.org/ns/ttml">
              <body><div>
                <p begin="1.5" end="4.0">
                  <span begin="1.5" end="2.0">Hello </span><span begin="2.0" end="4.0">world</span>
                </p>
                <p begin="5.0" end="6.0">Plain line</p>
              </div></body>
            </tt>
        """.trimIndent()
        val lines = parseTtml(ttml)
        assertEquals(2, lines.size)
        assertEquals(1_500L, lines[0].timeMs)
        assertEquals("Hello world", lines[0].text)
        assertEquals(2, lines[0].words.size)
        assertEquals(2_000L, lines[0].words[0].endMs)
        assertEquals("Plain line", lines[1].text)
        assertEquals(5_000L, lines[1].timeMs)
        assertEquals(6_000L, lines[1].endMs)
    }

    @Test
    fun `ttml clock timestamps and entities`() {
        val ttml = """<p begin="00:01:02.500" end="00:01:05.000">Rock &amp; Roll</p>"""
        val line = parseTtml(ttml).single()
        assertEquals(62_500L, line.timeMs)
        assertEquals("Rock & Roll", line.text)
    }

    @Test
    fun `time expressions understand clocks and seconds`() {
        assertEquals(12_345L, parseTimeExpression("12.345"))
        assertEquals(12_345L, parseTimeExpression("00:12.345"))
        assertEquals(3_612_000L, parseTimeExpression("01:00:12"))
        assertEquals(2_000L, parseTimeExpression("2s"))
        assertNull(parseTimeExpression("nonsense"))
    }

    // ---- generic documents ----

    @Test
    fun `json-wrapped ttml is unwrapped`() {
        val doc = parseLyricsDocument(
            """{"status":"ok","lyrics":"<p begin=\"1.0\">Wrapped</p>"}"""
        )
        assertNotNull(doc)
        assertEquals("Wrapped", doc!!.single().text)
    }

    @Test
    fun `plain text falls through`() {
        val doc = parseLyricsDocument("line one\nline two")
        assertEquals(listOf("line one", "line two"), doc?.map { it.text })
    }

    @Test
    fun `html error page is not lyrics`() {
        assertNull(parseLyricsDocument("<html><body>Not found</body></html>"))
    }

    @Test
    fun `plain lyrics keep order and drop blanks`() {
        val lines = parsePlainLyrics("[Verse 1]\n\nHello\n\n[Chorus]")
        assertEquals(listOf("[Verse 1]", "Hello", "[Chorus]"), lines.map { it.text })
        assertTrue(lines.all { it.timeMs == 0L })
    }

    @Test
    fun `entities decode numeric and named`() {
        assertEquals("It's a & b <3", decodeEntities("It&#39;s a &amp; b &lt;3"))
        assertEquals("é", decodeEntities("&#xE9;"))
    }
}
