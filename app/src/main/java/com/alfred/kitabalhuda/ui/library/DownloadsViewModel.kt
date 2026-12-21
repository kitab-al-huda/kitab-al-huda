package com.alfred.kitabalhuda.ui.library

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.alfred.kitabalhuda.R
import com.alfred.kitabalhuda.database.dao.AudioDao
import com.alfred.kitabalhuda.download.ActiveDownloadsSummary
import com.alfred.kitabalhuda.download.AudioDownloadManager
import com.alfred.kitabalhuda.download.DownloadErrorType
import com.alfred.kitabalhuda.download.DownloadEvent
import com.alfred.kitabalhuda.download.DownloadedReciterGroup
import com.alfred.kitabalhuda.download.SurahDownloadKey
import com.alfred.kitabalhuda.download.SurahDownloadStatus
import com.alfred.kitabalhuda.download.groupDownloadedRecords
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File

class DownloadsViewModel(
    private val audioDao: AudioDao,
    private val audioDownloadManager: AudioDownloadManager
) : ViewModel() {

    val reciterGroups: StateFlow<List<DownloadedReciterGroup>> = audioDao.getDownloadedTracks()
        .map { records ->
            if (records.isEmpty()) {
                emptyList()
            } else {
                val reciterIds = records.mapTo(LinkedHashSet()) { it.audio.reciteurId }
                val allPartsCountByKey = mutableMapOf<SurahDownloadKey, Int>()
                for (reciterId in reciterIds) {
                    val reciterAudios = audioDao.getAudiosByReciteurDirect(reciterId)
                    for (audio in reciterAudios) {
                        val key = SurahDownloadKey(audio.reciteurId, audio.sourateNumero)
                        allPartsCountByKey[key] = (allPartsCountByKey[key] ?: 0) + 1
                    }
                }
                groupDownloadedRecords(
                    records = records,
                    fileSizeProvider = { path ->
                        val file = File(path)
                        if (file.isFile) file.length() else 0L
                    },
                    allPartsCountByKey = allPartsCountByKey
                )
            }
        }
        .flowOn(Dispatchers.IO)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = emptyList()
        )

    val totalDownloadedSurahs: StateFlow<Int> = reciterGroups
        .map { groups -> groups.sumOf { it.surahs.size } }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = 0
        )

    val totalSizeBytes: StateFlow<Long> = reciterGroups
        .map { groups -> groups.sumOf { it.totalSizeBytes } }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = 0L
        )

    val activeSummary: StateFlow<ActiveDownloadsSummary> = audioDownloadManager.activeSummary

    val taskStates: StateFlow<Map<SurahDownloadKey, SurahDownloadStatus>> = audioDownloadManager.taskStates

    val events: SharedFlow<DownloadEvent> = audioDownloadManager.events

    fun cancelAll() {
        viewModelScope.launch {
            audioDownloadManager.cancelAll()
        }
    }

    fun deleteSurah(reciteurId: Int, sourateNumero: Int) {
        viewModelScope.launch {
            audioDownloadManager.deleteSurahDownload(reciteurId, sourateNumero)
        }
    }

    fun deleteReciter(reciteurId: Int) {
        viewModelScope.launch {
            audioDownloadManager.deleteReciterDownloads(reciteurId)
        }
    }

    fun deleteAll() {
        viewModelScope.launch {
            audioDownloadManager.deleteAllDownloads()
        }
    }
}

@StringRes
internal fun DownloadErrorType.toMessageRes(): Int? = when (this) {
    DownloadErrorType.NO_INTERNET -> R.string.download_error_no_internet
    DownloadErrorType.WIFI_ONLY_BLOCKED -> R.string.download_error_wifi_only
    DownloadErrorType.AUTH_EXPIRED -> R.string.download_error_auth_expired
    DownloadErrorType.NOT_FOUND -> R.string.download_error_not_found
    DownloadErrorType.STORAGE_FULL -> R.string.download_error_storage_full
    DownloadErrorType.SERVER_ERROR -> R.string.download_error_server
    DownloadErrorType.CANCELLED -> null
}
