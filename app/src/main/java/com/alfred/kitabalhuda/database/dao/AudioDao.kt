package com.alfred.kitabalhuda.database.dao

import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.alfred.kitabalhuda.database.entity.AudioEntity
import com.alfred.kitabalhuda.database.entity.ReciteurEntity
import com.alfred.kitabalhuda.database.entity.SourateEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface AudioDao {
    @Query("SELECT * FROM audios WHERE reciteurId = :reciteurId ORDER BY sourateNumero ASC, partNumber ASC")
    fun getAudiosByReciteur(reciteurId: Int): Flow<List<AudioEntity>>

    @Query("SELECT * FROM audios WHERE reciteurId = :reciteurId ORDER BY sourateNumero ASC, partNumber ASC")
    suspend fun getAudiosByReciteurDirect(reciteurId: Int): List<AudioEntity>

    @Query("SELECT * FROM audios WHERE sourateNumero = :sourateId")
    fun getAudiosBySourate(sourateId: Int): Flow<List<AudioEntity>>

    @Query("SELECT * FROM audios WHERE reciteurId = :reciteurId AND sourateNumero = :sourateNumber ORDER BY partNumber ASC LIMIT 1")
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

    @Query("UPDATE audios SET pathLocal = :pathLocal WHERE id = :audioId")
    suspend fun updateLocalPath(audioId: Long, pathLocal: String?)

    @Query("UPDATE audios SET pathLocal = NULL WHERE reciteurId = :reciteurId AND sourateNumero = :sourateNumero")
    suspend fun clearLocalPathForSurah(reciteurId: Int, sourateNumero: Int)

    @Query("UPDATE audios SET pathLocal = NULL WHERE reciteurId = :reciteurId")
    suspend fun clearLocalPathsForReciter(reciteurId: Int)

    @Query("UPDATE audios SET pathLocal = NULL WHERE pathLocal = :pathLocal")
    suspend fun clearLocalPathByPath(pathLocal: String)

    @Query("UPDATE audios SET pathLocal = NULL WHERE pathLocal IS NOT NULL")
    suspend fun clearAllLocalPaths()

    @Query("SELECT * FROM audios WHERE pathLocal IS NOT NULL ORDER BY reciteurId ASC, sourateNumero ASC, partNumber ASC")
    suspend fun getAllDownloadedAudiosDirect(): List<AudioEntity>

    @Query("SELECT * FROM audios WHERE id = :audioId LIMIT 1")
    suspend fun getAudioById(audioId: Long): AudioEntity?

    @Query("SELECT pathLocal FROM audios WHERE fbMessageId = :fbMessageId AND pathLocal IS NOT NULL ORDER BY id ASC")
    suspend fun getLocalPathsByFbMessageId(fbMessageId: String): List<String>

    @Query("SELECT pathLocal FROM audios WHERE urlWeb = :urlWeb AND pathLocal IS NOT NULL ORDER BY id ASC")
    suspend fun getLocalPathsByUrlWeb(urlWeb: String): List<String>

    @Query("SELECT * FROM audios WHERE reciteurId = :reciteurId AND sourateNumero = :sourateNumero AND partNumber > :maxPartNumber")
    suspend fun getStalePartsForSurah(reciteurId: Int, sourateNumero: Int, maxPartNumber: Int): List<AudioEntity>

    @Query("SELECT * FROM audios WHERE reciteurId = :reciteurId AND pathLocal IS NOT NULL ORDER BY sourateNumero ASC, partNumber ASC")
    suspend fun getDownloadedAudiosByReciteurDirect(reciteurId: Int): List<AudioEntity>

    @Transaction
    @Query("""
        SELECT
            audios.id AS audio_id,
            audios.reciteurId AS audio_reciteurId,
            audios.sourateNumero AS audio_sourateNumero,
            audios.duree AS audio_duree,
            audios.urlWeb AS audio_urlWeb,
            audios.pathLocal AS audio_pathLocal,
            audios.fbMessageId AS audio_fbMessageId,
            audios.partNumber AS audio_partNumber,
            sourates.numero AS sourate_numero,
            sourates.nomArabe AS sourate_nomArabe,
            sourates.nomPhonetique AS sourate_nomPhonetique,
            sourates.lieuRevelation AS sourate_lieuRevelation,
            sourates.nombreVersets AS sourate_nombreVersets,
            reciteurs.id AS reciteur_id,
            reciteurs.nom AS reciteur_nom,
            reciteurs.imageUrl AS reciteur_imageUrl,
            reciteurs.description AS reciteur_description,
            reciteurs.isZeroRated AS reciteur_isZeroRated,
            reciteurs.riwaya AS reciteur_riwaya,
            reciteurs.serverUrl AS reciteur_serverUrl,
            reciteurs.manifestVersion AS reciteur_manifestVersion
        FROM audios
        INNER JOIN sourates ON audios.sourateNumero = sourates.numero
        INNER JOIN reciteurs ON audios.reciteurId = reciteurs.id
        WHERE audios.pathLocal IS NOT NULL
        ORDER BY audios.reciteurId ASC, audios.sourateNumero ASC, audios.partNumber ASC
    """)
    fun getDownloadedTracks(): Flow<List<DownloadedAudioRecord>>

    data class DownloadedAudioRecord(
        @Embedded(prefix = "audio_") val audio: AudioEntity,
        @Embedded(prefix = "sourate_") val sourate: SourateEntity,
        @Embedded(prefix = "reciteur_") val reciteur: ReciteurEntity
    )
}
