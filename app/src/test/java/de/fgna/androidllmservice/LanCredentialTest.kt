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

    @Test
    fun temperatureIsKeptPerServerAndLeftToTheServerWhenEmpty() {
        val servers = NetworkServers(context, encrypt = { "encrypted:" + it.reversed() })
        val other = servers.endpoint(servers.add("Other").id)
        provider().configure("https://llm.example/v1", "m", token, pinA)
        val state = LanProviderState.forProvider(provider())
        state.temperature.value = "0,3"
        assertTrue(state.differsFromSaved(provider()))
        LanEndpointSession(provider(), state) { _, english -> english }.save()
        assertEquals(0.3, provider().temperature!!, 0.0)
        assertFalse(state.differsFromSaved(provider()))
        assertEquals("0.3", LanProviderState.forProvider(provider()).temperature.value)
        assertNull(other.temperature)
        // A client that sets address and model does not reset it.
        provider().configure("https://llm.example/v1", "m2", fingerprint = pinA)
        assertEquals(0.3, chatRequest("m", "Hi", provider().temperature).getDouble("temperature"), 0.0)

        state.temperature.value = "3"
        assertFalse(state.temperatureValid)
        state.model.value = "m2"
        state.temperature.value = ""
        LanEndpointSession(provider(), state) { _, english -> english }.save()
        assertNull(provider().temperature)
        assertFalse(chatRequest("m", "Hi", null).has("temperature"))
        assertEquals(listOf(0.0, 2.0, null, null, null), listOf("0", "2.0", "2.1", "-1", "warm").map(::parseTemperature))
    }

    @Test
    fun thinkingCanBeTurnedOffAndIsOnlyMentionedThen() {
        provider().configure("https://llm.example/v1", "m", token, pinA)
        assertTrue(provider().thinking)
        assertFalse(chatRequest("m", "Hi", null, provider().thinking).has("chat_template_kwargs"))

        val state = LanProviderState.forProvider(provider())
        state.thinking.value = false
        assertTrue(state.differsFromSaved(provider()))
        LanEndpointSession(provider(), state) { _, english -> english }.save()
        assertFalse(provider().thinking)
        assertFalse(LanProviderState.forProvider(provider()).thinking.value)
        val request = chatRequest("m", "Hi", null, provider().thinking)
        assertFalse(request.getJSONObject("chat_template_kwargs").getBoolean("enable_thinking"))
    }

    @Test
    fun picturesNeedTheOwnersConsentAndTravelWithTheQuestion() {
        provider().configure("https://llm.example/v1", "m", token, pinA)
        assertFalse(provider().profile().supportsImage)
        val state = LanProviderState.forProvider(provider())
        state.images.value = true
        assertTrue(state.differsFromSaved(provider()))
        LanEndpointSession(provider(), state) { _, en -> en }.save()
        assertTrue(provider().profile().supportsImage)

        val image = imageDataUrl(byteArrayOf(-1, -40, -1, 0))
        assertEquals("data:image/jpeg;base64,/9j/AA==", image)
        val content = chatRequest("m", "Hi", null, image = image).getJSONArray("messages").getJSONObject(0).getJSONArray("content")
        assertEquals(image, content.getJSONObject(0).getJSONObject("image_url").getString("url"))
        assertEquals("Hi", content.getJSONObject(1).getString("text"))
        assertTrue(imageDataUrl("RIFF1234WEBPx".toByteArray()).startsWith("data:image/webp;"))
        assertTrue(runCatching { imageDataUrl("<svg/>".toByteArray()) }.isFailure)
        assertTrue(runCatching { imageDataUrl(byteArrayOf()) }.isFailure)
        assertEquals(ProviderErrorCodes.MODEL_CAPABILITY_MISMATCH, classifyLanHttpFailure("image input is not supported - hint: mmproj"))
    }

    @Test
    fun oneRequestCanOverrideTheOwnersThinkingSetting() {
        fun sent(thinking: Boolean, owner: Boolean) = chatRequest("m", "Hi", null, thinking, owner)
            .optJSONObject("chat_template_kwargs")?.getBoolean("enable_thinking")
        assertEquals(listOf(null, false, true, false), listOf(sent(true, true), sent(false, true), sent(true, false), sent(false, false)))
    }
}
