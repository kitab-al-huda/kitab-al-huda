package com.alfred.kitabalhuda

import com.alfred.kitabalhuda.database.dao.AudioDao
import com.alfred.kitabalhuda.database.dao.ReciteurDao
import com.alfred.kitabalhuda.database.entity.AudioEntity
import com.alfred.kitabalhuda.database.entity.ReciteurEntity
import com.alfred.kitabalhuda.utils.CsvHelper
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BundledZeroRatedUpgradeTest {

    private class FakeReciteurDao(initial: List<ReciteurEntity> = emptyList()) : ReciteurDao {
        val rows = LinkedHashMap<Int, ReciteurEntity>().apply {
            initial.forEach { put(it.id, it) }
        }

        override fun getAllReciteurs(): Flow<List<ReciteurEntity>> = flowOf(rows.values.toList())
        override suspend fun getReciteurById(id: Int): ReciteurEntity? = rows[id]
        override suspend fun insertAll(reciteurs: List<ReciteurEntity>) {
            reciteurs.forEach { rows[it.id] = it }
        }

        override suspend fun upsert(reciteur: ReciteurEntity) {
            rows[reciteur.id] = reciteur
        }

        override suspend fun updateManifestVersion(id: Int, manifestVersion: Int) {
            rows[id]?.let { rows[id] = it.copy(manifestVersion = manifestVersion) }
        }
    }

    private class FakeAudioDao(initial: List<AudioEntity> = emptyList()) : AudioDao {
        private var nextId = (initial.maxOfOrNull { it.id } ?: 0L) + 1L
        val rows = initial.toMutableList()

        override fun getAudiosByReciteur(reciteurId: Int): Flow<List<AudioEntity>> =
            flowOf(rows.filter { it.reciteurId == reciteurId })

        override suspend fun getAudiosByReciteurDirect(reciteurId: Int): List<AudioEntity> =
            rows.filter { it.reciteurId == reciteurId }.sortedWith(compareBy({ it.sourateNumero }, { it.partNumber }))

        override fun getAudiosBySourate(sourateId: Int): Flow<List<AudioEntity>> =
            flowOf(rows.filter { it.sourateNumero == sourateId })

        override suspend fun getAudioForSurahAndReciter(reciteurId: Int, sourateNumber: Int): AudioEntity? =
            rows.firstOrNull { it.reciteurId == reciteurId && it.sourateNumero == sourateNumber }

        override suspend fun insertAll(audios: List<AudioEntity>) {
            audios.forEach { insertAudio(it) }
        }

        override suspend fun getAudioPartsForSurah(reciteurId: Int, sourateNumber: Int): List<AudioEntity> =
            rows.filter { it.reciteurId == reciteurId && it.sourateNumero == sourateNumber }
                .sortedBy { it.partNumber }

        override suspend fun getAudioByKey(reciteurId: Int, sourateNumero: Int, partNumber: Int): AudioEntity? =
            rows.firstOrNull {
                it.reciteurId == reciteurId && it.sourateNumero == sourateNumero && it.partNumber == partNumber
            }

        override suspend fun updateAudioByKey(
            reciteurId: Int,
            sourateNumero: Int,
            partNumber: Int,
            urlWeb: String,
            fbMessageId: String?,
            duree: Long
        ): Int {
            val idx = rows.indexOfFirst {
                it.reciteurId == reciteurId && it.sourateNumero == sourateNumero && it.partNumber == partNumber
            }
            if (idx < 0) return 0
            rows[idx] = rows[idx].copy(urlWeb = urlWeb, fbMessageId = fbMessageId, duree = duree)
            return 1
        }

        override suspend fun insertAudio(audio: AudioEntity): Long {
            val assignedId = if (audio.id > 0) audio.id else nextId++
            rows.add(audio.copy(id = assignedId))
            return assignedId
        }

        override suspend fun deleteStalePartsForSurah(reciteurId: Int, sourateNumero: Int, maxPartNumber: Int) {
            rows.removeAll {
                it.reciteurId == reciteurId && it.sourateNumero == sourateNumero && it.partNumber > maxPartNumber
            }
        }

        override suspend fun updateLocalPath(audioId: Long, pathLocal: String?) {
            val idx = rows.indexOfFirst { it.id == audioId }
            if (idx >= 0) rows[idx] = rows[idx].copy(pathLocal = pathLocal)
        }

        override suspend fun clearLocalPathForSurah(reciteurId: Int, sourateNumero: Int) {
            for (i in rows.indices) {
                if (rows[i].reciteurId == reciteurId && rows[i].sourateNumero == sourateNumero) {
                    rows[i] = rows[i].copy(pathLocal = null)
                }
            }
        }

        override suspend fun clearLocalPathsForReciter(reciteurId: Int) {
            for (i in rows.indices) {
                if (rows[i].reciteurId == reciteurId) {
                    rows[i] = rows[i].copy(pathLocal = null)
                }
            }
        }

        override suspend fun clearLocalPathByPath(pathLocal: String) {
            for (i in rows.indices) {
                if (rows[i].pathLocal == pathLocal) {
                    rows[i] = rows[i].copy(pathLocal = null)
                }
            }
        }

        override suspend fun clearAllLocalPaths() {
            for (i in rows.indices) {
                if (rows[i].pathLocal != null) {
                    rows[i] = rows[i].copy(pathLocal = null)
                }
            }
        }

        override suspend fun getAllDownloadedAudiosDirect(): List<AudioEntity> =
            rows.filter { it.pathLocal != null }
                .sortedWith(compareBy({ it.reciteurId }, { it.sourateNumero }, { it.partNumber }))

        override suspend fun getAudioById(audioId: Long): AudioEntity? =
            rows.firstOrNull { it.id == audioId }

        override suspend fun getLocalPathsByFbMessageId(fbMessageId: String): List<String> =
            rows.filter { it.fbMessageId == fbMessageId && it.pathLocal != null }
                .sortedBy { it.id }
                .mapNotNull { it.pathLocal }

        override suspend fun getLocalPathsByUrlWeb(urlWeb: String): List<String> =
            rows.filter { it.urlWeb == urlWeb && it.pathLocal != null }
                .sortedBy { it.id }
                .mapNotNull { it.pathLocal }

        override suspend fun getStalePartsForSurah(
            reciteurId: Int,
            sourateNumero: Int,
            maxPartNumber: Int
        ): List<AudioEntity> =
            rows.filter {
                it.reciteurId == reciteurId && it.sourateNumero == sourateNumero && it.partNumber > maxPartNumber
            }

        override suspend fun getDownloadedAudiosByReciteurDirect(reciteurId: Int): List<AudioEntity> =
            rows.filter { it.reciteurId == reciteurId && it.pathLocal != null }
                .sortedWith(compareBy({ it.sourateNumero }, { it.partNumber }))

        override fun getDownloadedTracks(): Flow<List<AudioDao.DownloadedAudioRecord>> =
            flowOf(emptyList())
    }

    @Test
    fun upgradesNewlyPromotedZeroRatedReciterInPlacePreservingAudioIds() = runBlocking {
        val oldMaher = ReciteurEntity(
            id = 5,
            nom = "ماهر المعيقلي",
            imageUrl = "",
            description = "old",
            isZeroRated = false,
            riwaya = "حفص عن عاصم",
            serverUrl = "https://server12.mp3quran.net/maher/",
            manifestVersion = 0
        )
        val existingPlaylistTrack = AudioEntity(
            id = 501L,
            reciteurId = 5,
            sourateNumero = 1,
            duree = 0L,
            urlWeb = "https://server12.mp3quran.net/maher/001.mp3",
            pathLocal = null,
            fbMessageId = null,
            partNumber = 1
        )
        val reciteurDao = FakeReciteurDao(listOf(oldMaher))
        val audioDao = FakeAudioDao(listOf(existingPlaylistTrack))

        val bundledMaher = oldMaher.copy(
            isZeroRated = true,
            serverUrl = null,
            manifestVersion = 1
        )
        val bundledTracks = listOf(
            AudioEntity(
                reciteurId = 5,
                sourateNumero = 1,
                duree = 0L,
                urlWeb = "messenger://mid.maher.1",
                pathLocal = null,
                fbMessageId = "mid.maher.1",
                partNumber = 1
            ),
            AudioEntity(
                reciteurId = 5,
                sourateNumero = 2,
                duree = 0L,
                urlWeb = "messenger://mid.maher.2",
                pathLocal = null,
                fbMessageId = "mid.maher.2",
                partNumber = 1
            )
        )

        val upgraded = CsvHelper.syncBundledZeroRatedReciters(
            reciteurDao = reciteurDao,
            audioDao = audioDao,
            bundledReciters = listOf(bundledMaher),
            loadZeroRatedAudios = { bundledTracks }
        )

        assertEquals(1, upgraded)
        val updatedReciter = reciteurDao.getReciteurById(5)!!
        assertTrue(updatedReciter.isZeroRated)
        assertEquals(1, updatedReciter.manifestVersion)

        // Existing track id=501L was updated IN-PLACE (not deleted/re-inserted)
        val surah1 = audioDao.getAudioByKey(5, 1, 1)!!
        assertEquals(501L, surah1.id)
        assertEquals("messenger://mid.maher.1", surah1.urlWeb)
        assertEquals("mid.maher.1", surah1.fbMessageId)

        // Missing surah 2 was inserted
        val surah2 = audioDao.getAudioByKey(5, 2, 1)!!
        assertEquals("mid.maher.2", surah2.fbMessageId)
    }

    @Test
    fun purgesStaleMultiPartRowsWhenUpgradingManifestVersion() = runBlocking {
        val oldAfasy = ReciteurEntity(
            id = 1,
            nom = "مشاري العفاسي",
            imageUrl = "",
            description = null,
            isZeroRated = true,
            riwaya = "حفص عن عاصم",
            serverUrl = null,
            manifestVersion = 1
        )
        val reciteurDao = FakeReciteurDao(listOf(oldAfasy))
        val audioDao = FakeAudioDao(
            listOf(
                AudioEntity(10L, 1, 2, 0L, "messenger://old.p1", null, "old.p1", 1),
                AudioEntity(11L, 1, 2, 0L, "messenger://old.p2", null, "old.p2", 2),
                AudioEntity(12L, 1, 2, 0L, "messenger://old.p3", null, "old.p3", 3)
            )
        )

        val upgraded = CsvHelper.syncBundledZeroRatedReciters(
            reciteurDao = reciteurDao,
            audioDao = audioDao,
            bundledReciters = listOf(oldAfasy.copy(manifestVersion = 2)),
            loadZeroRatedAudios = {
                listOf(AudioEntity(0L, 1, 2, 0L, "messenger://new.single", null, "new.single", 1))
            }
        )

        assertEquals(1, upgraded)
        val parts = audioDao.getAudioPartsForSurah(1, 2)
        assertEquals(1, parts.size)
        assertEquals(10L, parts[0].id)
        assertEquals("new.single", parts[0].fbMessageId)
        assertNull(audioDao.getAudioByKey(1, 2, 2))
    }

    @Test
    fun skipsLoadingCsvWhenAlreadyUpToDateOrNewerOtaManifestExists() = runBlocking {
        val otaAfasy = ReciteurEntity(
            id = 1,
            nom = "مشاري العفاسي",
            imageUrl = "",
            description = null,
            isZeroRated = true,
            riwaya = "حفص عن عاصم",
            serverUrl = null,
            manifestVersion = 3 // Newer than bundled v2
        )
        val reciteurDao = FakeReciteurDao(listOf(otaAfasy))
        val audioDao = FakeAudioDao()
        var csvLoaderCalled = false

        val upgraded = CsvHelper.syncBundledZeroRatedReciters(
            reciteurDao = reciteurDao,
            audioDao = audioDao,
            bundledReciters = listOf(otaAfasy.copy(manifestVersion = 2)),
            loadZeroRatedAudios = {
                csvLoaderCalled = true
                emptyList()
            }
        )

        assertEquals(0, upgraded)
        assertFalse("CSV assets should not be read when nothing needs upgrading", csvLoaderCalled)
        assertEquals(3, reciteurDao.getReciteurById(1)!!.manifestVersion)
    }
}
