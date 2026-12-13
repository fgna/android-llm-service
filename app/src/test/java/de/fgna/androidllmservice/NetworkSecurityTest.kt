package de.fgna.androidllmservice

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkSecurityTest {
    @Test
    fun certificateFingerprintNormalization() {
        val hex = "ab".repeat(32)
        org.junit.Assert.assertEquals(hex, normalizeCertificateFingerprint(hex.uppercase().chunked(2).joinToString(":")))
        listOf("", "ab", "z".repeat(64), "ab".repeat(33)).forEach {
            assertTrue(runCatching { normalizeCertificateFingerprint(it) }.isFailure)
        }
    }

    @Test
    fun acceptsHttpsEndpoints() {
        listOf("https://server.example", "https://server.example:8765/v1",
            "https://192.168.1.121:8765", "https://[::1]:8765").forEach {
            assertTrue(it, isSecureLanUrl(it))
        }
    }

    @Test
    fun rejectsUnsafeOrAmbiguousEndpoints() {
        listOf("", "http://server.example", "ftp://server.example", "https://",
            "https://user:secret@server.example", "https://server.example?token=secret",
            "https://server.example#fragment", "https://server.example:65536",
            "https://server.example:0", "https://bad host").forEach {
            assertFalse(it, isSecureLanUrl(it))
        }
    }
}
