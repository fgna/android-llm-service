package de.fgna.androidllmservice

import org.junit.Assert.assertEquals
import org.junit.Test

class LanDiagnosticTest {
    @Test
    fun reportsHttpAuthenticationFailures() {
        for (status in listOf(401, 403)) {
            for (operation in listOf("provider", "model discovery")) {
                assertEquals("HTTP $status", lanDiagnostic(ProviderException(
                    "GENERATION_FAILURE", "LAN $operation returned HTTP $status"
                )))
            }
        }
    }

    @Test
    fun doesNotExposeArbitraryFailureDetails() {
        assertEquals("GENERATION_FAILURE", lanDiagnostic(ProviderException(
            "GENERATION_FAILURE", "private diagnostic details"
        )))
    }
}
