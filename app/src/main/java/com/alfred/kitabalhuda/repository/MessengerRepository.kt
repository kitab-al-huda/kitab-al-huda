package com.alfred.kitabalhuda.repository

import android.content.Context
import android.util.Log
import com.alfred.kitabalhuda.BuildConfig
import com.alfred.kitabalhuda.network.FacebookApiService
import com.alfred.kitabalhuda.network.GraphApiError
import com.alfred.kitabalhuda.network.GraphApiErrorResponse
import com.alfred.kitabalhuda.utils.CryptoUtils
import com.google.gson.Gson
import kotlinx.coroutines.CancellationException
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit

/**
 * Typed outcome of resolving a Messenger attachment ID into a temporary CDN URL.
 */
sealed class AudioResolutionResult {
    data class Success(val url: String) : AudioResolutionResult()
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
        private const val NETWORK_TIMEOUT_SECONDS = 10L
        private const val FB_OAUTH_TOKEN_ERROR_CODE = 190

        @Volatile
        private var INSTANCE: MessengerRepository? = null

        fun getInstance(context: Context): MessengerRepository {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: createDefault(context.applicationContext).also {
                    INSTANCE = it
                }
            }
        }

        private fun createDefault(appContext: Context): MessengerRepository {
            val baseUrl = CryptoUtils.decrypt(BuildConfig.API_ENDPOINT_BASE, appContext)
            val accessToken = CryptoUtils.decrypt(BuildConfig.API_AUTH_SIGNATURE, appContext)

            val okHttpClient = OkHttpClient.Builder()
                .connectTimeout(NETWORK_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .readTimeout(NETWORK_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .build()

            val retrofit = Retrofit.Builder()
                .baseUrl(baseUrl)
                .client(okHttpClient)
                .addConverterFactory(GsonConverterFactory.create())
                .build()

            val service = retrofit.create(FacebookApiService::class.java)
            return MessengerRepository(
                apiService = service,
                accessTokenProvider = { accessToken }
            )
        }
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
            val cachedUrl = getCachedUrl(sanitizedId)
            if (cachedUrl != null) {
                safeLogDebug("Cache hit for messageId=$sanitizedId")
                return AudioResolutionResult.Success(cachedUrl)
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
                    putCachedUrl(sanitizedId, cdnUrl)
                    safeLogDebug("Resolved audio attachment for messageId=$sanitizedId")
                    AudioResolutionResult.Success(cdnUrl)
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

    private fun getCachedUrl(messageId: String): String? {
        synchronized(cacheLock) {
            val cached = urlCache[messageId] ?: return null
            if (clock() - cached.timestampMs > CACHE_TTL_MS) {
                urlCache.remove(messageId)
                return null
            }
            return cached.url
        }
    }

    private fun putCachedUrl(messageId: String, url: String) {
        synchronized(cacheLock) {
            urlCache[messageId] = CachedUrl(url = url, timestampMs = clock())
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
        val timestampMs: Long
    )
}
