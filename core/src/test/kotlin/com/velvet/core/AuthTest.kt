package com.velvet.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Sign-in auth headers: the SAPISIDHASH is `sha1("<ts> <SAPISID> <origin>")`.
 * Expected digest below was computed independently (SHA-1 of
 * "1700000000 test-sapisid-value https://music.youtube.com").
 */
class AuthTest {
    @Test fun `sapisidValue prefers SAPISID over 3PAPISID`() {
        val cookie = "__Secure-3PAPISID=secondary; SAPISID=primary; VISITOR_INFO1_LIVE=x"
        assertEquals("primary", InnerTube.sapisidValue(cookie))
    }

    @Test fun `sapisidValue falls back to 3PAPISID`() {
        assertEquals("secondary", InnerTube.sapisidValue("__Secure-3PAPISID=secondary; HSID=x"))
    }

    @Test fun `sapisidValue is null without auth cookies`() {
        assertNull(InnerTube.sapisidValue("VISITOR_INFO1_LIVE=x; PREF=tz=UTC"))
        assertNull(InnerTube.sapisidValue(null))
        assertNull(InnerTube.sapisidValue("  "))
        assertNull(InnerTube.sapisidValue("SAPISID=; HSID=x"))
    }

    @Test fun `sapisidHash matches the known vector`() {
        assertEquals(
            "SAPISIDHASH 1700000000_0c0d2e2ebe5f3603ce622ae1dceaa2917419aeb8",
            InnerTube.sapisidHash("SAPISID=test-sapisid-value; HSID=x", nowSeconds = 1_700_000_000L),
        )
    }

    @Test fun `sapisidHash is null for guests and changes with the sapisid`() {
        assertNull(InnerTube.sapisidHash("VISITOR_INFO1_LIVE=x", nowSeconds = 1_700_000_000L))
        val a = InnerTube.sapisidHash("SAPISID=one", nowSeconds = 1_700_000_000L)
        val b = InnerTube.sapisidHash("SAPISID=two", nowSeconds = 1_700_000_000L)
        assertNotEquals(a, b)
        assertTrue(a!!.matches(Regex("SAPISIDHASH 1700000000_[0-9a-f]{40}")))
    }
}
