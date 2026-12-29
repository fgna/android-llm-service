package de.fgna.androidllmservice

import java.io.StringReader
import org.junit.Assert.*
import org.junit.Test

class LanResponseBoundsTest {
    @Test fun jsonAndStreamingReadsAreBoundedBeforeAllocation() {
        assertEquals("hello", readBoundedLanText(StringReader("hello"), 5))
        assertEquals("OUTPUT_LIMIT", (runCatching { readBoundedLanText(StringReader("secret"), 5) }.exceptionOrNull() as ProviderException).errorCode)
        assertEquals("OUTPUT_LIMIT", (runCatching { readBoundedLanLine(StringReader("secret\n"), 5) }.exceptionOrNull() as ProviderException).errorCode)
        val reader = StringReader("one\r\ntwo\nthree")
        assertEquals("one", readBoundedLanLine(reader, 5))
        assertEquals("two", readBoundedLanLine(reader, 5))
        assertEquals("three", readBoundedLanLine(reader, 5))
        assertNull(readBoundedLanLine(reader, 5))
        assertEquals("OUTPUT_LIMIT", (runCatching { readBoundedLanLine(StringReader("\n"), 0) }.exceptionOrNull() as ProviderException).errorCode)
    }
}
