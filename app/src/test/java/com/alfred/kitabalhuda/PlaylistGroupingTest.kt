package com.alfred.kitabalhuda

import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import com.alfred.kitabalhuda.database.dao.PlaylistDao
import com.alfred.kitabalhuda.database.entity.AudioEntity
import com.alfred.kitabalhuda.database.entity.PlaylistEntity
import com.alfred.kitabalhuda.database.entity.PlaylistItemEntity
import com.alfred.kitabalhuda.database.entity.ReciteurEntity
import com.alfred.kitabalhuda.database.entity.SourateEntity
import com.alfred.kitabalhuda.repository.PlaylistRepository
import com.alfred.kitabalhuda.ui.library.PlaylistSurahGroup
import com.alfred.kitabalhuda.ui.library.groupPlaylistTracks
import com.alfred.kitabalhuda.ui.library.reorderPlaylistGroups
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaylistGroupingTest {

    private val zeroRatedReciter = ReciteurEntity(
        id = 1,
        nom = "مشاري بن راشد العفاسي",
        imageUrl = "",
        description = null,
        isZeroRated = true,
        riwaya = "حفص عن عاصم",
        manifestVersion = 1
    )

    private val classicReciter = ReciteurEntity(
        id = 2,
        nom = "عبد الباسط عبد الصمد",
        imageUrl = "",
        description = null,
        isZeroRated = false,
        riwaya = "حفص عن عاصم",
        serverUrl = "https://server7.mp3quran.net/basit/"
    )

    private val fatiha = SourateEntity(1, "الفاتحة", "Al-Fatiha", 7, "MECCA")
    private val baqara = SourateEntity(2, "البقرة", "Al-Baqara", 286, "MEDINA")
    private val kahf = SourateEntity(18, "الكهف", "Al-Kahf", 110, "MECCA")

    private fun makeTrack(
        itemId: Long,
        orderIndex: Int,
        audioId: Long,
        reciter: ReciteurEntity,
        surah: SourateEntity,
        partNumber: Int = 1,
        duree: Long = 60_000L,
        fbMessageId: String? = null,
        urlWeb: String = if (fbMessageId != null) {
            "messenger://$fbMessageId"
        } else {
            "https://server7.mp3quran.net/basit/${surah.numero.toString().padStart(3, '0')}.mp3"
        }
    ): PlaylistDao.PlaylistTrack {
        return PlaylistDao.PlaylistTrack(
            item = PlaylistItemEntity(
                id = itemId,
                playlistId = 1,
                audioId = audioId,
                orderIndex = orderIndex
            ),
            audio = AudioEntity(
                id = audioId,
                reciteurId = reciter.id,
                sourateNumero = surah.numero,
                duree = duree,
                urlWeb = urlWeb,
                fbMessageId = fbMessageId,
                partNumber = partNumber
            ),
            sourate = surah,
            reciteur = reciter
        )
    }

    private class FakePlaylistDao : PlaylistDao {
        private var nextItemId = 1L
        val items = mutableListOf<PlaylistItemEntity>()
        val batchRemovedCalls = mutableListOf<List<PlaylistItemEntity>>()

        override fun getAllPlaylists(): LiveData<List<PlaylistEntity>> = MutableLiveData(emptyList())
        override fun getAllPlaylistsWithCount(): LiveData<List<PlaylistDao.PlaylistWithCount>> =
            MutableLiveData(emptyList())

        override suspend fun createPlaylist(playlist: PlaylistEntity): Long = 1L
        override suspend fun deletePlaylist(playlist: PlaylistEntity) = Unit
        override suspend fun updatePlaylist(playlist: PlaylistEntity) = Unit

        override fun getPlaylistItems(playlistId: Int): LiveData<List<PlaylistItemEntity>> =
            MutableLiveData(items.filter { it.playlistId == playlistId }.sortedBy { it.orderIndex })

        override suspend fun getMaxOrderForPlaylist(playlistId: Int): Int? =
            items.filter { it.playlistId == playlistId }.maxOfOrNull { it.orderIndex }

        override suspend fun addPlaylistItem(item: PlaylistItemEntity) {
            val id = if (item.id > 0L) item.id else nextItemId++
            items.add(item.copy(id = id))
        }

        override suspend fun removePlaylistItem(item: PlaylistItemEntity) {
            items.removeAll { it.id == item.id }
        }

        override suspend fun removePlaylistItems(items: List<PlaylistItemEntity>) {
            batchRemovedCalls.add(items)
            val idsToRemove = items.map { it.id }.toSet()
            this.items.removeAll { it.id in idsToRemove }
        }

        override suspend fun getAudioIdsInPlaylist(playlistId: Int): List<Long> =
            items.filter { it.playlistId == playlistId }.map { it.audioId }

        override suspend fun clearPlaylist(playlistId: Int) {
            items.removeAll { it.playlistId == playlistId }
        }

        override suspend fun updatePlaylistItem(item: PlaylistItemEntity) {
            val idx = items.indexOfFirst { it.id == item.id }
            if (idx >= 0) items[idx] = item
        }

        override fun getPlaylistTracks(playlistId: Int): LiveData<List<PlaylistDao.PlaylistTrack>> =
            MutableLiveData(emptyList())
    }

    // =========================================================================
    // 1. Grouping Tests
    // =========================================================================

    @Test
    fun groupPlaylistTracks_collapsesThreePartBaqaraIntoSingleGroupSortedByPartNumber() {
        val baqaraP3 = makeTrack(12L, 0, 203L, zeroRatedReciter, baqara, partNumber = 3, duree = 2_600_000L, fbMessageId = "m_baq_3")
        val baqaraP1 = makeTrack(10L, 1, 201L, zeroRatedReciter, baqara, partNumber = 1, duree = 2_800_000L, fbMessageId = "m_baq_1")
        val baqaraP2 = makeTrack(11L, 2, 202L, zeroRatedReciter, baqara, partNumber = 2, duree = 2_700_000L, fbMessageId = "m_baq_2")

        val groups = groupPlaylistTracks(listOf(baqaraP3, baqaraP1, baqaraP2))

        assertEquals(1, groups.size)
        val group = groups.single()
        assertEquals(baqara, group.sourate)
        assertEquals(zeroRatedReciter, group.reciteur)
        assertEquals(listOf(1, 2, 3), group.parts.map { it.audio.partNumber })
        assertEquals(baqaraP1.item, group.firstItem)
        assertEquals(10L, group.stableKey)
        assertEquals(8_100_000L, group.totalDurationMs)
    }

    @Test
    fun groupPlaylistTracks_handlesMixedClassicAndZeroRatedAndDifferentRecitersForSameSurah() {
        val tracks = listOf(
            makeTrack(1L, 0, 101L, zeroRatedReciter, fatiha, partNumber = 1, fbMessageId = "m_fat_1"),
            makeTrack(2L, 1, 201L, zeroRatedReciter, baqara, partNumber = 1, fbMessageId = "m_baq_1"),
            makeTrack(3L, 2, 202L, zeroRatedReciter, baqara, partNumber = 2, fbMessageId = "m_baq_2"),
            makeTrack(4L, 3, 203L, zeroRatedReciter, baqara, partNumber = 3, fbMessageId = "m_baq_3"),
            makeTrack(5L, 4, 301L, classicReciter, baqara, partNumber = 1),
            makeTrack(6L, 5, 302L, classicReciter, kahf, partNumber = 1)
        )

        val groups = groupPlaylistTracks(tracks)

        assertEquals(4, groups.size)
        assertEquals(1, groups[0].sourate.numero)
        assertEquals(1, groups[0].parts.size)
        assertEquals(2, groups[1].sourate.numero)
        assertEquals(zeroRatedReciter.id, groups[1].reciteur.id)
        assertEquals(3, groups[1].parts.size)
        assertEquals(2, groups[2].sourate.numero)
        assertEquals(classicReciter.id, groups[2].reciteur.id)
        assertEquals(1, groups[2].parts.size)
        assertEquals(18, groups[3].sourate.numero)
        assertEquals(classicReciter.id, groups[3].reciteur.id)
        assertEquals(1, groups[3].parts.size)
    }

    @Test
    fun groupPlaylistTracks_returnsEmptyForEmptyInput() {
        assertTrue(groupPlaylistTracks(emptyList()).isEmpty())
    }

    // =========================================================================
    // 2. Atomic Block Reordering Tests
    // =========================================================================

    @Test
    fun reorderPlaylistGroups_movesThreePartSurahUpAndDownKeepingPartsContiguous() {
        val fatihaTrack = makeTrack(1L, 0, 101L, zeroRatedReciter, fatiha, partNumber = 1, fbMessageId = "m_fat_1")
        val baqaraP1 = makeTrack(2L, 1, 201L, zeroRatedReciter, baqara, partNumber = 1, fbMessageId = "m_baq_1")
        val baqaraP2 = makeTrack(3L, 2, 202L, zeroRatedReciter, baqara, partNumber = 2, fbMessageId = "m_baq_2")
        val baqaraP3 = makeTrack(4L, 3, 203L, zeroRatedReciter, baqara, partNumber = 3, fbMessageId = "m_baq_3")
        val kahfTrack = makeTrack(5L, 4, 302L, classicReciter, kahf, partNumber = 1)

        val groups = groupPlaylistTracks(listOf(fatihaTrack, baqaraP1, baqaraP2, baqaraP3, kahfTrack))
        assertEquals(3, groups.size)

        // Move Al-Baqara (index 1) UP to index 0
        val movedUp = reorderPlaylistGroups(groups, fromIndex = 1, toIndex = 0)
        assertEquals(listOf(2L, 3L, 4L, 1L, 5L), movedUp.map { it.id })
        assertEquals(listOf(0, 1, 2, 3, 4), movedUp.map { it.orderIndex })

        // Move Al-Baqara (index 1) DOWN to index 2
        val movedDown = reorderPlaylistGroups(groups, fromIndex = 1, toIndex = 2)
        assertEquals(listOf(1L, 5L, 2L, 3L, 4L), movedDown.map { it.id })
        assertEquals(listOf(0, 1, 2, 3, 4), movedDown.map { it.orderIndex })
    }

    @Test
    fun reorderPlaylistGroups_handlesOutOfBoundsAndNoOpSafely() {
        val fatihaTrack = makeTrack(1L, 0, 101L, zeroRatedReciter, fatiha, partNumber = 1, fbMessageId = "m_fat_1")
        val kahfTrack = makeTrack(5L, 1, 302L, classicReciter, kahf, partNumber = 1)
        val groups = groupPlaylistTracks(listOf(fatihaTrack, kahfTrack))

        val sameIndex = reorderPlaylistGroups(groups, fromIndex = 0, toIndex = 0)
        assertEquals(listOf(1L, 5L), sameIndex.map { it.id })
        assertEquals(listOf(0, 1), sameIndex.map { it.orderIndex })

        val outOfBounds = reorderPlaylistGroups(groups, fromIndex = -1, toIndex = 5)
        assertEquals(listOf(1L, 5L), outOfBounds.map { it.id })

        assertTrue(reorderPlaylistGroups(emptyList(), 0, 1).isEmpty())
    }

    // =========================================================================
    // 3. Currently-Playing MediaId Highlight Tests (Zero-Rated & Classic)
    // =========================================================================

    @Test
    fun matchesMediaId_matchesAllPartsForZeroRatedAndUrlOrIdForClassicReciter() {
        val baqaraGroup = PlaylistSurahGroup(
            listOf(
                makeTrack(2L, 0, 201L, zeroRatedReciter, baqara, partNumber = 1, fbMessageId = "m_baq_1"),
                makeTrack(3L, 1, 202L, zeroRatedReciter, baqara, partNumber = 2, fbMessageId = "m_baq_2"),
                makeTrack(4L, 2, 203L, zeroRatedReciter, baqara, partNumber = 3, fbMessageId = "m_baq_3")
            )
        )
        val classicKahfGroup = PlaylistSurahGroup(
            listOf(
                makeTrack(
                    itemId = 5L,
                    orderIndex = 3,
                    audioId = 302L,
                    reciter = classicReciter,
                    surah = kahf,
                    partNumber = 1,
                    fbMessageId = null,
                    urlWeb = "https://server7.mp3quran.net/basit/018.mp3"
                )
            )
        )

        // Zero-rated: matches PlayerViewModel's "messenger://<fbMessageId>" for parts 1, 2, and 3
        assertTrue(baqaraGroup.matchesMediaId("messenger://m_baq_1"))
        assertTrue(baqaraGroup.matchesMediaId("messenger://m_baq_2"))
        assertTrue(baqaraGroup.matchesMediaId("messenger://m_baq_3"))
        // Also matches bare fbMessageId
        assertTrue(baqaraGroup.matchesMediaId("m_baq_2"))
        assertFalse(baqaraGroup.matchesMediaId("messenger://m_other"))
        assertFalse(baqaraGroup.matchesMediaId(null))
        assertFalse(baqaraGroup.matchesMediaId(""))

        // Classic reciter: matches PlayerViewModel's urlWeb mediaId AND fallback audio.id.toString()
        assertTrue(classicKahfGroup.matchesMediaId("https://server7.mp3quran.net/basit/018.mp3"))
        assertTrue(classicKahfGroup.matchesMediaId("302"))
        assertFalse(classicKahfGroup.matchesMediaId("https://server7.mp3quran.net/basit/001.mp3"))
        assertFalse(classicKahfGroup.matchesMediaId("https://server9.mp3quran.net/qazabri/018.mp3"))
        assertFalse(classicKahfGroup.matchesMediaId(null))
    }

    // =========================================================================
    // 4. PlaylistRepository Deduplication & Batch Removal Tests
    // =========================================================================

    @Test
    fun playlistRepository_deduplicatesReAddedSurahPartsAndRemovesGroupAtomically() = runBlocking {
        val fakeDao = FakePlaylistDao()
        val repository = PlaylistRepository(fakeDao)

        // First add of 3-part Al-Baqara
        repository.addAudioPartsToPlaylist(playlistId = 7, audioIds = listOf(201L, 202L, 203L))
        assertEquals(listOf(201L, 202L, 203L), fakeDao.items.map { it.audioId })
        assertEquals(listOf(0, 1, 2), fakeDao.items.map { it.orderIndex })

        // Re-adding the exact same surah creates ZERO duplicate rows
        repository.addAudioPartsToPlaylist(playlistId = 7, audioIds = listOf(201L, 202L, 203L))
        assertEquals(3, fakeDao.items.size)

        // Partial overlap + duplicates within same request only appends unseen audio IDs
        repository.addAudioPartsToPlaylist(playlistId = 7, audioIds = listOf(202L, 301L, 301L, 302L))
        assertEquals(listOf(201L, 202L, 203L, 301L, 302L), fakeDao.items.map { it.audioId })
        assertEquals(listOf(0, 1, 2, 3, 4), fakeDao.items.map { it.orderIndex })

        // Deleting all 3 parts of Al-Baqara removes them in one batch DAO call
        val baqaraItems = fakeDao.items.filter { it.audioId in setOf(201L, 202L, 203L) }
        repository.removeTracksFromPlaylist(baqaraItems)
        assertEquals(1, fakeDao.batchRemovedCalls.size)
        assertEquals(3, fakeDao.batchRemovedCalls.single().size)
        assertEquals(listOf(301L, 302L), fakeDao.items.map { it.audioId })
    }
}
