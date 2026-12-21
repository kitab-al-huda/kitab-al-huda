package com.alfred.kitabalhuda.service

import kotlinx.coroutines.CancellationException
import java.io.File

/**
 * Pure, testable local-first resolver used by [AudioPlayerService] before falling back
 * to remote streaming (`messenger://` resolution or direct HTTP(S) URL).
 */
class OfflineUriResolver(
    private val lookupByFbMessageId: suspend (String) -> List<String>,
    private val lookupByUrlWeb: suspend (String) -> List<String>,
    private val fileValidator: (String) -> Boolean = { path ->
        val file = File(path)
        file.isFile && file.length() > 0L
    }
) {

    suspend fun resolveLocalPath(uriString: String?): String? {
        if (uriString.isNullOrBlank()) return null

        val candidatePaths = try {
            val messageId = AudioPlayerService.extractMessengerMessageId(uriString)
            if (messageId != null) {
                lookupByFbMessageId(messageId)
            } else if (uriString.startsWith("http://", ignoreCase = true) ||
                uriString.startsWith("https://", ignoreCase = true)
            ) {
                lookupByUrlWeb(uriString)
            } else {
                emptyList()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return null
        }

        for (candidatePath in candidatePaths) {
            if (candidatePath.isBlank()) continue
            val isValid = try {
                fileValidator(candidatePath)
            } catch (_: Exception) {
                false
            }
            if (isValid) return candidatePath
        }
        return null
    }
}
