package de.fgna.androidllmservice

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class LanCredentialTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val token = "synthetic-token-0123456789abcdef-0123"
    private val pinA = "aa".repeat(32)
    private val pinB = "bb".repeat(32)
    private fun provider() = NetworkServers(context, encrypt = { "encrypted:" + it.reversed() }).endpoint("lan")
    private fun stored() = context.getSharedPreferences("lan-provider", Context.MODE_PRIVATE).getString("encrypted-token", null)

    @Test
    fun savedTokenMovesToANewCertificateOnlyWhenConfirmed() {
        provider().configure("https://llm.example/v1", "m", token, pinA)
        val saved = stored()
        assertEquals(CERTIFICATE_CONFIRMATION_REQUIRED,
            runCatching { provider().configure("https://llm.example/v1", "m", "", pinB) }.exceptionOrNull()?.message)
        assertEquals(pinA, provider().savedFingerprint())
        provider().configure("https://llm.example/v1/", "m", "", pinB, confirmCertificateChange = true)
        assertEquals(pinB, provider().savedFingerprint())
        assertEquals(saved, stored())
    }

    @Test
    fun changedEndpointAlwaysNeedsTheTokenAgain() {
        provider().configure("https://llm.example/v1", "m", token, pinA)
        assertEquals(TOKEN_REQUIRED_FOR_ENDPOINT, runCatching {
            provider().configure("https://other.example/v1", "m", "", pinB, confirmCertificateChange = true)
        }.exceptionOrNull()?.message)
        assertEquals("https://llm.example/v1", provider().savedBaseUrl())
    }

    @Test
    fun formReportsUnsavedAndCertificateChanges() {
        val provider = provider().apply { configure("https://llm.example/v1", "m", token, pinA) }
        val state = LanProviderState.forProvider(provider)
        assertFalse(state.differsFromSaved(provider))
        state.fingerprint.value = pinA.uppercase().chunked(2).joinToString(":")
        assertFalse(state.differsFromSaved(provider))
        state.fingerprint.value = pinB
        assertTrue(state.differsFromSaved(provider))
        assertNotNull(state.certificateChange(provider))
        state.url.value = "https://other.example/v1"
        assertNull(state.certificateChange(provider))
        assertEquals("", LanProviderState.forProvider(provider()).token.value)
    }
}
