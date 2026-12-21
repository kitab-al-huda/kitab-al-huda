package com.alfred.kitabalhuda.ui.player

import androidx.annotation.StringRes
import androidx.media3.common.PlaybackException
import com.alfred.kitabalhuda.R

sealed class PlayerUiState {
    object Idle : PlayerUiState()
    object Loading : PlayerUiState()
    data class Playing(
        val title: String,
        val fullTitle: String,
        val artist: String,
        val shuffleModeEnabled: Boolean = false,
        val mediaId: String? = null,
        val surahNumber: Int = -1,
        val reciterId: Int = -1
    ) : PlayerUiState()
    data class Paused(
        val title: String,
        val fullTitle: String,
        val artist: String,
        val shuffleModeEnabled: Boolean = false,
        val mediaId: String? = null,
        val surahNumber: Int = -1,
        val reciterId: Int = -1
    ) : PlayerUiState()
    data class Error(
        val message: String,
        val title: String = "",
        val artist: String = "",
        val isRetryable: Boolean = true
    ) : PlayerUiState()
}

data class PlayerProgress(
    val currentPositionMs: Long,
    val totalDurationMs: Long
)

data class MappedPlaybackError(
    @StringRes val messageResId: Int,
    val isRetryable: Boolean
)

/**
 * Maps Media3 [PlaybackException] error codes (which survive MediaController IPC and R8)
 * to localized Arabic string resources and retryability metadata.
 */
object PlayerErrorMapper {

    fun map(errorCode: Int): MappedPlaybackError = when (errorCode) {
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ->
            MappedPlaybackError(R.string.error_audio_no_internet, isRetryable = true)

        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
        PlaybackException.ERROR_CODE_TIMEOUT ->
            MappedPlaybackError(R.string.error_audio_timeout, isRetryable = true)

        PlaybackException.ERROR_CODE_AUTHENTICATION_EXPIRED ->
            MappedPlaybackError(R.string.error_audio_auth_expired, isRetryable = false)

        PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND ->
            MappedPlaybackError(R.string.error_audio_not_found, isRetryable = false)

        PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
        PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
        PlaybackException.ERROR_CODE_IO_CLEARTEXT_NOT_PERMITTED,
        PlaybackException.ERROR_CODE_IO_INVALID_HTTP_CONTENT_TYPE,
        PlaybackException.ERROR_CODE_IO_NO_PERMISSION,
        PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE ->
            MappedPlaybackError(R.string.error_audio_server, isRetryable = true)

        else ->
            MappedPlaybackError(R.string.error_audio_generic, isRetryable = true)
    }

    fun map(error: PlaybackException): MappedPlaybackError = map(error.errorCode)
}
