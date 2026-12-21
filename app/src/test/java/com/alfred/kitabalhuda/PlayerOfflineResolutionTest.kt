package com.alfred.kitabalhuda

import androidx.media3.common.PlaybackException
import com.alfred.kitabalhuda.service.AudioPlayerService
import com.alfred.kitabalhuda.service.OfflineUriResolver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
                if (msgId == "mid_1") listOf("/data/downloads/r_1/s_1_p_1.mp3") else emptyList()
            },
            lookupByUrlWeb = { url ->
                if (url == "https://server7.mp3quran.net/basit/036.mp3") {
                    listOf("/data/downloads/r_2/s_36_p_1.mp3")
                } else {
                    emptyList()
                }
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
    fun resolveLocalPath_picksFirstValidDuplicateRowForFbMessageIdAndUrlWeb() = runBlocking {
        val validFiles = setOf("/data/downloads/r_1/s_1_valid.mp3", "/data/downloads/r_2/s_36_valid.mp3")
        val resolver = OfflineUriResolver(
            lookupByFbMessageId = { msgId ->
                if (msgId == "dup_mid") {
                    listOf("/data/downloads/r_1/s_1_missing.mp3", "/data/downloads/r_1/s_1_valid.mp3")
                } else {
                    emptyList()
                }
            },
            lookupByUrlWeb = { url ->
                if (url == "https://cdn.example.com/036.mp3") {
                    listOf("   ", "/data/downloads/r_2/s_36_missing.mp3", "/data/downloads/r_2/s_36_valid.mp3")
                } else {
                    emptyList()
                }
            },
            fileValidator = { path ->
                if (path.contains("missing")) throw SecurityException("denied")
                path in validFiles
            }
        )

        assertEquals("/data/downloads/r_1/s_1_valid.mp3", resolver.resolveLocalPath("messenger://dup_mid"))
        assertEquals(
            "/data/downloads/r_2/s_36_valid.mp3",
            resolver.resolveLocalPath("https://cdn.example.com/036.mp3")
        )
    }

    @Test
    fun resolveLocalPath_fallsBackToNullWhenFileMissingOrEmptyOrDbThrows() = runBlocking {
        val missingResolver = OfflineUriResolver(
            lookupByFbMessageId = { listOf("/tmp/does_not_exist.mp3") },
            lookupByUrlWeb = { listOf("/tmp/zero_byte.mp3") },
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
            lookupByFbMessageId = { listOf("/valid/path.mp3") },
            lookupByUrlWeb = { emptyList() },
            fileValidator = { throw SecurityException("stat denied") }
        )
        assertNull(throwingValidatorResolver.resolveLocalPath("messenger://mid_1"))
    }

    @Test
    fun resolveLocalPath_rethrowsCancellationException() = runBlocking {
        val resolver = OfflineUriResolver(
            lookupByFbMessageId = { throw CancellationException("cancelled") },
            lookupByUrlWeb = { emptyList() },
            fileValidator = { true }
        )
        try {
            resolver.resolveLocalPath("messenger://mid_1")
            fail("Expected CancellationException")
        } catch (e: CancellationException) {
            assertTrue(e.message?.contains("cancelled") == true)
        }
    }

    @Test
    fun isCorruptLocalFileError_classifiesOnlyCorruptionAndMissingFileErrors() {
        val corruptErrors = listOf(
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
            PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED,
            PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED,
            PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND,
            PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE,
            PlaybackException.ERROR_CODE_DECODING_FAILED,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES
        )
        for (code in corruptErrors) {
            assertTrue("Expected code $code to be treated as corrupt local file error", AudioPlayerService.isCorruptLocalFileError(code))
        }

        val nonCorruptErrors = listOf(
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
            PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
            PlaybackException.ERROR_CODE_AUTHENTICATION_EXPIRED,
            PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED,
            PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED,
            PlaybackException.ERROR_CODE_TIMEOUT,
            PlaybackException.ERROR_CODE_UNSPECIFIED,
            PlaybackException.ERROR_CODE_REMOTE_ERROR,
            PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW
        )
        for (code in nonCorruptErrors) {
            assertFalse("Expected code $code NOT to be treated as corrupt local file error", AudioPlayerService.isCorruptLocalFileError(code))
        }
    }
}
