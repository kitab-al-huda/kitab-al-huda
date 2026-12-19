package com.alfred.kitabalhuda.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.alfred.kitabalhuda.database.entity.AudioEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface AudioDao {
    @Query("SELECT * FROM audios WHERE reciteurId = :reciteurId ORDER BY sourateNumero ASC, partNumber ASC")
    fun getAudiosByReciteur(reciteurId: Int): Flow<List<AudioEntity>>

    @Query("SELECT * FROM audios WHERE reciteurId = :reciteurId ORDER BY sourateNumero ASC, partNumber ASC")
    suspend fun getAudiosByReciteurDirect(reciteurId: Int): List<AudioEntity>

    @Query("SELECT * FROM audios WHERE sourateNumero = :sourateId")
    fun getAudiosBySourate(sourateId: Int): Flow<List<AudioEntity>>

    @Query("SELECT * FROM audios WHERE reciteurId = :reciteurId AND sourateNumero = :sourateNumber LIMIT 1")
    suspend fun getAudioForSurahAndReciter(reciteurId: Int, sourateNumber: Int): AudioEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(audios: List<AudioEntity>)

    @Query("SELECT * FROM audios WHERE reciteurId = :reciteurId AND sourateNumero = :sourateNumber ORDER BY partNumber ASC")
    suspend fun getAudioPartsForSurah(reciteurId: Int, sourateNumber: Int): List<AudioEntity>

    @Query(
        "SELECT * FROM audios " +
            "WHERE reciteurId = :reciteurId AND sourateNumero = :sourateNumero AND partNumber = :partNumber " +
            "LIMIT 1"
    )
    suspend fun getAudioByKey(reciteurId: Int, sourateNumero: Int, partNumber: Int): AudioEntity?

    @Query(
        "UPDATE audios " +
            "SET urlWeb = :urlWeb, fbMessageId = :fbMessageId, duree = :duree " +
            "WHERE reciteurId = :reciteurId AND sourateNumero = :sourateNumero AND partNumber = :partNumber"
    )
    suspend fun updateAudioByKey(
        reciteurId: Int,
        sourateNumero: Int,
        partNumber: Int,
        urlWeb: String,
        fbMessageId: String?,
        duree: Long
    ): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAudio(audio: AudioEntity): Long

    @Query("DELETE FROM audios WHERE reciteurId = :reciteurId AND sourateNumero = :sourateNumero AND partNumber > :maxPartNumber")
    suspend fun deleteStalePartsForSurah(reciteurId: Int, sourateNumero: Int, maxPartNumber: Int)
}
