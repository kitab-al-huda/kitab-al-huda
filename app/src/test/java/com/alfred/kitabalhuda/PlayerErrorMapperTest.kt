package com.alfred.kitabalhuda

import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.datasource.DataSourceException
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import com.alfred.kitabalhuda.repository.AudioResolutionResult
import com.alfred.kitabalhuda.service.AudioPlayerService
import com.alfred.kitabalhuda.service.MessengerLoadErrorHandlingPolicy
import com.alfred.kitabalhuda.ui.player.PlayerErrorMapper
import com.alfred.kitabalhuda.ui.player.PlayerUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException

class PlayerErrorMapperTest {

    @Test
    fun map_networkConnectionFailed_returnsNoInternetAndRetryable() {
        val mapped = PlayerErrorMapper.map(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED)
        assertEquals(R.string.error_audio_no_internet, mapped.messageResId)
        assertTrue(mapped.isRetryable)
    }

    @Test
    fun map_timeoutCodes_returnTimeoutAndRetryable() {
        val ioTimeout = PlayerErrorMapper.map(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT)
        assertEquals(R.string.error_audio_timeout, ioTimeout.messageResId)
        assertTrue(ioTimeout.isRetryable)

        val genericTimeout = PlayerErrorMapper.map(PlaybackException.ERROR_CODE_TIMEOUT)
        assertEquals(R.string.error_audio_timeout, genericTimeout.messageResId)
        assertTrue(genericTimeout.isRetryable)
    }

    @Test
    fun map_authenticationExpired_returnsAuthExpiredAndNotRetryable() {
        val mapped = PlayerErrorMapper.map(PlaybackException.ERROR_CODE_AUTHENTICATION_EXPIRED)
        assertEquals(R.string.error_audio_auth_expired, mapped.messageResId)
        assertFalse(mapped.isRetryable)
    }

    @Test
    fun map_fileNotFound_returnsNotFoundAndNotRetryable() {
        val mapped = PlayerErrorMapper.map(PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND)
        assertEquals(R.string.error_audio_not_found, mapped.messageResId)
        assertFalse(mapped.isRetryable)
    }

    @Test
    fun map_badHttpStatusAndIoServerCodes_returnServerErrorAndRetryable() {
        val serverCodes = listOf(
            PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
            PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
            PlaybackException.ERROR_CODE_IO_CLEARTEXT_NOT_PERMITTED,
            PlaybackException.ERROR_CODE_IO_INVALID_HTTP_CONTENT_TYPE,
            PlaybackException.ERROR_CODE_IO_NO_PERMISSION,
            PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE
        )
        for (code in serverCodes) {
            val mapped = PlayerErrorMapper.map(code)
            assertEquals("Expected server error string for code $code", R.string.error_audio_server, mapped.messageResId)
            assertTrue("Expected retryable for code $code", mapped.isRetryable)
        }
    }

    @Test
    fun map_unspecifiedOrUnknownCode_returnsGenericAndRetryable() {
        val unspecified = PlayerErrorMapper.map(PlaybackException.ERROR_CODE_UNSPECIFIED)
        assertEquals(R.string.error_audio_generic, unspecified.messageResId)
        assertTrue(unspecified.isRetryable)

        val unknown = PlayerErrorMapper.map(999_999)
        assertEquals(R.string.error_audio_generic, unknown.messageResId)
        assertTrue(unknown.isRetryable)
    }

    @Test
    fun audioPlayerService_toDataSourceException_mapsEveryResolutionFailureToStandardMedia3Code() {
        assertEquals(
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            AudioPlayerService.toDataSourceException(AudioResolutionResult.NetworkError).reason
        )
        assertEquals(
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
            AudioPlayerService.toDataSourceException(AudioResolutionResult.Timeout).reason
        )
        assertEquals(
            PlaybackException.ERROR_CODE_AUTHENTICATION_EXPIRED,
            AudioPlayerService.toDataSourceException(AudioResolutionResult.TokenExpired(400, 190)).reason
        )
        assertEquals(
            PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND,
            AudioPlayerService.toDataSourceException(AudioResolutionResult.AttachmentMissing).reason
        )
        assertEquals(
            PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
            AudioPlayerService.toDataSourceException(AudioResolutionResult.ServerError(500)).reason
        )
    }

    @Test
    fun audioPlayerService_extractMessengerMessageId_handlesValidSpecialAndBlankUris() {
        assertEquals("m_IYQwk4Vv0h", AudioPlayerService.extractMessengerMessageId("messenger://m_IYQwk4Vv0h"))
        assertEquals("mid.\$cAA123_abc", AudioPlayerService.extractMessengerMessageId("messenger://mid.\$cAA123_abc"))
        assertEquals("m_slash", AudioPlayerService.extractMessengerMessageId("messenger:///m_slash"))
        assertNull(AudioPlayerService.extractMessengerMessageId("messenger://"))
        assertNull(AudioPlayerService.extractMessengerMessageId("messenger://   "))
        assertNull(AudioPlayerService.extractMessengerMessageId("https://example.com/audio.mp3"))
        assertNull(AudioPlayerService.extractMessengerMessageId(null))
    }

    @Test
    fun loadErrorHandlingPolicy_failsFastOnAuthExpiredAndFileNotFoundButRetriesTransientErrors() {
        val policy = MessengerLoadErrorHandlingPolicy()
        val dummyMediaLoad = MediaLoadData(C.DATA_TYPE_MEDIA)
        val loadErrorInfoCtor = LoadErrorHandlingPolicy.LoadErrorInfo::class.java.getConstructor(
            LoadEventInfo::class.java,
            MediaLoadData::class.java,
            IOException::class.java,
            Int::class.javaPrimitiveType
        )

        fun retryDelayFor(exception: IOException): Long {
            val info = loadErrorInfoCtor.newInstance(null, dummyMediaLoad, exception, 1)
            return policy.getRetryDelayMsFor(info)
        }

        // Fail fast (no retry storm)
        assertEquals(
            C.TIME_UNSET,
            retryDelayFor(DataSourceException(PlaybackException.ERROR_CODE_AUTHENTICATION_EXPIRED))
        )
        assertEquals(
            C.TIME_UNSET,
            retryDelayFor(DataSourceException(PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND))
        )

        // Retryable transient errors
        assertNotEquals(
            C.TIME_UNSET,
            retryDelayFor(DataSourceException(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED))
        )
        assertNotEquals(
            C.TIME_UNSET,
            retryDelayFor(DataSourceException(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT))
        )
        assertNotEquals(
            C.TIME_UNSET,
            retryDelayFor(DataSourceException(PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS))
        )
    }

    @Test
    fun playerUiStateError_preservesMetadataAndRetryability() {
        val err = PlayerUiState.Error(
            message = "تعذر الاتصال بالإنترنت.",
            title = "سورة الفاتحة",
            artist = "مشاري العفاسي",
            isRetryable = true
        )
        assertEquals("تعذر الاتصال بالإنترنت.", err.message)
        assertEquals("سورة الفاتحة", err.title)
        assertEquals("مشاري العفاسي", err.artist)
        assertTrue(err.isRetryable)
        assertEquals("RETRY_WITH_REFRESH", AudioPlayerService.COMMAND_RETRY_WITH_REFRESH)
    }

    @Test
    fun arabicErrorStringsInStringsXml_containNoLatinText() {
        val candidates = listOf(
            File("src/main/res/values/strings.xml"),
            File("app/src/main/res/values/strings.xml")
        )
        val stringsFile = candidates.firstOrNull { it.exists() }
        assertTrue("strings.xml must exist", stringsFile != null)

        val content = stringsFile!!.readText()
        val requiredKeys = listOf(
            "retry",
            "error_audio_no_internet",
            "error_audio_timeout",
            "error_audio_auth_expired",
            "error_audio_not_found",
            "error_audio_server",
            "error_audio_generic",
            "downloads_title",
            "download_surah",
            "download_all",
            "download_playlist",
            "downloaded_badge",
            "downloaded_all_badge",
            "downloading_progress",
            "downloading_short",
            "download_queued",
            "download_cancel",
            "download_cancel_all",
            "download_retry",
            "download_delete",
            "download_delete_all",
            "download_delete_surah_title",
            "download_delete_surah_message",
            "download_delete_reciter_title",
            "download_delete_reciter_message",
            "download_delete_all_title",
            "download_delete_all_message",
            "download_all_confirm_title",
            "download_all_confirm_message",
            "download_all_confirm_cellular_warning",
            "download_playlist_confirm_title",
            "download_playlist_confirm_message",
            "download_playlist_confirm_cellular_warning",
            "download_confirm_button",
            "download_empty_title",
            "download_empty_subtitle",
            "download_storage_summary",
            "download_total_storage",
            "download_storage_empty",
            "download_wifi_only_title",
            "download_wifi_only_subtitle",
            "download_active_banner_title",
            "download_active_banner_queue",
            "download_play_offline",
            "download_expand_reciter",
            "download_collapse_reciter",
            "download_started_toast",
            "download_batch_started_toast",
            "download_already_all_downloaded",
            "download_deleted_toast",
            "download_error_no_internet",
            "download_error_wifi_only",
            "download_error_auth_expired",
            "download_error_not_found",
            "download_error_storage_full",
            "download_error_server",
            "download_notification_channel_name",
            "download_notification_channel_desc",
            "download_notification_title",
            "download_notification_queue",
            "download_notification_preparing",
            "download_cd_idle",
            "download_cd_queued",
            "download_cd_downloading",
            "download_cd_downloaded",
            "download_cd_failed",
            "settings_downloads_section",
            "settings_clear_downloads_title",
            "move_up",
            "move_down"
        )
        val placeholderRegex = Regex("""%(\d+\$)?[sd]""")
        val latinRegex = Regex("[A-Za-z]")
        for (key in requiredKeys) {
            val match = Regex("""<string name="$key">([^<]+)</string>""").find(content)
            assertTrue("Missing string resource '$key'", match != null)
            val value = match!!.groupValues[1]
            val withoutPlaceholders = placeholderRegex.replace(value, "")
            assertFalse(
                "String '$key' must be Arabic-only (no Latin text): $value",
                latinRegex.containsMatchIn(withoutPlaceholders)
            )
            assertTrue("String '$key' must not be blank", value.isNotBlank())
        }
    }
}
