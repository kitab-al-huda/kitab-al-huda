package com.alfred.kitabalhuda.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import com.alfred.kitabalhuda.database.entity.ReciteurEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface ReciteurDao {
    @Query("SELECT * FROM reciteurs ORDER BY isZeroRated DESC, id ASC")
    fun getAllReciteurs(): Flow<List<ReciteurEntity>>

    @Query("SELECT * FROM reciteurs WHERE id = :id")
    suspend fun getReciteurById(id: Int): ReciteurEntity?

    @Upsert
    suspend fun insertAll(reciteurs: List<ReciteurEntity>)

    @Upsert
    suspend fun upsert(reciteur: ReciteurEntity)

    @Query("UPDATE reciteurs SET manifestVersion = :manifestVersion WHERE id = :id")
    suspend fun updateManifestVersion(id: Int, manifestVersion: Int)
}
