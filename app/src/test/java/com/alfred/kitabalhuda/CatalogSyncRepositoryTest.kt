package com.alfred.kitabalhuda

import com.alfred.kitabalhuda.database.dao.AudioDao
import com.alfred.kitabalhuda.database.dao.ReciteurDao
import com.alfred.kitabalhuda.database.entity.AudioEntity
import com.alfred.kitabalhuda.database.entity.ReciteurEntity
import com.alfred.kitabalhuda.network.CatalogResponse
import com.alfred.kitabalhuda.network.ZeroRatedManifestResponse
import com.alfred.kitabalhuda.repository.CatalogHttpFetcher
import com.alfred.kitabalhuda.repository.CatalogSyncRepository
import com.alfred.kitabalhuda.repository.CatalogSyncResult
import com.alfred.kitabalhuda.repository.CatalogSyncStore
import com.alfred.kitabalhuda.repository.CatalogUrlBuilder
import com.alfred.kitabalhuda.repository.SkipReason
import com.google.gson.Gson
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.io.IOException
import java.net.UnknownHostException
import java.util.Locale

class CatalogSyncRepositoryTest {

    private class FakeReciteurDao(
        initial: List<ReciteurEntity> = emptyList()
    ) : ReciteurDao {
        val store = LinkedHashMap<Int, ReciteurEntity>()

        init {
            initial.forEach { store[it.id] = it }
        }

        override fun getAllReciteurs(): Flow<List<ReciteurEntity>> {
            val sorted = store.values.sortedWith(
                compareByDescending<ReciteurEntity> { it.isZeroRated }.thenBy { it.id }
            )
            return flowOf(sorted)
        }

        override suspend fun getReciteurById(id: Int): ReciteurEntity? = store[id]

        override suspend fun insertAll(reciteurs: List<ReciteurEntity>) {
            reciteurs.forEach { store[it.id] = it }
        }

        override suspend fun upsert(reciteur: ReciteurEntity) {
            store[reciteur.id] = reciteur
        }

        override suspend fun updateManifestVersion(id: Int, manifestVersion: Int) {
            val current = store[id] ?: return
            store[id] = current.copy(manifestVersion = manifestVersion)
        }
    }

    private class FakeAudioDao(
        initial: List<AudioEntity> = emptyList()
    ) : AudioDao {
        private var nextId = 1L
        val store = LinkedHashMap<Long, AudioEntity>()

        init {
            for (audio in initial) {
                val id = if (audio.id > 0L) audio.id else nextId++
                if (id >= nextId) nextId = id + 1L
                store[id] = audio.copy(id = id)
            }
        }

        override fun getAudiosByReciteur(reciteurId: Int): Flow<List<AudioEntity>> =
            flowOf(getByReciteurSorted(reciteurId))

        override suspend fun getAudiosByReciteurDirect(reciteurId: Int): List<AudioEntity> =
            getByReciteurSorted(reciteurId)

        override fun getAudiosBySourate(sourateId: Int): Flow<List<AudioEntity>> =
            flowOf(store.values.filter { it.sourateNumero == sourateId })

        override suspend fun getAudioForSurahAndReciter(reciteurId: Int, sourateNumber: Int): AudioEntity? =
            store.values.firstOrNull { it.reciteurId == reciteurId && it.sourateNumero == sourateNumber }

        override suspend fun insertAll(audios: List<AudioEntity>) {
            audios.forEach { insertAudio(it) }
        }

        override suspend fun getAudioPartsForSurah(reciteurId: Int, sourateNumber: Int): List<AudioEntity> =
            store.values
                .filter { it.reciteurId == reciteurId && it.sourateNumero == sourateNumber }
                .sortedBy { it.partNumber }

        override suspend fun getAudioByKey(
            reciteurId: Int,
            sourateNumero: Int,
            partNumber: Int
        ): AudioEntity? = store.values.firstOrNull {
            it.reciteurId == reciteurId &&
                it.sourateNumero == sourateNumero &&
                it.partNumber == partNumber
        }

        override suspend fun updateAudioByKey(
            reciteurId: Int,
            sourateNumero: Int,
            partNumber: Int,
            urlWeb: String,
            fbMessageId: String?,
            duree: Long
        ): Int {
            val existing = getAudioByKey(reciteurId, sourateNumero, partNumber) ?: return 0
            store[existing.id] = existing.copy(
                urlWeb = urlWeb,
                fbMessageId = fbMessageId,
                duree = duree
            )
            return 1
        }

        override suspend fun insertAudio(audio: AudioEntity): Long {
            val assignedId = if (audio.id > 0L) audio.id else nextId++
            if (assignedId >= nextId) nextId = assignedId + 1L
            store[assignedId] = audio.copy(id = assignedId)
            return assignedId
        }

        override suspend fun deleteStalePartsForSurah(
            reciteurId: Int,
            sourateNumero: Int,
            maxPartNumber: Int
        ) {
            val staleIds = store.values
                .filter {
                    it.reciteurId == reciteurId &&
                        it.sourateNumero == sourateNumero &&
                        it.partNumber > maxPartNumber
                }
                .map { it.id }
            staleIds.forEach { store.remove(it) }
        }

        override suspend fun updateLocalPath(audioId: Long, pathLocal: String?) {
            val current = store[audioId] ?: return
            store[audioId] = current.copy(pathLocal = pathLocal)
        }

        override suspend fun clearLocalPathForSurah(reciteurId: Int, sourateNumero: Int) {
            for ((id, audio) in store.entries.toList()) {
                if (audio.reciteurId == reciteurId && audio.sourateNumero == sourateNumero) {
                    store[id] = audio.copy(pathLocal = null)
                }
            }
        }

        override suspend fun clearLocalPathsForReciter(reciteurId: Int) {
            for ((id, audio) in store.entries.toList()) {
                if (audio.reciteurId == reciteurId) {
                    store[id] = audio.copy(pathLocal = null)
                }
            }
        }

        override suspend fun clearLocalPathByPath(pathLocal: String) {
            for ((id, audio) in store.entries.toList()) {
                if (audio.pathLocal == pathLocal) {
                    store[id] = audio.copy(pathLocal = null)
                }
            }
        }

        override suspend fun clearAllLocalPaths() {
            for ((id, audio) in store.entries.toList()) {
                if (audio.pathLocal != null) {
                    store[id] = audio.copy(pathLocal = null)
                }
            }
        }

        override suspend fun getAllDownloadedAudiosDirect(): List<AudioEntity> =
            store.values.filter { it.pathLocal != null }
                .sortedWith(compareBy({ it.reciteurId }, { it.sourateNumero }, { it.partNumber }))

        override suspend fun getAudioById(audioId: Long): AudioEntity? = store[audioId]

        override suspend fun getLocalPathsByFbMessageId(fbMessageId: String): List<String> =
            store.values.filter { it.fbMessageId == fbMessageId && it.pathLocal != null }
                .sortedBy { it.id }
                .mapNotNull { it.pathLocal }

        override suspend fun getLocalPathsByUrlWeb(urlWeb: String): List<String> =
            store.values.filter { it.urlWeb == urlWeb && it.pathLocal != null }
                .sortedBy { it.id }
                .mapNotNull { it.pathLocal }

        override suspend fun getStalePartsForSurah(
            reciteurId: Int,
            sourateNumero: Int,
            maxPartNumber: Int
        ): List<AudioEntity> =
            store.values.filter {
                it.reciteurId == reciteurId &&
                    it.sourateNumero == sourateNumero &&
                    it.partNumber > maxPartNumber
            }

        override suspend fun getDownloadedAudiosByReciteurDirect(reciteurId: Int): List<AudioEntity> =
            store.values.filter { it.reciteurId == reciteurId && it.pathLocal != null }
                .sortedWith(compareBy({ it.sourateNumero }, { it.partNumber }))

        override fun getDownloadedTracks(): Flow<List<AudioDao.DownloadedAudioRecord>> =
            flowOf(emptyList())

        private fun getByReciteurSorted(reciteurId: Int): List<AudioEntity> =
            store.values
                .filter { it.reciteurId == reciteurId }
                .sortedWith(compareBy<AudioEntity> { it.sourateNumero }.thenBy { it.partNumber })
    }

    private class InMemoryCatalogSyncStore(
        var lastSyncMs: Long = 0L,
        var localVersion: Int = 0
    ) : CatalogSyncStore {
        override fun getLastSyncTimeMs(): Long = lastSyncMs
        override fun setLastSyncTimeMs(timestampMs: Long) {
            lastSyncMs = timestampMs
        }

        override fun getLocalCatalogVersion(): Int = localVersion
        override fun setLocalCatalogVersion(version: Int) {
            localVersion = version
        }
    }

    private class FakeCatalogHttpFetcher(
        private val handler: suspend (url: String) -> String
    ) : CatalogHttpFetcher {
        val requestedUrls = mutableListOf<String>()

        override suspend fun fetchText(url: String): String {
            requestedUrls.add(url)
            return handler(url)
        }
    }

    // =========================================================================
    // 1. CatalogUrlBuilder Pure Helper Tests
    // =========================================================================

    @Test
    fun parseAvailableSurahs_handlesRangesListsDeduplicationSortingAndClamping() {
        assertEquals((1..114).toList(), CatalogUrlBuilder.parseAvailableSurahs("1-114"))
        assertEquals(
            listOf(1, 2, 36, 67, 68, 69, 70),
            CatalogUrlBuilder.parseAvailableSurahs("67-70, 1, 36, 2, 68, 1")
        )
        assertEquals(
            listOf(1, 2, 3, 113, 114),
            CatalogUrlBuilder.parseAvailableSurahs("0-3, 113-200, -5, 0, 115, abc, 70-67, , ")
        )
        assertEquals((1..114).toList(), CatalogUrlBuilder.parseAvailableSurahs("1-1000000000"))
        assertTrue(CatalogUrlBuilder.parseAvailableSurahs(null).isEmpty())
        assertTrue(CatalogUrlBuilder.parseAvailableSurahs("").isEmpty())
        assertTrue(CatalogUrlBuilder.parseAvailableSurahs("   ").isEmpty())
        assertTrue(CatalogUrlBuilder.parseAvailableSurahs("0,115,-1,bad").isEmpty())
    }

    @Test
    fun buildSurahUrl_normalizesSlashesValidatesSchemeAndPadsAsciiEvenInArabicLocale() {
        val originalLocale = Locale.getDefault()
        try {
            Locale.setDefault(Locale("ar"))

            assertEquals(
                "https://server7.mp3quran.net/basit/001.mp3",
                CatalogUrlBuilder.buildSurahUrl("https://server7.mp3quran.net/basit", 1)
            )
            assertEquals(
                "https://server7.mp3quran.net/basit/036.mp3",
                CatalogUrlBuilder.buildSurahUrl("https://server7.mp3quran.net/basit/", 36)
            )
            assertEquals(
                "https://server7.mp3quran.net/basit/114.mp3",
                CatalogUrlBuilder.buildSurahUrl("https://server7.mp3quran.net/basit///", 114)
            )
            assertEquals(
                "http://cdn.example.com/qari/009.mp3",
                CatalogUrlBuilder.buildSurahUrl("http://cdn.example.com/qari", 9)
            )

            assertThrows(IllegalArgumentException::class.java) {
                CatalogUrlBuilder.buildSurahUrl("ftp://server7.mp3quran.net/basit/", 1)
            }
            assertThrows(IllegalArgumentException::class.java) {
                CatalogUrlBuilder.buildSurahUrl("javascript:alert(1)", 1)
            }
            assertThrows(IllegalArgumentException::class.java) {
                CatalogUrlBuilder.buildSurahUrl("https://server7.mp3quran.net/basit/", 0)
            }
            assertThrows(IllegalArgumentException::class.java) {
                CatalogUrlBuilder.buildSurahUrl("https://server7.mp3quran.net/basit/", 115)
            }
        } finally {
            Locale.setDefault(originalLocale)
        }
    }

    // =========================================================================
    // 2. Classic Reciter Sync & AudioEntity.id Preservation
    // =========================================================================

    @Test
    fun syncIfNeeded_syncsClassicRecitersAndPreservesExistingAudioIdsOnServerUrlUpdate() = runBlocking {
        val reciteurDao = FakeReciteurDao(
            listOf(
                ReciteurEntity(
                    id = 2,
                    nom = "عبد الباسط عبد الصمد",
                    imageUrl = "",
                    description = "قديم",
                    isZeroRated = false,
                    serverUrl = "https://old.example.com/basit/"
                )
            )
        )
        val audioDao = FakeAudioDao(
            listOf(
                AudioEntity(
                    id = 42L,
                    reciteurId = 2,
                    sourateNumero = 1,
                    duree = 60_000L,
                    urlWeb = "https://old.example.com/basit/001.mp3",
                    partNumber = 1
                ),
                AudioEntity(
                    id = 43L,
                    reciteurId = 2,
                    sourateNumero = 2,
                    duree = 300_000L,
                    urlWeb = "https://old.example.com/basit/002.mp3",
                    partNumber = 1
                )
            )
        )
        val syncStore = InMemoryCatalogSyncStore()
        val catalogJson = """
            {
              "catalogVersion": 2,
              "updatedAt": "2026-12-18T00:00:00Z",
              "reciters": [
                {
                  "id": 2,
                  "nom": "عبد الباسط عبد الصمد",
                  "imageUrl": "https://example.com/basit.jpg",
                  "description": "محدث",
                  "riwaya": "حفص عن عاصم",
                  "isZeroRated": false,
                  "manifestVersion": 0,
                  "serverUrl": "https://server7.mp3quran.net/basit",
                  "availableSurahs": "1-3"
                },
                {
                  "id": 10,
                  "nom": "عمر القزابري",
                  "imageUrl": "",
                  "riwaya": "ورش عن نافع",
                  "isZeroRated": false,
                  "manifestVersion": 0,
                  "serverUrl": "https://server9.mp3quran.net/qazabri/",
                  "availableSurahs": "1,36,114"
                }
              ]
            }
        """.trimIndent()

        val fetcher = FakeCatalogHttpFetcher { catalogJson }
        val repo = CatalogSyncRepository(
            reciteurDao = reciteurDao,
            audioDao = audioDao,
            syncStore = syncStore,
            fetcher = fetcher,
            clock = { 100_000L }
        )

        val result = repo.syncIfNeeded()
        assertEquals(
            CatalogSyncResult.Updated(catalogVersion = 2, recitersSynced = 2, audioTracksUpserted = 6),
            result
        )

        // Existing reciter 2 audios MUST keep their exact AudioEntity.id (FK safety for playlists/history)
        val reciter2Surah1 = audioDao.getAudioByKey(2, 1, 1)
        assertNotNull(reciter2Surah1)
        assertEquals(42L, reciter2Surah1!!.id)
        assertEquals("https://server7.mp3quran.net/basit/001.mp3", reciter2Surah1.urlWeb)

        val reciter2Surah2 = audioDao.getAudioByKey(2, 2, 1)
        assertNotNull(reciter2Surah2)
        assertEquals(43L, reciter2Surah2!!.id)
        assertEquals("https://server7.mp3quran.net/basit/002.mp3", reciter2Surah2.urlWeb)

        val reciter2Surah3 = audioDao.getAudioByKey(2, 3, 1)
        assertNotNull(reciter2Surah3)
        assertEquals("https://server7.mp3quran.net/basit/003.mp3", reciter2Surah3!!.urlWeb)

        // New reciter 10 inserted with riwaya & 3 surahs
        val reciter10 = reciteurDao.getReciteurById(10)
        assertNotNull(reciter10)
        assertEquals("ورش عن نافع", reciter10!!.riwaya)
        assertFalse(reciter10.isZeroRated)
        assertEquals(3, audioDao.getAudiosByReciteurDirect(10).size)
        assertEquals(
            "https://server9.mp3quran.net/qazabri/036.mp3",
            audioDao.getAudioByKey(10, 36, 1)?.urlWeb
        )

        assertEquals(2, syncStore.localVersion)
        assertEquals(100_000L, syncStore.lastSyncMs)
    }

    // =========================================================================
    // 3. Zero-Rated Reciter Manifest Sync, Versioning & Failure Isolation
    // =========================================================================

    @Test
    fun syncIfNeeded_fetchesNewZeroRatedManifestAndSkipsUnchangedManifestVersion() = runBlocking {
        val reciteurDao = FakeReciteurDao(
            listOf(
                ReciteurEntity(
                    id = 1,
                    nom = "مشاري بن راشد العفاسي",
                    imageUrl = "",
                    description = null,
                    isZeroRated = true,
                    riwaya = "حفص عن عاصم",
                    manifestVersion = 1
                )
            )
        )
        val audioDao = FakeAudioDao(
            listOf(
                AudioEntity(
                    id = 500L,
                    reciteurId = 1,
                    sourateNumero = 1,
                    duree = 52320L,
                    urlWeb = "messenger://m_afasy_1",
                    fbMessageId = "m_afasy_1",
                    partNumber = 1
                )
            )
        )
        val syncStore = InMemoryCatalogSyncStore()

        val manifestUrl1 = "https://kitab-al-huda.github.io/data/manifests/reciter_1.json"
        val manifestUrl7 = "https://kitab-al-huda.github.io/data/manifests/reciter_7.json"

        val catalogJson = """
            {
              "catalogVersion": 3,
              "reciters": [
                {
                  "id": 1,
                  "nom": "مشاري بن راشد العفاسي",
                  "isZeroRated": true,
                  "riwaya": "حفص عن عاصم",
                  "manifestVersion": 1,
                  "zeroRatedManifestUrl": "$manifestUrl1"
                },
                {
                  "id": 7,
                  "nom": "ياسر الدوسري",
                  "isZeroRated": true,
                  "riwaya": "حفص عن عاصم",
                  "manifestVersion": 1,
                  "zeroRatedManifestUrl": "$manifestUrl7"
                }
              ]
            }
        """.trimIndent()

        val manifest7Json = """
            {
              "reciterId": 7,
              "manifestVersion": 1,
              "tracks": [
                {"s": 1, "p": 1, "d": 48000, "m": "m_dosari_001"},
                {"s": 2, "p": 1, "d": 2400000, "m": "m_dosari_002_p1"},
                {"s": 2, "p": 2, "d": 2300000, "m": "m_dosari_002_p2"},
                {"s": 0, "p": 1, "d": 1000, "m": "m_invalid_surah"},
                {"s": 3, "p": 0, "d": 1000, "m": "m_invalid_part"},
                {"s": 4, "p": 1, "d": 1000, "m": "   "}
              ]
            }
        """.trimIndent()

        val fetcher = FakeCatalogHttpFetcher { url ->
            when (url) {
                CatalogSyncRepository.DEFAULT_CATALOG_URL -> catalogJson
                manifestUrl7 -> manifest7Json
                else -> throw AssertionError("Unexpected URL requested: $url")
            }
        }

        val repo = CatalogSyncRepository(
            reciteurDao = reciteurDao,
            audioDao = audioDao,
            syncStore = syncStore,
            fetcher = fetcher,
            clock = { 200_000L }
        )

        val result = repo.syncIfNeeded()
        assertEquals(
            CatalogSyncResult.Updated(catalogVersion = 3, recitersSynced = 2, audioTracksUpserted = 3),
            result
        )

        // Reciter 1 manifest was NOT fetched because local manifestVersion (1) == remote (1)
        assertFalse(fetcher.requestedUrls.contains(manifestUrl1))
        assertTrue(fetcher.requestedUrls.contains(manifestUrl7))
        assertEquals(500L, audioDao.getAudioByKey(1, 1, 1)?.id)

        // Reciter 7 synced with only the 3 valid tracks and manifestVersion updated to 1
        val reciter7 = reciteurDao.getReciteurById(7)
        assertNotNull(reciter7)
        assertTrue(reciter7!!.isZeroRated)
        assertEquals(1, reciter7.manifestVersion)

        val tracks7 = audioDao.getAudiosByReciteurDirect(7)
        assertEquals(3, tracks7.size)
        assertEquals("messenger://m_dosari_001", tracks7[0].urlWeb)
        assertEquals("m_dosari_001", tracks7[0].fbMessageId)
        assertEquals(48000L, tracks7[0].duree)
        assertEquals(2, tracks7[2].partNumber)
        assertEquals("messenger://m_dosari_002_p2", tracks7[2].urlWeb)
    }

    @Test
    fun syncIfNeeded_updatesExistingZeroRatedTrackInPlacePreservingAudioId() = runBlocking {
        val reciteurDao = FakeReciteurDao(
            listOf(
                ReciteurEntity(
                    id = 6,
                    nom = "محمد صديق المنشاوي",
                    imageUrl = "",
                    description = null,
                    isZeroRated = true,
                    manifestVersion = 1
                )
            )
        )
        val audioDao = FakeAudioDao(
            listOf(
                AudioEntity(
                    id = 777L,
                    reciteurId = 6,
                    sourateNumero = 1,
                    duree = 55000L,
                    urlWeb = "messenger://m_old_minshawi",
                    fbMessageId = "m_old_minshawi",
                    partNumber = 1
                )
            )
        )
        val syncStore = InMemoryCatalogSyncStore()
        val manifestUrl6 = "https://kitab-al-huda.github.io/data/manifests/reciter_6.json"

        val catalogJson = """
            {
              "catalogVersion": 4,
              "reciters": [
                {
                  "id": 6,
                  "nom": "محمد صديق المنشاوي",
                  "isZeroRated": true,
                  "manifestVersion": 2,
                  "zeroRatedManifestUrl": "$manifestUrl6"
                }
              ]
            }
        """.trimIndent()
        val manifest6Json = """
            {
              "reciterId": 6,
              "manifestVersion": 2,
              "tracks": [
                {"s": 1, "p": 1, "d": 55176, "m": "m_new_minshawi"}
              ]
            }
        """.trimIndent()

        val fetcher = FakeCatalogHttpFetcher { url ->
            if (url == manifestUrl6) manifest6Json else catalogJson
        }
        val repo = CatalogSyncRepository(reciteurDao, audioDao, syncStore, fetcher, clock = { 500L })

        val result = repo.syncIfNeeded()
        assertEquals(CatalogSyncResult.Updated(4, 1, 1), result)

        val updatedTrack = audioDao.getAudioByKey(6, 1, 1)
        assertNotNull(updatedTrack)
        assertEquals(777L, updatedTrack!!.id)
        assertEquals("messenger://m_new_minshawi", updatedTrack.urlWeb)
        assertEquals("m_new_minshawi", updatedTrack.fbMessageId)
        assertEquals(55176L, updatedTrack.duree)
        assertEquals(2, reciteurDao.getReciteurById(6)?.manifestVersion)
    }

    @Test
    fun syncIfNeeded_purgesStalePartsWhenZeroRatedManifestTransitionsMultiPartToSinglePart() = runBlocking {
        val reciteurDao = FakeReciteurDao(
            listOf(
                ReciteurEntity(
                    id = 1,
                    nom = "مشاري بن راشد العفاسي",
                    imageUrl = "",
                    description = null,
                    isZeroRated = true,
                    riwaya = "حفص عن عاصم",
                    manifestVersion = 1
                )
            )
        )
        val audioDao = FakeAudioDao(
            listOf(
                AudioEntity(
                    id = 10L,
                    reciteurId = 1,
                    sourateNumero = 1,
                    duree = 52_000L,
                    urlWeb = "messenger://m_s1_p1",
                    fbMessageId = "m_s1_p1",
                    partNumber = 1
                ),
                AudioEntity(
                    id = 20L,
                    reciteurId = 1,
                    sourateNumero = 2,
                    duree = 2_800_000L,
                    urlWeb = "messenger://m_s2_old_p1",
                    fbMessageId = "m_s2_old_p1",
                    partNumber = 1
                ),
                AudioEntity(
                    id = 21L,
                    reciteurId = 1,
                    sourateNumero = 2,
                    duree = 2_700_000L,
                    urlWeb = "messenger://m_s2_old_p2",
                    fbMessageId = "m_s2_old_p2",
                    partNumber = 2
                ),
                AudioEntity(
                    id = 22L,
                    reciteurId = 1,
                    sourateNumero = 2,
                    duree = 2_600_000L,
                    urlWeb = "messenger://m_s2_old_p3",
                    fbMessageId = "m_s2_old_p3",
                    partNumber = 3
                ),
                AudioEntity(
                    id = 30L,
                    reciteurId = 1,
                    sourateNumero = 3,
                    duree = 2_500_000L,
                    urlWeb = "messenger://m_s3_p1",
                    fbMessageId = "m_s3_p1",
                    partNumber = 1
                ),
                AudioEntity(
                    id = 31L,
                    reciteurId = 1,
                    sourateNumero = 3,
                    duree = 2_400_000L,
                    urlWeb = "messenger://m_s3_p2",
                    fbMessageId = "m_s3_p2",
                    partNumber = 2
                )
            )
        )
        val syncStore = InMemoryCatalogSyncStore(localVersion = 1)
        val manifestUrl1 = "https://kitab-al-huda.github.io/data/zero_rated/afasy.json"

        val catalogJson = """
            {
              "catalogVersion": 2,
              "reciters": [
                {
                  "id": 1,
                  "nom": "مشاري بن راشد العفاسي",
                  "isZeroRated": true,
                  "riwaya": "حفص عن عاصم",
                  "manifestVersion": 2,
                  "zeroRatedManifestUrl": "$manifestUrl1"
                }
              ]
            }
        """.trimIndent()

        val manifestV2Json = """
            {
              "reciterId": 1,
              "manifestVersion": 2,
              "tracks": [
                {"s": 2, "p": 1, "d": 8100000, "m": "m_s2_unified_p1"},
                {"s": 3, "p": 1, "d": 2500000, "m": "m_s3_p1"},
                {"s": 3, "p": 2, "d": 2400000, "m": "m_s3_p2"}
              ]
            }
        """.trimIndent()

        val fetcher = FakeCatalogHttpFetcher { url ->
            when (url) {
                CatalogSyncRepository.DEFAULT_CATALOG_URL -> catalogJson
                manifestUrl1 -> manifestV2Json
                else -> throw AssertionError("Unexpected URL requested: $url")
            }
        }
        val repo = CatalogSyncRepository(reciteurDao, audioDao, syncStore, fetcher, clock = { 50_000L })

        val result = repo.syncIfNeeded()
        assertEquals(CatalogSyncResult.Updated(2, 1, 3), result)
        assertEquals(2, reciteurDao.getReciteurById(1)?.manifestVersion)

        // Surah 2 collapsed from 3 parts to 1 part; p=1 preserved its AudioEntity.id (20L)
        val surah2Parts = audioDao.getAudioPartsForSurah(1, 2)
        assertEquals(1, surah2Parts.size)
        assertEquals(20L, surah2Parts[0].id)
        assertEquals(1, surah2Parts[0].partNumber)
        assertEquals("m_s2_unified_p1", surah2Parts[0].fbMessageId)
        assertEquals("messenger://m_s2_unified_p1", surah2Parts[0].urlWeb)
        assertEquals(8_100_000L, surah2Parts[0].duree)

        // Stale parts p=2 and p=3 are completely purged
        assertNull(audioDao.getAudioByKey(1, 2, 2))
        assertNull(audioDao.getAudioByKey(1, 2, 3))
        assertFalse(audioDao.store.containsKey(21L))
        assertFalse(audioDao.store.containsKey(22L))

        // Surah 3 kept both parts intact with preserved IDs
        val surah3Parts = audioDao.getAudioPartsForSurah(1, 3)
        assertEquals(listOf(30L, 31L), surah3Parts.map { it.id })

        // Surah 1 (absent from manifest) remains untouched
        assertEquals(10L, audioDao.getAudioByKey(1, 1, 1)?.id)
    }

    @Test
    fun syncIfNeeded_purgesLegacyMultiPartRowsWhenClassicReciterSynced() = runBlocking {
        val reciteurDao = FakeReciteurDao(
            listOf(
                ReciteurEntity(
                    id = 15,
                    nom = "قارئ كلاسيكي",
                    imageUrl = "",
                    description = null,
                    isZeroRated = true,
                    manifestVersion = 1
                )
            )
        )
        val audioDao = FakeAudioDao(
            listOf(
                AudioEntity(id = 100L, reciteurId = 15, sourateNumero = 2, duree = 1000L, urlWeb = "messenger://old1", fbMessageId = "old1", partNumber = 1),
                AudioEntity(id = 101L, reciteurId = 15, sourateNumero = 2, duree = 1000L, urlWeb = "messenger://old2", fbMessageId = "old2", partNumber = 2),
                AudioEntity(id = 102L, reciteurId = 15, sourateNumero = 2, duree = 1000L, urlWeb = "messenger://old3", fbMessageId = "old3", partNumber = 3)
            )
        )
        val syncStore = InMemoryCatalogSyncStore()
        val catalogJson = """
            {
              "catalogVersion": 2,
              "reciters": [
                {
                  "id": 15,
                  "nom": "قارئ كلاسيكي",
                  "isZeroRated": false,
                  "serverUrl": "https://cdn.example.com/qari/",
                  "availableSurahs": "2"
                }
              ]
            }
        """.trimIndent()

        val repo = CatalogSyncRepository(
            reciteurDao = reciteurDao,
            audioDao = audioDao,
            syncStore = syncStore,
            fetcher = FakeCatalogHttpFetcher { catalogJson },
            clock = { 10_000L }
        )

        val result = repo.syncIfNeeded()
        assertEquals(CatalogSyncResult.Updated(2, 1, 1), result)

        val surah2Parts = audioDao.getAudioPartsForSurah(15, 2)
        assertEquals(1, surah2Parts.size)
        assertEquals(100L, surah2Parts[0].id)
        assertEquals("https://cdn.example.com/qari/002.mp3", surah2Parts[0].urlWeb)
        assertNull(surah2Parts[0].fbMessageId)
        assertNull(audioDao.getAudioByKey(15, 2, 2))
        assertNull(audioDao.getAudioByKey(15, 2, 3))
    }

    @Test
    fun syncIfNeeded_keepsLocalDataUntouchedWhenZeroRatedManifestFetchFails() = runBlocking {
        val reciteurDao = FakeReciteurDao(
            listOf(
                ReciteurEntity(
                    id = 1,
                    nom = "مشاري بن راشد العفاسي",
                    imageUrl = "",
                    description = "local",
                    isZeroRated = true,
                    manifestVersion = 1
                )
            )
        )
        val audioDao = FakeAudioDao(
            listOf(
                AudioEntity(
                    id = 99L,
                    reciteurId = 1,
                    sourateNumero = 1,
                    duree = 52320L,
                    urlWeb = "messenger://m_keep_me",
                    fbMessageId = "m_keep_me",
                    partNumber = 1
                )
            )
        )
        val syncStore = InMemoryCatalogSyncStore(localVersion = 1)
        val catalogJson = """
            {
              "catalogVersion": 5,
              "reciters": [
                {
                  "id": 1,
                  "nom": "مشاري بن راشد العفاسي",
                  "isZeroRated": true,
                  "manifestVersion": 2,
                  "zeroRatedManifestUrl": "https://kitab-al-huda.github.io/data/manifests/reciter_1.json"
                },
                {
                  "id": 8,
                  "nom": "قارئ جديد",
                  "isZeroRated": true,
                  "manifestVersion": 1,
                  "zeroRatedManifestUrl": "https://kitab-al-huda.github.io/data/manifests/reciter_8.json"
                }
              ]
            }
        """.trimIndent()

        val fetcher = FakeCatalogHttpFetcher { url ->
            if (url == CatalogSyncRepository.DEFAULT_CATALOG_URL) catalogJson
            else throw IOException("Manifest 503")
        }

        val repo = CatalogSyncRepository(reciteurDao, audioDao, syncStore, fetcher, clock = { 50_000L })
        val result = repo.syncIfNeeded()
        assertEquals(CatalogSyncResult.NetworkError, result)

        // Existing reciter 1 & track untouched, manifestVersion still 1
        assertEquals(1, reciteurDao.getReciteurById(1)?.manifestVersion)
        assertEquals("m_keep_me", audioDao.getAudioByKey(1, 1, 1)?.fbMessageId)
        assertEquals(99L, audioDao.getAudioByKey(1, 1, 1)?.id)

        // New reciter 8 was NOT inserted as an empty ghost reciter
        assertNull(reciteurDao.getReciteurById(8))

        // Catalog version was NOT advanced so next launch retries
        assertEquals(1, syncStore.localVersion)
    }

    // =========================================================================
    // 4. Offline Failure, TTL Skipping, Version Skipping & Force Sync
    // =========================================================================

    @Test
    fun syncIfNeeded_returnsNetworkErrorOnOfflineOrMalformedJsonWithoutTouchingDb() = runBlocking {
        val reciteurDao = FakeReciteurDao()
        val audioDao = FakeAudioDao()
        val syncStore = InMemoryCatalogSyncStore()

        val offlineRepo = CatalogSyncRepository(
            reciteurDao = reciteurDao,
            audioDao = audioDao,
            syncStore = syncStore,
            fetcher = FakeCatalogHttpFetcher { throw UnknownHostException("Unable to resolve host") },
            clock = { 1_000L }
        )
        assertEquals(CatalogSyncResult.NetworkError, offlineRepo.syncIfNeeded())
        assertEquals(0, syncStore.localVersion)
        assertEquals(0L, syncStore.lastSyncMs)
        assertTrue(reciteurDao.store.isEmpty())

        val malformedRepo = CatalogSyncRepository(
            reciteurDao = reciteurDao,
            audioDao = audioDao,
            syncStore = syncStore,
            fetcher = FakeCatalogHttpFetcher { "{not-valid-json" },
            clock = { 2_000L }
        )
        assertEquals(CatalogSyncResult.NetworkError, malformedRepo.syncIfNeeded())
        assertEquals(0, syncStore.localVersion)
        assertEquals(0L, syncStore.lastSyncMs)
    }

    @Test
    fun syncIfNeeded_respects24hTtlCatalogVersionSkipAndForceOverride() = runBlocking {
        var now = 10_000L
        val reciteurDao = FakeReciteurDao()
        val audioDao = FakeAudioDao()
        val syncStore = InMemoryCatalogSyncStore()

        val catalogJson = """
            {
              "catalogVersion": 3,
              "reciters": [
                {
                  "id": 2,
                  "nom": "عبد الباسط عبد الصمد",
                  "isZeroRated": false,
                  "serverUrl": "https://server7.mp3quran.net/basit/",
                  "availableSurahs": "1"
                }
              ]
            }
        """.trimIndent()

        val fetcher = FakeCatalogHttpFetcher { catalogJson }
        val repo = CatalogSyncRepository(
            reciteurDao = reciteurDao,
            audioDao = audioDao,
            syncStore = syncStore,
            fetcher = fetcher,
            clock = { now }
        )

        // 1. Initial sync succeeds
        assertEquals(CatalogSyncResult.Updated(3, 1, 1), repo.syncIfNeeded())
        assertEquals(1, fetcher.requestedUrls.size)

        // 2. Within 24h TTL -> skipped with ZERO network calls
        now += 60L * 60L * 1000L // +1h
        assertEquals(CatalogSyncResult.Skipped(SkipReason.TTL_NOT_EXPIRED), repo.syncIfNeeded())
        assertEquals(1, fetcher.requestedUrls.size)

        // 3. After 24h TTL with same catalogVersion -> fetches once and skips as up-to-date
        now += CatalogSyncRepository.SYNC_TTL_MS
        assertEquals(CatalogSyncResult.Skipped(SkipReason.ALREADY_UP_TO_DATE), repo.syncIfNeeded())
        assertEquals(2, fetcher.requestedUrls.size)
        assertEquals(now, syncStore.lastSyncMs)

        // 4. force = true bypasses both TTL and version check
        assertEquals(CatalogSyncResult.Updated(3, 1, 1), repo.syncIfNeeded(force = true))
        assertEquals(3, fetcher.requestedUrls.size)
    }

    @Test
    fun syncIfNeeded_rethrowsCancellationException() = runBlocking {
        val repo = CatalogSyncRepository(
            reciteurDao = FakeReciteurDao(),
            audioDao = FakeAudioDao(),
            syncStore = InMemoryCatalogSyncStore(),
            fetcher = FakeCatalogHttpFetcher { throw CancellationException("cancelled") },
            clock = { 1_000L }
        )
        try {
            repo.syncIfNeeded()
            fail("Expected CancellationException to be rethrown")
        } catch (e: CancellationException) {
            assertTrue(e.message?.contains("cancelled") == true)
        }
    }

    @Test
    fun gsonContract_parsesPublishedSiteCatalogAndZeroRatedManifestsEndToEnd() = runBlocking {
        val gson = Gson()
        val workspaceRoot = File(System.getProperty("user.dir") ?: ".").let { cwd ->
            if (cwd.name == "app") cwd.parentFile?.parentFile else cwd.parentFile
        }
        val siteDataDir = File(workspaceRoot, "kitab-al-huda-site/data")
        val catalogFile = File(siteDataDir, "catalog.json")
        val afasyFile = File(siteDataDir, "zero_rated/afasy.json")
        val maherFile = File(siteDataDir, "zero_rated/maher.json")
        val minshawiFile = File(siteDataDir, "zero_rated/minshawi.json")

        if (catalogFile.isFile && afasyFile.isFile && maherFile.isFile && minshawiFile.isFile) {
            val catalogRaw = catalogFile.readText(Charsets.UTF_8)
            val afasyRaw = afasyFile.readText(Charsets.UTF_8)
            val maherRaw = maherFile.readText(Charsets.UTF_8)
            val minshawiRaw = minshawiFile.readText(Charsets.UTF_8)

            val catalog = gson.fromJson(catalogRaw, CatalogResponse::class.java)
            assertEquals(3, catalog.catalogVersion)
            assertEquals(14, catalog.reciters.size)

            val zeroRatedReciters = catalog.reciters.filter { it.isZeroRated }
            val classicReciters = catalog.reciters.filterNot { it.isZeroRated }
            assertEquals(listOf(1, 5, 6), zeroRatedReciters.map { it.id })
            assertEquals(11, classicReciters.size)

            for (dto in zeroRatedReciters) {
                assertTrue("Valid zeroRatedManifestUrl for id=${dto.id}", CatalogUrlBuilder.isValidHttpUrl(dto.zeroRatedManifestUrl))
                assertTrue("manifestVersion >= 1 for id=${dto.id}", dto.manifestVersion >= 1)
                assertEquals(114, CatalogUrlBuilder.parseAvailableSurahs(dto.availableSurahs).size)
            }
            for (dto in classicReciters) {
                assertTrue("Valid serverUrl for id=${dto.id}", CatalogUrlBuilder.isValidHttpUrl(dto.serverUrl))
                assertEquals(114, CatalogUrlBuilder.parseAvailableSurahs(dto.availableSurahs).size)
            }

            val afasyManifest = gson.fromJson(afasyRaw, ZeroRatedManifestResponse::class.java)
            assertEquals(1, afasyManifest.reciterId)
            assertEquals(2, afasyManifest.manifestVersion)
            assertEquals(114, afasyManifest.tracks.size)
            assertTrue(afasyManifest.tracks.all { it.s in 1..114 && it.p == 1 && it.m.isNotBlank() })

            val maherManifest = gson.fromJson(maherRaw, ZeroRatedManifestResponse::class.java)
            assertEquals(5, maherManifest.reciterId)
            assertEquals(1, maherManifest.manifestVersion)
            assertEquals(114, maherManifest.tracks.size)
            assertTrue(maherManifest.tracks.all { it.s in 1..114 && it.p == 1 && it.m.isNotBlank() })

            val minshawiManifest = gson.fromJson(minshawiRaw, ZeroRatedManifestResponse::class.java)
            assertEquals(6, minshawiManifest.reciterId)
            assertEquals(2, minshawiManifest.manifestVersion)
            assertEquals(114, minshawiManifest.tracks.size)
            assertTrue(minshawiManifest.tracks.all { it.s in 1..114 && it.p == 1 && it.m.isNotBlank() })

            // Run CatalogSyncRepository end-to-end from empty DB against the real published JSONs
            val reciteurDao = FakeReciteurDao()
            val audioDao = FakeAudioDao()
            val syncStore = InMemoryCatalogSyncStore()
            val fetcher = FakeCatalogHttpFetcher { url ->
                when (url) {
                    CatalogSyncRepository.DEFAULT_CATALOG_URL -> catalogRaw
                    "https://kitab-al-huda.github.io/data/zero_rated/afasy.json" -> afasyRaw
                    "https://kitab-al-huda.github.io/data/zero_rated/maher.json" -> maherRaw
                    "https://kitab-al-huda.github.io/data/zero_rated/minshawi.json" -> minshawiRaw
                    else -> throw AssertionError("Unexpected URL requested: $url")
                }
            }
            val repo = CatalogSyncRepository(reciteurDao, audioDao, syncStore, fetcher, clock = { 10_000L })
            val result = repo.syncIfNeeded()

            // 14 reciters * 114 single-file surahs = 1596 tracks across 14 reciters
            assertEquals(
                CatalogSyncResult.Updated(catalogVersion = 3, recitersSynced = 14, audioTracksUpserted = 1596),
                result
            )
            assertEquals(14, reciteurDao.store.size)
            assertEquals(114, audioDao.getAudiosByReciteurDirect(1).size)
            assertEquals(114, audioDao.getAudiosByReciteurDirect(5).size)
            assertEquals(114, audioDao.getAudiosByReciteurDirect(6).size)
            assertEquals(114, audioDao.getAudiosByReciteurDirect(10).size)
            assertEquals(
                "https://cdn.mp3quran.net/audio/omar-kazabri/r1/001.mp3",
                audioDao.getAudioByKey(10, 1, 1)?.urlWeb
            )
        }
    }
}
