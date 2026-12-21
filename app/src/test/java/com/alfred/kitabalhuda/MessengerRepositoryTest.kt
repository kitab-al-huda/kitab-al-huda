package com.alfred.kitabalhuda

import com.alfred.kitabalhuda.network.AttachmentData
import com.alfred.kitabalhuda.network.AttachmentResponse
import com.alfred.kitabalhuda.network.AttachmentWrapper
import com.alfred.kitabalhuda.network.FacebookApiService
import com.alfred.kitabalhuda.network.VideoData
import com.alfred.kitabalhuda.repository.AudioResolutionResult
import com.alfred.kitabalhuda.repository.MessengerRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType
import okhttp3.ResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import retrofit2.Response
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

class MessengerRepositoryTest {

    private class FakeFacebookApiService(
        private val handler: suspend (messageId: String, fields: String, accessToken: String) -> Response<AttachmentResponse>
    ) : FacebookApiService {
        var callCount: Int = 0
            private set
        var lastMessageId: String? = null
            private set
        var lastAccessToken: String? = null
            private set

        override suspend fun getMessageAttachments(
            messageId: String,
            fields: String,
            accessToken: String
        ): Response<AttachmentResponse> {
            callCount++
            lastMessageId = messageId
            lastAccessToken = accessToken
            return handler(messageId, fields, accessToken)
        }
    }

    private fun successResponse(
        videoUrl: String? = null,
        fileUrl: String? = null
    ): Response<AttachmentResponse> {
        val data = AttachmentData(
            mimeType = "audio/mpeg",
            size = 12345L,
            videoData = videoUrl?.let { VideoData(url = it) },
            fileUrl = fileUrl
        )
        return Response.success(AttachmentResponse(AttachmentWrapper(listOf(data))))
    }

    private fun errorResponse(httpCode: Int, jsonBody: String): Response<AttachmentResponse> {
        val body = ResponseBody.create(MediaType.parse("application/json"), jsonBody)
        return Response.error(httpCode, body)
    }

    @Test
    fun resolveAudio_returnsSuccessFromVideoDataUrlAndCachesResult() = runBlocking {
        var now = 1_000L
        val fakeApi = FakeFacebookApiService { _, _, _ ->
            successResponse(videoUrl = "https://scontent.xx.fbcdn.net/v/audio1.mp3")
        }
        val repo = MessengerRepository(
            apiService = fakeApi,
            accessTokenProvider = { "test-token" },
            clock = { now }
        )

        val first = repo.resolveAudio("m_101")
        assertEquals(
            AudioResolutionResult.Success(
                url = "https://scontent.xx.fbcdn.net/v/audio1.mp3",
                sizeBytes = 12345L,
                mimeType = "audio/mpeg"
            ),
            first
        )
        assertEquals(1, fakeApi.callCount)
        assertEquals("test-token", fakeApi.lastAccessToken)

        // Within 45 min TTL -> cache hit, no extra network call
        now += 10 * 60 * 1000L
        val second = repo.resolveAudio("m_101")
        assertEquals(first, second)
        assertEquals(1, fakeApi.callCount)
    }

    @Test
    fun resolveAudio_fallsBackToFileUrlWhenVideoDataIsNull() = runBlocking {
        val fakeApi = FakeFacebookApiService { _, _, _ ->
            successResponse(videoUrl = null, fileUrl = "http://cdn.fbcdn.net/audio2.mp3")
        }
        val repo = MessengerRepository(fakeApi, { "token" })

        val result = repo.resolveAudio("m_102")
        assertEquals(
            AudioResolutionResult.Success(
                url = "http://cdn.fbcdn.net/audio2.mp3",
                sizeBytes = 12345L,
                mimeType = "audio/mpeg"
            ),
            result
        )
    }

    @Test
    fun resolveAudio_refreshesAfterTtlExpires() = runBlocking {
        var now = 1_000L
        var version = 0
        val fakeApi = FakeFacebookApiService { _, _, _ ->
            version++
            successResponse(videoUrl = "https://scontent.xx.fbcdn.net/v/audio_v$version.mp3")
        }
        val repo = MessengerRepository(fakeApi, { "token" }, clock = { now })

        val first = repo.resolveAudio("m_ttl")
        assertEquals(
            AudioResolutionResult.Success(
                url = "https://scontent.xx.fbcdn.net/v/audio_v1.mp3",
                sizeBytes = 12345L,
                mimeType = "audio/mpeg"
            ),
            first
        )

        // Advance past 45 minute TTL
        now += MessengerRepository.CACHE_TTL_MS + 1L
        val second = repo.resolveAudio("m_ttl")
        assertEquals(
            AudioResolutionResult.Success(
                url = "https://scontent.xx.fbcdn.net/v/audio_v2.mp3",
                sizeBytes = 12345L,
                mimeType = "audio/mpeg"
            ),
            second
        )
        assertEquals(2, fakeApi.callCount)
    }

    @Test
    fun invalidate_evictsEntrySoNextResolveFetchesFreshUrl() = runBlocking {
        var version = 0
        val fakeApi = FakeFacebookApiService { _, _, _ ->
            version++
            successResponse(videoUrl = "https://scontent.xx.fbcdn.net/v/fresh_$version.mp3")
        }
        val repo = MessengerRepository(fakeApi, { "token" }, clock = { 5_000L })

        val first = repo.resolveAudio("m_inv")
        assertEquals(
            AudioResolutionResult.Success(
                url = "https://scontent.xx.fbcdn.net/v/fresh_1.mp3",
                sizeBytes = 12345L,
                mimeType = "audio/mpeg"
            ),
            first
        )
        assertEquals(1, fakeApi.callCount)

        repo.invalidate("m_inv")

        val second = repo.resolveAudio("m_inv")
        assertEquals(
            AudioResolutionResult.Success(
                url = "https://scontent.xx.fbcdn.net/v/fresh_2.mp3",
                sizeBytes = 12345L,
                mimeType = "audio/mpeg"
            ),
            second
        )
        assertEquals(2, fakeApi.callCount)
    }

    @Test
    fun forceRefresh_bypassesCacheAndUpdatesCachedValue() = runBlocking {
        var version = 0
        val fakeApi = FakeFacebookApiService { _, _, _ ->
            version++
            successResponse(videoUrl = "https://scontent.xx.fbcdn.net/v/refreshed_$version.mp3")
        }
        val repo = MessengerRepository(fakeApi, { "token" }, clock = { 5_000L })

        val first = repo.resolveAudio("m_force")
        assertEquals(
            AudioResolutionResult.Success(
                url = "https://scontent.xx.fbcdn.net/v/refreshed_1.mp3",
                sizeBytes = 12345L,
                mimeType = "audio/mpeg"
            ),
            first
        )

        val forced = repo.resolveAudio("m_force", forceRefresh = true)
        assertEquals(
            AudioResolutionResult.Success(
                url = "https://scontent.xx.fbcdn.net/v/refreshed_2.mp3",
                sizeBytes = 12345L,
                mimeType = "audio/mpeg"
            ),
            forced
        )
        assertEquals(2, fakeApi.callCount)

        // Subsequent non-forced call uses the newly refreshed URL from cache
        val cached = repo.resolveAudio("m_force", forceRefresh = false)
        assertEquals(
            AudioResolutionResult.Success(
                url = "https://scontent.xx.fbcdn.net/v/refreshed_2.mp3",
                sizeBytes = 12345L,
                mimeType = "audio/mpeg"
            ),
            cached
        )
        assertEquals(2, fakeApi.callCount)
    }

    @Test
    fun resolveAudio_rejectsBlankMessageIdWithoutCallingApi() = runBlocking {
        val fakeApi = FakeFacebookApiService { _, _, _ ->
            successResponse(videoUrl = "https://scontent.xx.fbcdn.net/v/unused.mp3")
        }
        val repo = MessengerRepository(fakeApi, { "token" })

        assertEquals(AudioResolutionResult.AttachmentMissing, repo.resolveAudio(""))
        assertEquals(AudioResolutionResult.AttachmentMissing, repo.resolveAudio("   "))
        assertEquals(0, fakeApi.callCount)
    }

    @Test
    fun resolveAudio_rejectsNonHttpUrlsAsAttachmentMissing() = runBlocking {
        val invalidUrls = listOf(
            "ftp://example.com/audio.mp3",
            "file:///etc/passwd",
            "messenger://m_recursive",
            "javascript:alert(1)",
            "not-a-url",
            ""
        )

        for (badUrl in invalidUrls) {
            val fakeApi = FakeFacebookApiService { _, _, _ ->
                successResponse(videoUrl = badUrl)
            }
            val repo = MessengerRepository(fakeApi, { "token" })
            val result = repo.resolveAudio("m_bad")
            assertEquals("Expected AttachmentMissing for '$badUrl'", AudioResolutionResult.AttachmentMissing, result)
            assertNull("Legacy resolveAudioUrl must return null for '$badUrl'", repo.resolveAudioUrl("m_bad"))
        }
    }

    @Test
    fun resolveAudio_returnsAttachmentMissingWhenAttachmentsEmptyOrNull() = runBlocking {
        val emptyApi = FakeFacebookApiService { _, _, _ ->
            Response.success(AttachmentResponse(AttachmentWrapper(emptyList())))
        }
        assertEquals(
            AudioResolutionResult.AttachmentMissing,
            MessengerRepository(emptyApi, { "token" }).resolveAudio("m_empty")
        )

        val nullApi = FakeFacebookApiService { _, _, _ ->
            Response.success(AttachmentResponse(null))
        }
        assertEquals(
            AudioResolutionResult.AttachmentMissing,
            MessengerRepository(nullApi, { "token" }).resolveAudio("m_null")
        )
    }

    @Test
    fun resolveAudio_mapsHttp401And403AndOAuth190ToTokenExpired() = runBlocking {
        val oauthBody = """{"error":{"message":"Session expired","type":"OAuthException","code":190,"error_subcode":463}}"""

        val api401 = FakeFacebookApiService { _, _, _ -> errorResponse(401, oauthBody) }
        assertEquals(
            AudioResolutionResult.TokenExpired(httpCode = 401, fbErrorCode = 190),
            MessengerRepository(api401, { "token" }).resolveAudio("m_401")
        )

        val api403 = FakeFacebookApiService { _, _, _ -> errorResponse(403, "{}") }
        assertEquals(
            AudioResolutionResult.TokenExpired(httpCode = 403, fbErrorCode = null),
            MessengerRepository(api403, { "token" }).resolveAudio("m_403")
        )

        val api400OAuth190 = FakeFacebookApiService { _, _, _ -> errorResponse(400, oauthBody) }
        assertEquals(
            AudioResolutionResult.TokenExpired(httpCode = 400, fbErrorCode = 190),
            MessengerRepository(api400OAuth190, { "token" }).resolveAudio("m_190")
        )
    }

    @Test
    fun resolveAudio_mapsOtherHttpErrorsToServerError() = runBlocking {
        val nonToken400 = """{"error":{"message":"Invalid parameter","type":"OAuthException","code":100}}"""
        val api400 = FakeFacebookApiService { _, _, _ -> errorResponse(400, nonToken400) }
        assertEquals(
            AudioResolutionResult.ServerError(httpCode = 400),
            MessengerRepository(api400, { "token" }).resolveAudio("m_400")
        )

        val api503 = FakeFacebookApiService { _, _, _ -> errorResponse(503, "Service Unavailable") }
        assertEquals(
            AudioResolutionResult.ServerError(httpCode = 503),
            MessengerRepository(api503, { "token" }).resolveAudio("m_503")
        )
    }

    @Test
    fun resolveAudio_mapsSocketTimeoutToTimeoutAndIoExceptionToNetworkError() = runBlocking {
        val timeoutApi = FakeFacebookApiService { _, _, _ ->
            throw SocketTimeoutException("Read timed out")
        }
        assertEquals(
            AudioResolutionResult.Timeout,
            MessengerRepository(timeoutApi, { "token" }).resolveAudio("m_timeout")
        )

        val offlineApi = FakeFacebookApiService { _, _, _ ->
            throw UnknownHostException("Unable to resolve host")
        }
        assertEquals(
            AudioResolutionResult.NetworkError,
            MessengerRepository(offlineApi, { "token" }).resolveAudio("m_offline")
        )

        val ioApi = FakeFacebookApiService { _, _, _ ->
            throw IOException("Connection reset")
        }
        assertEquals(
            AudioResolutionResult.NetworkError,
            MessengerRepository(ioApi, { "token" }).resolveAudio("m_io")
        )
    }

    @Test
    fun resolveAudio_rethrowsCancellationExceptionInsteadOfSwallowingIt() = runBlocking {
        val cancelledApi = FakeFacebookApiService { _, _, _ ->
            throw CancellationException("Parent coroutine cancelled")
        }
        val repo = MessengerRepository(cancelledApi, { "token" })

        try {
            repo.resolveAudio("m_cancel")
            fail("Expected CancellationException to be rethrown")
        } catch (e: CancellationException) {
            assertTrue(e.message?.contains("cancelled", ignoreCase = true) == true)
        }
    }

    @Test
    fun resolveAudioUrl_delegatesToResolveAudio() = runBlocking {
        val fakeApi = FakeFacebookApiService { id, _, _ ->
            if (id == "m_ok") successResponse(videoUrl = "https://scontent.xx.fbcdn.net/v/ok.mp3")
            else throw UnknownHostException("offline")
        }
        val repo = MessengerRepository(fakeApi, { "token" })

        assertEquals("https://scontent.xx.fbcdn.net/v/ok.mp3", repo.resolveAudioUrl("m_ok"))
        assertNull(repo.resolveAudioUrl("m_fail"))
    }
}
