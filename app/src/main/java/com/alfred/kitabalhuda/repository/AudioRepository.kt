package com.alfred.kitabalhuda.repository

import com.alfred.kitabalhuda.database.dao.AudioDao
import com.alfred.kitabalhuda.database.entity.AudioEntity
import kotlinx.coroutines.flow.Flow

class AudioRepository(private val audioDao: AudioDao) {

    suspend fun getAudioForSurahAndReciter(reciteurId: Int, sourateNumber: Int): AudioEntity? {
        return audioDao.getAudioForSurahAndReciter(reciteurId, sourateNumber)
    }

    fun getAudiosByReciteur(reciteurId: Int): Flow<List<AudioEntity>> {
        return audioDao.getAudiosByReciteur(reciteurId)
    }

    suspend fun getAudiosByReciteurDirect(reciteurId: Int): List<AudioEntity> {
        return audioDao.getAudiosByReciteurDirect(reciteurId)
    }

    suspend fun getAudioPartsForSurah(reciteurId: Int, sourateNumber: Int): List<AudioEntity> {
        return audioDao.getAudioPartsForSurah(reciteurId, sourateNumber)
    }
}
