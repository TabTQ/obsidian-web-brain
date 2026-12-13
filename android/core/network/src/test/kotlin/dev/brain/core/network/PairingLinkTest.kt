package dev.brain.core.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PairingLinkTest {
    @Test fun parsesQrPayload() {
        val p = PairingLink.parse("brain://pair?url=https%3A%2F%2Fbrain.tail1234.ts.net&code=042917")!!
        assertEquals("https://brain.tail1234.ts.net", p.serverUrl)
        assertEquals("042917", p.code)
    }

    @Test fun rejectsBadPayloads() {
        assertNull(PairingLink.parse("https://example.com"))
        assertNull(PairingLink.parse("brain://pair?url=https%3A%2F%2Fa.ts.net&code=12"))
        assertNull(PairingLink.parse("brain://pair?code=123456"))
    }

    @Test fun normalizesTypedAddresses() {
        assertEquals("https://brain.tail1234.ts.net", PairingLink.normalizeServerUrl("brain.tail1234.ts.net/"))
        assertEquals("http://10.0.2.2:8090", PairingLink.normalizeServerUrl("http://10.0.2.2:8090"))
        assertNull(PairingLink.normalizeServerUrl("http://100.101.2.3:8090"))
        assertNull(PairingLink.normalizeServerUrl("http://example.com"))
        assertNull(PairingLink.normalizeServerUrl("ftp://brain.ts.net"))
    }

    @Test fun cleansCodes() {
        assertEquals("123456", PairingLink.cleanCode("123 456"))
        assertNull(PairingLink.cleanCode("12345"))
    }
}
