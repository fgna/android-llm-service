package de.fgna.androidllmservice

import java.io.IOException
import javax.net.ssl.SSLHandshakeException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class CapabilityDiscoveryFailureTest {
    @Test
    fun checkedNetworkFailuresBecomeBinderSupportedExceptions() {
        listOf(IOException("offline"), SSLHandshakeException("pin mismatch"), Exception("malformed json"))
            .forEach { failure ->
                val translated = CapabilityDiscoveryFailure.translate(failure)
                assertTrue(translated is IllegalStateException)
                assertEquals(CapabilityDiscoveryFailure.MESSAGE, translated.message)
            }
    }

    @Test
    fun securityExceptionsPassThroughUnchanged() {
        val denied = SecurityException("Network access denied")
        assertSame(denied, CapabilityDiscoveryFailure.translate(denied))
    }

    @Test
    fun failureDetailsAreNotLeakedToClients() {
        val translated = CapabilityDiscoveryFailure.translate(IOException("https://10.0.0.5 token=secret"))
        assertEquals(CapabilityDiscoveryFailure.MESSAGE, translated.message)
    }
}
