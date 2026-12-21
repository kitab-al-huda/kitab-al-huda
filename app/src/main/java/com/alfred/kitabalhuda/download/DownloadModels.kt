package com.alfred.kitabalhuda.download

import com.alfred.kitabalhuda.database.dao.AudioDao
import com.alfred.kitabalhuda.database.entity.AudioEntity
import com.alfred.kitabalhuda.database.entity.ReciteurEntity
import com.alfred.kitabalhuda.database.entity.SourateEntity

data class SurahDownloadKey(
    val reciteurId: Int,
    val sourateNumero: Int
)

enum class DownloadErrorType {
    NO_INTERNET,
    WIFI_ONLY_BLOCKED,
    AUTH_EXPIRED,
    NOT_FOUND,
    STORAGE_FULL,
    SERVER_ERROR,
    CANCELLED
}

sealed class SurahDownloadStatus {
    data object Idle : SurahDownloadStatus()
    data object Queued : SurahDownloadStatus()
    data class Downloading(
        val progress: Float,
        val bytesDownloaded: Long,
        val totalBytes: Long
    ) : SurahDownloadStatus()
    data class Downloaded(val sizeBytes: Long) : SurahDownloadStatus()
    data class Failed(val errorType: DownloadErrorType) : SurahDownloadStatus()
}

sealed class DownloadEvent {
    data class Error(
        val key: SurahDownloadKey?,
        val errorType: DownloadErrorType
    ) : DownloadEvent()
}

sealed class EnqueueResult {
    data class Started(val count: Int) : EnqueueResult()
    data object AlreadyDownloaded : EnqueueResult()
    data object BlockedByWifiOnly : EnqueueResult()
    data object NoInternet : EnqueueResult()
    data object NothingToDownload : EnqueueResult()
}

data class ActiveDownloadsSummary(
    val isActive: Boolean = false,
    val activeReciterId: Int = -1,
    val currentSurahName: String = "",
    val currentReciterName: String = "",
    val currentProgress: Float = 0f,
    val completedInBatch: Int = 0,
    val totalInBatch: Int = 0,
    val queuedCount: Int = 0
)

data class DownloadedSurahEntry(
    val sourate: SourateEntity,
    val reciteur: ReciteurEntity,
    val parts: List<AudioEntity>,
    val totalSizeBytes: Long
)

data class DownloadedReciterGroup(
    val reciteur: ReciteurEntity,
    val surahs: List<DownloadedSurahEntry>,
    val totalSizeBytes: Long
)

/**
 * Groups flat downloaded [AudioDao.DownloadedAudioRecord] rows by reciter and surah.
 * Excludes any surah that has a missing/0-byte file on disk or is missing expected parts
 * when [allPartsCountByKey] is provided.
 */
fun groupDownloadedRecords(
    records: List<AudioDao.DownloadedAudioRecord>,
    fileSizeProvider: (String) -> Long,
    allPartsCountByKey: Map<SurahDownloadKey, Int>? = null
): List<DownloadedReciterGroup> {
    if (records.isEmpty()) return emptyList()

    val recordsBySurah = LinkedHashMap<SurahDownloadKey, MutableList<AudioDao.DownloadedAudioRecord>>()
    for (record in records) {
        val key = SurahDownloadKey(
            reciteurId = record.audio.reciteurId,
            sourateNumero = record.audio.sourateNumero
        )
        recordsBySurah.getOrPut(key) { mutableListOf() }.add(record)
    }

    val entriesByReciter = LinkedHashMap<Int, Pair<ReciteurEntity, MutableList<DownloadedSurahEntry>>>()
    for ((key, surahRecords) in recordsBySurah) {
        val expectedParts = allPartsCountByKey?.get(key)
        if (expectedParts != null && surahRecords.size < expectedParts) {
            continue
        }

        val sortedRecords = surahRecords.sortedBy { it.audio.partNumber }
        var totalSize = 0L
        var allPartsValid = true
        for (record in sortedRecords) {
            val localPath = record.audio.pathLocal
            val size = if (localPath.isNullOrBlank()) 0L else fileSizeProvider(localPath)
            if (size <= 0L) {
                allPartsValid = false
                break
            }
            totalSize += size
        }
        if (!allPartsValid) continue

        val first = sortedRecords.first()
        val entry = DownloadedSurahEntry(
            sourate = first.sourate,
            reciteur = first.reciteur,
            parts = sortedRecords.map { it.audio },
            totalSizeBytes = totalSize
        )
        val group = entriesByReciter.getOrPut(first.reciteur.id) {
            first.reciteur to mutableListOf()
        }
        group.second.add(entry)
    }

    return entriesByReciter.values.map { (reciteur, surahs) ->
        val sortedSurahs = surahs.sortedBy { it.sourate.numero }
        DownloadedReciterGroup(
            reciteur = reciteur,
            surahs = sortedSurahs,
            totalSizeBytes = sortedSurahs.sumOf { it.totalSizeBytes }
        )
    }
}
