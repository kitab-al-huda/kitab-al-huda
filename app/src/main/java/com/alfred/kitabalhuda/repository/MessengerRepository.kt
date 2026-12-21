package com.alfred.kitabalhuda.repository

import android.util.Log
import com.alfred.kitabalhuda.network.FacebookApiService
import com.alfred.kitabalhuda.network.GraphApiError
import com.alfred.kitabalhuda.network.GraphApiErrorResponse
import com.google.gson.Gson
import kotlinx.coroutines.CancellationException
import java.io.IOException
import java.net.SocketTimeoutException

/**
 * Typed outcome of resolving a Messenger attachment ID into a temporary CDN URL.
 */
sealed class AudioResolutionResult {
    data class Success(
        val url: String,
        val sizeBytes: Long? = null,
        val mimeType: String? = null
    ) : AudioResolutionResult()
    data object NetworkError : AudioResolutionResult()
    data object Timeout : AudioResolutionResult()
    data class TokenExpired(val httpCode: Int, val fbErrorCode: Int?) : AudioResolutionResult()
    data object AttachmentMissing : AudioResolutionResult()
    data class ServerError(val httpCode: Int) : AudioResolutionResult()
}

/**
 * Repository pour résoudre les message IDs Messenger en URLs CDN temporaires.
 *
 * Utilise un cache LRU borné (120 entrées, TTL 45 min) pour limiter les appels Graph API
 * tout en permettant l'invalidation explicite lorsqu'une URL CDN expire prématurément.
 */
class MessengerRepository(
    private val apiService: FacebookApiService,
    private val accessTokenProvider: () -> String,
    private val clock: () -> Long = System::currentTimeMillis
) {

    companion object {
        private const val TAG = "MessengerRepository"
        private const val CACHE_SIZE = 120 // ~114 surahs + multi-parts
        internal const val CACHE_TTL_MS = 45 * 60 * 1000L // 45 minutes (marge de sécurité vs 1h)
        private const val FB_OAUTH_TOKEN_ERROR_CODE = 190
    }

    private val gson = Gson()
    private val cacheLock = Any()
    private val urlCache = object : LinkedHashMap<String, CachedUrl>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CachedUrl>?): Boolean {
            return size > CACHE_SIZE
        }
    }

    /**
     * Résout un message ID Messenger en résultat typé [AudioResolutionResult].
     *
     * @param messageId L'ID du message Messenger (ex: "m_IYQwk4Vv0h...")
     * @param forceRefresh Si true, ignore et évince toute entrée en cache avant d'appeler l'API.
     */
    suspend fun resolveAudio(
        messageId: String,
        forceRefresh: Boolean = false
    ): AudioResolutionResult {
        val sanitizedId = messageId.trim()
        if (sanitizedId.isEmpty()) {
            safeLogWarn("Rejected blank messageId")
            return AudioResolutionResult.AttachmentMissing
        }

        if (forceRefresh) {
            invalidate(sanitizedId)
        } else {
            val cached = getCachedEntry(sanitizedId)
            if (cached != null) {
                safeLogDebug("Cache hit for messageId=$sanitizedId")
                return AudioResolutionResult.Success(
                    url = cached.url,
                    sizeBytes = cached.sizeBytes,
                    mimeType = cached.mimeType
                )
            }
        }

        return try {
            safeLogDebug("Resolving audio attachment for messageId=$sanitizedId")
            val response = apiService.getMessageAttachments(
                messageId = sanitizedId,
                accessToken = accessTokenProvider()
            )

            if (response.isSuccessful) {
                val attachmentData = response.body()?.attachments?.data?.firstOrNull()
                val cdnUrl = attachmentData?.videoData?.url ?: attachmentData?.fileUrl

                if (!cdnUrl.isNullOrBlank() && isSupportedHttpUrl(cdnUrl)) {
                    putCachedEntry(
                        messageId = sanitizedId,
                        url = cdnUrl,
                        sizeBytes = attachmentData?.size,
                        mimeType = attachmentData?.mimeType
                    )
                    safeLogDebug("Resolved audio attachment for messageId=$sanitizedId")
                    AudioResolutionResult.Success(
                        url = cdnUrl,
                        sizeBytes = attachmentData?.size,
                        mimeType = attachmentData?.mimeType
                    )
                } else {
                    safeLogWarn("Missing or invalid audio attachment URL for messageId=$sanitizedId")
                    AudioResolutionResult.AttachmentMissing
                }
            } else {
                val httpCode = response.code()
                val fbError = parseGraphApiError(response.errorBody()?.string())
                val fbErrorCode = fbError?.code

                if (isTokenExpiredError(httpCode, fbErrorCode)) {
                    safeLogWarn("Auth/token failure for messageId=$sanitizedId (http=$httpCode, fbCode=$fbErrorCode)")
                    AudioResolutionResult.TokenExpired(httpCode = httpCode, fbErrorCode = fbErrorCode)
                } else {
                    safeLogWarn("Graph API HTTP error for messageId=$sanitizedId (http=$httpCode, fbCode=$fbErrorCode)")
                    AudioResolutionResult.ServerError(httpCode = httpCode)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: SocketTimeoutException) {
            safeLogWarn("Timeout resolving audio attachment for messageId=$sanitizedId")
            AudioResolutionResult.Timeout
        } catch (e: IOException) {
            safeLogWarn("Network error resolving audio attachment for messageId=$sanitizedId (${e.javaClass.simpleName})")
            AudioResolutionResult.NetworkError
        } catch (e: Exception) {
            safeLogError("Unexpected failure resolving audio attachment for messageId=$sanitizedId (${e.javaClass.simpleName})")
            AudioResolutionResult.ServerError(httpCode = 0)
        }
    }

    /**
     * Compatibilité ascendante : retourne l'URL CDN directe ou null en cas d'échec.
     */
    suspend fun resolveAudioUrl(messageId: String): String? {
        return (resolveAudio(messageId) as? AudioResolutionResult.Success)?.url
    }

    /**
     * Évince immédiatement un message ID du cache (ex: après un HTTP 403/410 du CDN).
     */
    fun invalidate(messageId: String) {
        val sanitizedId = messageId.trim()
        if (sanitizedId.isEmpty()) return
        synchronized(cacheLock) {
            urlCache.remove(sanitizedId)
        }
        safeLogDebug("Invalidated cached CDN URL for messageId=$sanitizedId")
    }

    private fun getCachedEntry(messageId: String): CachedUrl? {
        synchronized(cacheLock) {
            val cached = urlCache[messageId] ?: return null
            if (clock() - cached.timestampMs > CACHE_TTL_MS) {
                urlCache.remove(messageId)
                return null
            }
            return cached
        }
    }

    private fun putCachedEntry(
        messageId: String,
        url: String,
        sizeBytes: Long?,
        mimeType: String?
    ) {
        synchronized(cacheLock) {
            urlCache[messageId] = CachedUrl(
                url = url,
                timestampMs = clock(),
                sizeBytes = sizeBytes,
                mimeType = mimeType
            )
        }
    }

    private fun isSupportedHttpUrl(url: String): Boolean {
        return url.startsWith("http://") || url.startsWith("https://")
    }

    private fun isTokenExpiredError(httpCode: Int, fbErrorCode: Int?): Boolean {
        return httpCode == 401 ||
            httpCode == 403 ||
            (httpCode == 400 && fbErrorCode == FB_OAUTH_TOKEN_ERROR_CODE) ||
            fbErrorCode == FB_OAUTH_TOKEN_ERROR_CODE
    }

    private fun parseGraphApiError(rawBody: String?): GraphApiError? {
        if (rawBody.isNullOrBlank()) return null
        return try {
            gson.fromJson(rawBody, GraphApiErrorResponse::class.java)?.error
        } catch (_: Exception) {
            null
        }
    }

    private fun safeLogDebug(message: String) {
        try {
            Log.d(TAG, message)
        } catch (_: RuntimeException) {
            // Unmocked android.util.Log in plain JVM unit tests
        }
    }

    private fun safeLogWarn(message: String) {
        try {
            Log.w(TAG, message)
        } catch (_: RuntimeException) {
            // Unmocked android.util.Log in plain JVM unit tests
        }
    }

    private fun safeLogError(message: String) {
        try {
            Log.e(TAG, message)
        } catch (_: RuntimeException) {
            // Unmocked android.util.Log in plain JVM unit tests
        }
    }

    private data class CachedUrl(
        val url: String,
        val timestampMs: Long,
        val sizeBytes: Long? = null,
        val mimeType: String? = null
    )
}
