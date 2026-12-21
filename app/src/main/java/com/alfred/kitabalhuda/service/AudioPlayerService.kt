package com.alfred.kitabalhuda.service

import android.annotation.SuppressLint
import android.net.Uri
import android.os.Bundle
import android.os.CountDownTimer
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.alfred.kitabalhuda.R
import com.alfred.kitabalhuda.database.dao.AudioDao
import com.alfred.kitabalhuda.repository.AudioResolutionResult
import com.alfred.kitabalhuda.repository.MessengerRepository
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.koin.android.ext.android.inject
import java.io.File
import java.util.concurrent.ConcurrentHashMap

@SuppressLint("UnsafeOptInUsageError")
@OptIn(UnstableApi::class)
class AudioPlayerService : MediaLibraryService() {

    private lateinit var player: ExoPlayer
    private lateinit var mediaSession: MediaLibrarySession
    private val messengerRepository: MessengerRepository by inject()
    private val audioDao: AudioDao by inject()
    private val offlineUriResolver: OfflineUriResolver by lazy {
        OfflineUriResolver(
            lookupByFbMessageId = { messageId -> audioDao.getLocalPathsByFbMessageId(messageId) },
            lookupByUrlWeb = { urlWeb -> audioDao.getLocalPathsByUrlWeb(urlWeb) }
        )
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val servedLocalPaths = ConcurrentHashMap<String, String>()
    @Volatile
    private var isDestroyed = false

    private val handler = Handler(Looper.getMainLooper())
    private var sleepTimerRunnable: Runnable? = null
    private var fadeOutTimer: CountDownTimer? = null

    companion object {
        private const val TAG = "AudioPlayerService"
        private const val RESOLUTION_TIMEOUT_MS = 10_000L
        internal val EXPIRED_CDN_HTTP_CODES = setOf(403, 410)

        const val COMMAND_START_SLEEP_TIMER = "START_SLEEP_TIMER"
        const val COMMAND_STOP_SLEEP_TIMER = "STOP_SLEEP_TIMER"
        const val COMMAND_RETRY_WITH_REFRESH = "RETRY_WITH_REFRESH"
        const val EXTRA_MINUTES = "EXTRA_MINUTES"
        const val MESSENGER_URI_SCHEME = "messenger://"

        internal fun extractMessengerMessageId(uriString: String?): String? {
            if (uriString == null || !uriString.startsWith(MESSENGER_URI_SCHEME)) return null
            return uriString.removePrefix(MESSENGER_URI_SCHEME)
                .removePrefix("/")
                .trim()
                .takeIf { it.isNotEmpty() }
        }

        internal fun isCorruptLocalFileError(errorCode: Int): Boolean {
            return when (errorCode) {
                PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
                PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
                PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED,
                PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED,
                PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND,
                PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE,
                PlaybackException.ERROR_CODE_DECODING_FAILED,
                PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
                PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES -> true
                else -> false
            }
        }

        internal fun toDataSourceException(result: AudioResolutionResult): DataSourceException {
            return when (result) {
                is AudioResolutionResult.NetworkError -> DataSourceException(
                    "Network unavailable while resolving audio",
                    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED
                )
                is AudioResolutionResult.Timeout -> DataSourceException(
                    "Timed out while resolving audio",
                    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT
                )
                is AudioResolutionResult.TokenExpired -> DataSourceException(
                    "Audio authentication expired (http=${result.httpCode}, fb=${result.fbErrorCode})",
                    PlaybackException.ERROR_CODE_AUTHENTICATION_EXPIRED
                )
                is AudioResolutionResult.AttachmentMissing -> DataSourceException(
                    "Audio attachment missing or invalid",
                    PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND
                )
                is AudioResolutionResult.ServerError -> DataSourceException(
                    "Audio server error (http=${result.httpCode})",
                    PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS
                )
                is AudioResolutionResult.Success -> throw IllegalArgumentException(
                    "Success result cannot be converted to DataSourceException"
                )
            }
        }
    }

    override fun onCreate() {
        super.onCreate()

        val defaultDataSourceFactory = DefaultDataSource.Factory(this)
        val resolvingDataSourceFactory = ResolvingDataSource.Factory(
            defaultDataSourceFactory
        ) { dataSpec ->
            val uri = dataSpec.uri
            val uriString = uri.toString()

            // Local-first offline check for both messenger:// and http(s):// streams
            val localPath = runBlocking {
                withContext(Dispatchers.IO) {
                    offlineUriResolver.resolveLocalPath(uriString)
                }
            }
            if (localPath != null) {
                servedLocalPaths[uriString] = localPath
                Log.d(TAG, "Serving offline local file for uri scheme=${uri.scheme}")
                return@Factory dataSpec.buildUpon().setUri(Uri.fromFile(File(localPath))).build()
            } else {
                servedLocalPaths.remove(uriString)
            }

            if (uri.scheme == "messenger") {
                val messageId = extractMessengerMessageId(uri.toString())
                    ?: throw DataSourceException(
                        "Missing Messenger message ID",
                        PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND
                    )

                val resolutionResult = try {
                    runBlocking {
                        withTimeout(RESOLUTION_TIMEOUT_MS) {
                            withContext(Dispatchers.IO) {
                                messengerRepository.resolveAudio(messageId)
                            }
                        }
                    }
                } catch (e: TimeoutCancellationException) {
                    throw DataSourceException(
                        "Timed out while resolving audio",
                        e,
                        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT
                    )
                }

                when (resolutionResult) {
                    is AudioResolutionResult.Success -> {
                        Log.d(TAG, "Lazy resolved messenger audio for messageId=$messageId")
                        dataSpec.buildUpon().setUri(Uri.parse(resolutionResult.url)).build()
                    }
                    else -> throw toDataSourceException(resolutionResult)
                }
            } else {
                dataSpec
            }
        }

        val cacheHealingDataSourceFactory = CacheInvalidatingDataSource.Factory(
            delegateFactory = resolvingDataSourceFactory,
            onExpiredCdnUrl = { messageId ->
                Log.w(TAG, "Expired CDN URL detected (HTTP 403/410); invalidating cache for messageId=$messageId")
                messengerRepository.invalidate(messageId)
            }
        )

        val mediaSourceFactory = DefaultMediaSourceFactory(this)
            .setDataSourceFactory(cacheHealingDataSourceFactory)
            .setLoadErrorHandlingPolicy(MessengerLoadErrorHandlingPolicy())

        player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(mediaSourceFactory)
            .build()

        mediaSession = MediaLibrarySession.Builder(this, player, LibrarySessionCallback()).build()

        // Handle the case where Android 12+ refuses to start the foreground service
        // (e.g. when the user-gesture token has expired before Media3 calls startForeground).
        // Without this listener the exception propagates uncaught and the notification
        // never appears, even though audio playback continues.
        setListener(object : MediaSessionService.Listener {
            override fun onForegroundServiceStartNotAllowedException() {
                Log.w(
                    TAG,
                    "Foreground service start not allowed – notification may be delayed. " +
                        "Audio playback will continue without the media notification until the " +
                        "app returns to the foreground."
                )
            }
        })
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? {
        return mediaSession
    }

    override fun onDestroy() {
        isDestroyed = true
        cancelSleepTimer()
        serviceScope.cancel()
        servedLocalPaths.clear()
        mediaSession.release()
        player.release()
        super.onDestroy()
    }

    private fun retryCurrentItemWithRefresh() {
        val currentItem = player.currentMediaItem
        val currentUri = currentItem?.localConfiguration?.uri?.toString()
            ?: currentItem?.mediaId
        val playerError = player.playerError
        val messageId = extractMessengerMessageId(currentUri)
        val servedLocalPath = if (!currentUri.isNullOrBlank()) servedLocalPaths[currentUri] else null

        if (playerError != null &&
            !currentUri.isNullOrBlank() &&
            servedLocalPath != null &&
            isCorruptLocalFileError(playerError.errorCode)
        ) {
            servedLocalPaths.remove(currentUri, servedLocalPath)
            messageId?.let { messengerRepository.invalidate(it) }
            serviceScope.launch {
                runCatching {
                    val file = File(servedLocalPath)
                    if (file.exists()) {
                        file.delete()
                    }
                    audioDao.clearLocalPathByPath(servedLocalPath)
                }
                handler.post {
                    if (!isDestroyed) {
                        player.prepare()
                        player.play()
                    }
                }
            }
            return
        }

        messageId?.let { messengerRepository.invalidate(it) }
        player.prepare()
        player.play()
    }

    private fun startSleepTimer(minutes: Int) {
        cancelSleepTimer()
        if (minutes <= 0) return

        val delayMillis = minutes * 60 * 1000L
        sleepTimerRunnable = Runnable {
            fadeOutAndStop()
        }
        handler.postDelayed(sleepTimerRunnable!!, delayMillis)
    }

    private fun cancelSleepTimer() {
        sleepTimerRunnable?.let { handler.removeCallbacks(it) }
        sleepTimerRunnable = null
        fadeOutTimer?.cancel()
        fadeOutTimer = null
    }

    private fun fadeOutAndStop() {
        // Simple fade out
        val startVolume = player.volume
        val steps = 20
        val fadeDuration = 3000L
        val stepDelay = fadeDuration / steps

        fadeOutTimer?.cancel()
        val timer = object : CountDownTimer(fadeDuration, stepDelay) {
            override fun onTick(millisUntilFinished: Long) {
                try {
                    player.volume = startVolume * (millisUntilFinished.toFloat() / fadeDuration)
                } catch (e: Exception) {
                    Log.e(TAG, "Error during fadeOut tick", e)
                }
            }

            override fun onFinish() {
                try {
                    player.pause()
                    player.volume = startVolume // Reset volume for next play
                } catch (e: Exception) {
                    Log.e(TAG, "Error during fadeOut finish", e)
                }
            }
        }
        fadeOutTimer = timer
        timer.start()
    }

    private inner class LibrarySessionCallback : MediaLibrarySession.Callback {
        override fun onConnect(
            session: MediaSession,
            controller: MediaSession.ControllerInfo
        ): MediaSession.ConnectionResult {
            val sessionCommands = MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon()
                .add(SessionCommand(COMMAND_START_SLEEP_TIMER, Bundle.EMPTY))
                .add(SessionCommand(COMMAND_STOP_SLEEP_TIMER, Bundle.EMPTY))
                .add(SessionCommand(COMMAND_RETRY_WITH_REFRESH, Bundle.EMPTY))
                .build()
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                .setAvailableSessionCommands(sessionCommands)
                .build()
        }

        override fun onGetLibraryRoot(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            params: LibraryParams?
        ): ListenableFuture<LibraryResult<MediaItem>> {
            val rootItem = MediaItem.Builder()
                .setMediaId("ROOT_ID")
                .setMediaMetadata(
                    MediaMetadata.Builder()
                        .setIsPlayable(false)
                        .setIsBrowsable(true)
                        .setFolderType(MediaMetadata.FOLDER_TYPE_MIXED)
                        .setTitle(applicationContext.getString(R.string.app_name))
                        .build()
                )
                .build()
            return Futures.immediateFuture(LibraryResult.ofItem(rootItem, params))
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle
        ): ListenableFuture<SessionResult> {
            when (customCommand.customAction) {
                COMMAND_START_SLEEP_TIMER -> {
                    val minutes = args.getInt(EXTRA_MINUTES, 0)
                    startSleepTimer(minutes)
                }
                COMMAND_STOP_SLEEP_TIMER -> {
                    cancelSleepTimer()
                }
                COMMAND_RETRY_WITH_REFRESH -> {
                    retryCurrentItemWithRefresh()
                }
            }
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }

        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>
        ): ListenableFuture<MutableList<MediaItem>> {
            // Lazy Loading: on conserve l'URI messenger:// tel quel.
            // Il sera résolu juste avant la lecture par le ResolvingDataSource.
            val updatedMediaItems = mediaItems.map { item ->
                val mediaId = item.mediaId
                if (mediaId.startsWith(MESSENGER_URI_SCHEME)) {
                    item.buildUpon().setUri(Uri.parse(mediaId)).build()
                } else {
                    item.buildUpon().setUri(mediaId).build()
                }
            }.toMutableList()

            return Futures.immediateFuture(updatedMediaItems)
        }
    }
}

/**
 * Custom [LoadErrorHandlingPolicy] that fails fast without retry storms on
 * non-recoverable resolution errors (expired auth token or missing attachment),
 * while allowing Media3's standard retry for transient I/O and expired CDN URLs.
 */
@UnstableApi
internal class MessengerLoadErrorHandlingPolicy : DefaultLoadErrorHandlingPolicy() {
    override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Long {
        val exception = loadErrorInfo.exception
        if (exception is DataSourceException &&
            (exception.reason == PlaybackException.ERROR_CODE_AUTHENTICATION_EXPIRED ||
                exception.reason == PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND)
        ) {
            return C.TIME_UNSET
        }
        return super.getRetryDelayMsFor(loadErrorInfo)
    }
}

/**
 * [DataSource] decorator around [ResolvingDataSource] that watches for expired
 * Facebook CDN URLs (HTTP 403/410) and immediately evicts the stale cache entry
 * so ExoPlayer's automatic retry transparently fetches a fresh CDN URL.
 */
@UnstableApi
internal class CacheInvalidatingDataSource(
    private val delegate: DataSource,
    private val onExpiredCdnUrl: (String) -> Unit
) : DataSource {

    class Factory(
        private val delegateFactory: DataSource.Factory,
        private val onExpiredCdnUrl: (String) -> Unit
    ) : DataSource.Factory {
        override fun createDataSource(): DataSource {
            return CacheInvalidatingDataSource(
                delegate = delegateFactory.createDataSource(),
                onExpiredCdnUrl = onExpiredCdnUrl
            )
        }
    }

    private var currentMessageId: String? = null

    override fun addTransferListener(transferListener: TransferListener) {
        delegate.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        val messageId = AudioPlayerService.extractMessengerMessageId(dataSpec.uri.toString())
        currentMessageId = messageId
        return try {
            delegate.open(dataSpec)
        } catch (e: HttpDataSource.InvalidResponseCodeException) {
            if (messageId != null && e.responseCode in AudioPlayerService.EXPIRED_CDN_HTTP_CODES) {
                onExpiredCdnUrl(messageId)
            }
            throw e
        }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        return try {
            delegate.read(buffer, offset, length)
        } catch (e: HttpDataSource.InvalidResponseCodeException) {
            val messageId = currentMessageId
            if (messageId != null && e.responseCode in AudioPlayerService.EXPIRED_CDN_HTTP_CODES) {
                onExpiredCdnUrl(messageId)
            }
            throw e
        }
    }

    override fun getUri(): Uri? = delegate.uri

    override fun getResponseHeaders(): Map<String, List<String>> = delegate.responseHeaders

    override fun close() {
        currentMessageId = null
        delegate.close()
    }
}
