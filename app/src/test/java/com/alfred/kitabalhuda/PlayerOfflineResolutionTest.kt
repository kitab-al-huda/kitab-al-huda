package com.alfred.kitabalhuda

import com.alfred.kitabalhuda.service.OfflineUriResolver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException

class PlayerOfflineResolutionTest {

    @Test
    fun resolveLocalPath_prefersValidLocalFileForMessengerAndHttps() = runBlocking {
        val validFiles = setOf("/data/downloads/r_1/s_1_p_1.mp3", "/data/downloads/r_2/s_36_p_1.mp3")
        val resolver = OfflineUriResolver(
            lookupByFbMessageId = { msgId ->
                if (msgId == "mid_1") "/data/downloads/r_1/s_1_p_1.mp3" else null
            },
            lookupByUrlWeb = { url ->
                if (url == "https://server7.mp3quran.net/basit/036.mp3") "/data/downloads/r_2/s_36_p_1.mp3" else null
            },
            fileValidator = { it in validFiles }
        )

        assertEquals("/data/downloads/r_1/s_1_p_1.mp3", resolver.resolveLocalPath("messenger://mid_1"))
        assertEquals(
            "/data/downloads/r_2/s_36_p_1.mp3",
            resolver.resolveLocalPath("https://server7.mp3quran.net/basit/036.mp3")
        )
        assertNull(resolver.resolveLocalPath("messenger://missing"))
        assertNull(resolver.resolveLocalPath("https://example.com/unknown.mp3"))
        assertNull(resolver.resolveLocalPath("file:///already/local.mp3"))
        assertNull(resolver.resolveLocalPath(null))
        assertNull(resolver.resolveLocalPath("   "))
    }

    @Test
    fun resolveLocalPath_fallsBackToNullWhenFileMissingOrEmptyOrDbThrows() = runBlocking {
        val missingResolver = OfflineUriResolver(
            lookupByFbMessageId = { "/tmp/does_not_exist.mp3" },
            lookupByUrlWeb = { "/tmp/zero_byte.mp3" },
            fileValidator = { false }
        )
        assertNull(missingResolver.resolveLocalPath("messenger://mid_1"))
        assertNull(missingResolver.resolveLocalPath("https://example.com/001.mp3"))

        val throwingDbResolver = OfflineUriResolver(
            lookupByFbMessageId = { throw IOException("db locked") },
            lookupByUrlWeb = { throw IllegalStateException("closed") },
            fileValidator = { true }
        )
        assertNull(throwingDbResolver.resolveLocalPath("messenger://mid_1"))
        assertNull(throwingDbResolver.resolveLocalPath("http://example.com/001.mp3"))

        val throwingValidatorResolver = OfflineUriResolver(
            lookupByFbMessageId = { "/valid/path.mp3" },
            lookupByUrlWeb = { null },
            fileValidator = { throw SecurityException("stat denied") }
        )
        assertNull(throwingValidatorResolver.resolveLocalPath("messenger://mid_1"))
    }

    @Test
    fun resolveLocalPath_rethrowsCancellationException() = runBlocking {
        val resolver = OfflineUriResolver(
            lookupByFbMessageId = { throw CancellationException("cancelled") },
            lookupByUrlWeb = { null },
            fileValidator = { true }
        )
        try {
            resolver.resolveLocalPath("messenger://mid_1")
            fail("Expected CancellationException")
        } catch (e: CancellationException) {
            assertTrue(e.message?.contains("cancelled") == true)
        }
    }
}
