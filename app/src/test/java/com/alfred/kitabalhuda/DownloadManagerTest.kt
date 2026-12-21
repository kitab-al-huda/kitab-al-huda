package com.alfred.kitabalhuda

import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import com.alfred.kitabalhuda.database.dao.AudioDao
import com.alfred.kitabalhuda.database.dao.PlaylistDao
import com.alfred.kitabalhuda.database.dao.ReciteurDao
import com.alfred.kitabalhuda.database.dao.SourateDao
import com.alfred.kitabalhuda.database.entity.AudioEntity
import com.alfred.kitabalhuda.database.entity.PlaylistEntity
import com.alfred.kitabalhuda.database.entity.PlaylistItemEntity
import com.alfred.kitabalhuda.database.entity.ReciteurEntity
import com.alfred.kitabalhuda.database.entity.SourateEntity
import com.alfred.kitabalhuda.download.AudioDownloadManager
import com.alfred.kitabalhuda.download.DownloadErrorType
import com.alfred.kitabalhuda.download.DownloadEvent
import com.alfred.kitabalhuda.download.DownloadNetworkChecker
import com.alfred.kitabalhuda.download.DownloadServiceController
import com.alfred.kitabalhuda.download.EnqueueResult
import com.alfred.kitabalhuda.download.SurahDownloadKey
import com.alfred.kitabalhuda.download.SurahDownloadStatus
import com.alfred.kitabalhuda.download.groupDownloadedRecords
import com.alfred.kitabalhuda.network.AttachmentData
import com.alfred.kitabalhuda.network.AttachmentResponse
import com.alfred.kitabalhuda.network.AttachmentWrapper
import com.alfred.kitabalhuda.network.FacebookApiService
import com.alfred.kitabalhuda.network.VideoData
import com.alfred.kitabalhuda.repository.MessengerRepository
import com.alfred.kitabalhuda.utils.DigitHelper
import com.alfred.kitabalhuda.utils.formatFileSizeArabic
import com.alfred.kitabalhuda.utils.formatPercentArabic
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger

class DownloadManagerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var downloadsDir: File
    private lateinit var testScope: CoroutineScope
    private var previousUseArabicIndic: Boolean = true

    @Before
    fun setUp() {
        previousUseArabicIndic = DigitHelper.useArabicIndic
        downloadsDir = tempFolder.newFolder("downloads")
        testScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }

    @After
    fun tearDown() {
        DigitHelper.useArabicIndic = previousUseArabicIndic
        testScope.cancel()
    }

    // ── Fakes ────────────────────────────────────────────────────────────

    private class FakeNetworkChecker(
        @Volatile var connected: Boolean = true,
        @Volatile var wifi: Boolean = true
    ) : DownloadNetworkChecker {
        override fun isConnected(): Boolean = connected
        override fun isWifiConnected(): Boolean = wifi
    }

    private class FakeServiceController : DownloadServiceController {
        val starts = AtomicInteger(0)
        val stops = AtomicInteger(0)
        override fun startService() {
            starts.incrementAndGet()
        }

        override fun stopService() {
            stops.incrementAndGet()
        }
    }

    private class InMemoryAudioDao(
        initial: List<AudioEntity> = emptyList(),
        private val sourateMap: Map<Int, SourateEntity> = emptyMap(),
        private val reciteurMap: Map<Int, ReciteurEntity> = emptyMap()
    ) : AudioDao {
        private val stateFlow = MutableStateFlow(initial)
        private var nextId = (initial.maxOfOrNull { it.id } ?: 0L) + 1L

        private fun rows() = stateFlow.value

        override fun getAudiosByReciteur(reciteurId: Int): Flow<List<AudioEntity>> =
            stateFlow.map { list -> list.filter { it.reciteurId == reciteurId }.sortedWith(compareBy({ it.sourateNumero }, { it.partNumber })) }

        override suspend fun getAudiosByReciteurDirect(reciteurId: Int): List<AudioEntity> =
            rows().filter { it.reciteurId == reciteurId }.sortedWith(compareBy({ it.sourateNumero }, { it.partNumber }))

        override fun getAudiosBySourate(sourateId: Int): Flow<List<AudioEntity>> =
            stateFlow.map { list -> list.filter { it.sourateNumero == sourateId } }

        override suspend fun getAudioForSurahAndReciter(reciteurId: Int, sourateNumber: Int): AudioEntity? =
            rows().filter { it.reciteurId == reciteurId && it.sourateNumero == sourateNumber }.minByOrNull { it.partNumber }

        override suspend fun insertAll(audios: List<AudioEntity>) {
            audios.forEach { insertAudio(it) }
        }

        override suspend fun getAudioPartsForSurah(reciteurId: Int, sourateNumber: Int): List<AudioEntity> =
            rows().filter { it.reciteurId == reciteurId && it.sourateNumero == sourateNumber }.sortedBy { it.partNumber }

        override suspend fun getAudioByKey(reciteurId: Int, sourateNumero: Int, partNumber: Int): AudioEntity? =
            rows().firstOrNull { it.reciteurId == reciteurId && it.sourateNumero == sourateNumero && it.partNumber == partNumber }

        override suspend fun updateAudioByKey(
            reciteurId: Int,
            sourateNumero: Int,
            partNumber: Int,
            urlWeb: String,
            fbMessageId: String?,
            duree: Long
        ): Int {
            var updated = 0
            stateFlow.value = rows().map {
                if (it.reciteurId == reciteurId && it.sourateNumero == sourateNumero && it.partNumber == partNumber) {
                    updated++
                    it.copy(urlWeb = urlWeb, fbMessageId = fbMessageId, duree = duree)
                } else it
            }
            return updated
        }

        override suspend fun insertAudio(audio: AudioEntity): Long {
            val id = if (audio.id > 0L) audio.id else nextId++
            stateFlow.value = rows() + audio.copy(id = id)
            return id
        }

        override suspend fun deleteStalePartsForSurah(reciteurId: Int, sourateNumero: Int, maxPartNumber: Int) {
            stateFlow.value = rows().filterNot {
                it.reciteurId == reciteurId && it.sourateNumero == sourateNumero && it.partNumber > maxPartNumber
            }
        }

        override suspend fun updateLocalPath(audioId: Long, pathLocal: String?) {
            stateFlow.value = rows().map { if (it.id == audioId) it.copy(pathLocal = pathLocal) else it }
        }

        override suspend fun clearLocalPathForSurah(reciteurId: Int, sourateNumero: Int) {
            stateFlow.value = rows().map {
                if (it.reciteurId == reciteurId && it.sourateNumero == sourateNumero) it.copy(pathLocal = null) else it
            }
        }

        override suspend fun clearLocalPathsForReciter(reciteurId: Int) {
            stateFlow.value = rows().map {
                if (it.reciteurId == reciteurId) it.copy(pathLocal = null) else it
            }
        }

        override suspend fun clearLocalPathByPath(pathLocal: String) {
            stateFlow.value = rows().map { if (it.pathLocal == pathLocal) it.copy(pathLocal = null) else it }
        }

        override suspend fun clearAllLocalPaths() {
            stateFlow.value = rows().map { if (it.pathLocal != null) it.copy(pathLocal = null) else it }
        }

        override suspend fun getAllDownloadedAudiosDirect(): List<AudioEntity> =
            rows().filter { it.pathLocal != null }
                .sortedWith(compareBy({ it.reciteurId }, { it.sourateNumero }, { it.partNumber }))

        override suspend fun getAudioById(audioId: Long): AudioEntity? =
            rows().firstOrNull { it.id == audioId }

        override suspend fun getLocalPathsByFbMessageId(fbMessageId: String): List<String> =
            rows().filter { it.fbMessageId == fbMessageId && it.pathLocal != null }
                .sortedBy { it.id }
                .mapNotNull { it.pathLocal }

        override suspend fun getLocalPathsByUrlWeb(urlWeb: String): List<String> =
            rows().filter { it.urlWeb == urlWeb && it.pathLocal != null }
                .sortedBy { it.id }
                .mapNotNull { it.pathLocal }

        override suspend fun getStalePartsForSurah(reciteurId: Int, sourateNumero: Int, maxPartNumber: Int): List<AudioEntity> =
            rows().filter { it.reciteurId == reciteurId && it.sourateNumero == sourateNumero && it.partNumber > maxPartNumber }

        override suspend fun getDownloadedAudiosByReciteurDirect(reciteurId: Int): List<AudioEntity> =
            rows().filter { it.reciteurId == reciteurId && it.pathLocal != null }
                .sortedWith(compareBy({ it.sourateNumero }, { it.partNumber }))

        override fun getDownloadedTracks(): Flow<List<AudioDao.DownloadedAudioRecord>> =
            stateFlow.map { list ->
                list.filter { it.pathLocal != null }
                    .sortedWith(compareBy({ it.reciteurId }, { it.sourateNumero }, { it.partNumber }))
                    .mapNotNull { audio ->
                        val s = sourateMap[audio.sourateNumero] ?: return@mapNotNull null
                        val r = reciteurMap[audio.reciteurId] ?: return@mapNotNull null
                        AudioDao.DownloadedAudioRecord(audio, s, r)
                    }
            }
    }

    private class FakeSourateDao(private val map: Map<Int, SourateEntity>) : SourateDao {
        override fun getAllSourates(): Flow<List<SourateEntity>> = flowOf(map.values.toList())
        override suspend fun getAllSouratesDirect(): List<SourateEntity> = map.values.toList()
        override suspend fun getSourateById(id: Int): SourateEntity? = map[id]
        override suspend fun insertAll(sourates: List<SourateEntity>) {}
    }

    private class FakeReciteurDao(private val map: Map<Int, ReciteurEntity>) : ReciteurDao {
        override fun getAllReciteurs(): Flow<List<ReciteurEntity>> = flowOf(map.values.toList())
        override suspend fun getReciteurById(id: Int): ReciteurEntity? = map[id]
        override suspend fun insertAll(reciteurs: List<ReciteurEntity>) {}
        override suspend fun upsert(reciteur: ReciteurEntity) {}
        override suspend fun updateManifestVersion(id: Int, manifestVersion: Int) {}
    }

    private class FakePlaylistDao(private val itemsByPlaylist: Map<Int, List<Long>> = emptyMap()) : PlaylistDao {
        override fun getAllPlaylists(): LiveData<List<PlaylistEntity>> = MutableLiveData(emptyList())
        override fun getAllPlaylistsWithCount(): LiveData<List<PlaylistDao.PlaylistWithCount>> = MutableLiveData(emptyList())
        override suspend fun createPlaylist(playlist: PlaylistEntity): Long = 1L
        override suspend fun deletePlaylist(playlist: PlaylistEntity) {}
        override suspend fun updatePlaylist(playlist: PlaylistEntity) {}
        override fun getPlaylistItems(playlistId: Int): LiveData<List<PlaylistItemEntity>> = MutableLiveData(emptyList())
        override suspend fun getMaxOrderForPlaylist(playlistId: Int): Int? = null
        override suspend fun addPlaylistItem(item: PlaylistItemEntity) {}
        override suspend fun removePlaylistItem(item: PlaylistItemEntity) {}
        override suspend fun removePlaylistItems(items: List<PlaylistItemEntity>) {}
        override suspend fun getAudioIdsInPlaylist(playlistId: Int): List<Long> = itemsByPlaylist[playlistId].orEmpty()
        override suspend fun clearPlaylist(playlistId: Int) {}
        override suspend fun updatePlaylistItem(item: PlaylistItemEntity) {}
        override fun getPlaylistTracks(playlistId: Int): LiveData<List<PlaylistDao.PlaylistTrack>> = MutableLiveData(emptyList())
    }

    private class FakeFacebookApi(
        private val handler: suspend (String) -> retrofit2.Response<AttachmentResponse>
    ) : FacebookApiService {
        override suspend fun getMessageAttachments(
            messageId: String,
            fields: String,
            accessToken: String
        ): retrofit2.Response<AttachmentResponse> = handler(messageId)
    }

    private fun buildHttpResponse(
        request: Request,
        code: Int,
        bytes: ByteArray = ByteArray(0),
        contentType: String = "audio/mpeg",
        headers: Map<String, String> = emptyMap(),
        contentLengthOverride: Long = bytes.size.toLong(),
        streamOverride: InputStream? = null
    ): Response {
        val builder = Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message("HTTP $code")
        for ((k, v) in headers) {
            builder.header(k, v)
        }
        val mediaType = MediaType.parse(contentType)
        val body = if (streamOverride != null) {
            object : ResponseBody() {
                override fun contentType(): MediaType? = mediaType
                override fun contentLength(): Long = contentLengthOverride
                override fun source(): okio.BufferedSource = okio.Okio.buffer(okio.Okio.source(streamOverride))
            }
        } else {
            ResponseBody.create(mediaType, bytes)
        }
        return builder.body(body).build()
    }

    private fun makeSourate(num: Int) = SourateEntity(num, "سورة $num", "Surah $num", 7, "مكية")
    private fun makeReciter(id: Int, isZeroRated: Boolean) = ReciteurEntity(
        id = id,
        nom = "قارئ $id",
        imageUrl = "",
        description = null,
        isZeroRated = isZeroRated
    )

    private suspend fun awaitIdle(manager: AudioDownloadManager) {
        withTimeout(5_000L) {
            while (manager.activeSummary.value.isActive) {
                delay(20L)
            }
        }
    }

    private fun createManager(
        audioDao: InMemoryAudioDao,
        sourates: Map<Int, SourateEntity>,
        reciters: Map<Int, ReciteurEntity>,
        httpClient: OkHttpClient,
        messengerRepository: MessengerRepository = MessengerRepository(
            apiService = FakeFacebookApi { throw AssertionError("Unexpected FB call") },
            accessTokenProvider = { "tok" }
        ),
        networkChecker: FakeNetworkChecker = FakeNetworkChecker(),
        serviceController: FakeServiceController = FakeServiceController(),
        playlistDao: PlaylistDao = FakePlaylistDao(),
        wifiOnlyProvider: () -> Boolean = { false },
        freeSpaceProvider: (File) -> Long = { 200_000_000L },
        clock: () -> Long = System::currentTimeMillis
    ): AudioDownloadManager = AudioDownloadManager(
        downloadsRootDir = downloadsDir,
        audioDao = audioDao,
        sourateDao = FakeSourateDao(sourates),
        reciteurDao = FakeReciteurDao(reciters),
        playlistDao = playlistDao,
        messengerRepository = messengerRepository,
        baseOkHttpClient = httpClient,
        networkChecker = networkChecker,
        serviceController = serviceController,
        wifiOnlyProvider = wifiOnlyProvider,
        freeSpaceProvider = freeSpaceProvider,
        clock = clock,
        scope = testScope
    )

    // ── Tests ────────────────────────────────────────────────────────────

    @Test
    fun classicDownload_downloadsAtomicallyUpdatesDbAndSendsIdentityHeader() = runBlocking {
        val payload = ByteArray(1024) { (it % 127).toByte() }
        var seenAcceptEncoding: String? = null
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                seenAcceptEncoding = req.header("Accept-Encoding")
                buildHttpResponse(req, 200, payload)
            }
            .build()

        val sourates = mapOf(1 to makeSourate(1))
        val reciters = mapOf(2 to makeReciter(2, isZeroRated = false))
        val audio = AudioEntity(1L, 2, 1, 50_000L, "https://cdn.example.com/001.mp3", null, null, 1)
        val audioDao = InMemoryAudioDao(listOf(audio), sourates, reciters)
        val serviceCtrl = FakeServiceController()
        val manager = createManager(audioDao, sourates, reciters, client, serviceController = serviceCtrl)

        val result = manager.enqueueSurah(2, 1)
        assertEquals(EnqueueResult.Started(1), result)
        awaitIdle(manager)

        assertEquals("identity", seenAcceptEncoding)
        val updated = audioDao.getAudioById(1L)!!
        assertNotNull(updated.pathLocal)
        val finalFile = File(updated.pathLocal!!)
        assertTrue(finalFile.isFile)
        assertTrue(finalFile.name.endsWith(".mp3"))
        assertEquals(payload.size.toLong(), finalFile.length())
        assertEquals(
            SurahDownloadStatus.Downloaded(payload.size.toLong()),
            manager.taskStates.value[SurahDownloadKey(2, 1)]
        )
        assertTrue(serviceCtrl.starts.get() >= 1)
        assertTrue(serviceCtrl.stops.get() >= 1)
    }

    @Test
    fun zeroRatedDownload_refreshesExpiredCdnUrlOn403AndDerivesM4aExtension() = runBlocking {
        val payload = "m4a-audio-bytes".toByteArray()
        val resolveCalls = AtomicInteger(0)
        val fbApi = FakeFacebookApi {
            val n = resolveCalls.incrementAndGet()
            val url = if (n == 1) "https://cdn.fb.test/old" else "https://cdn.fb.test/fresh"
            retrofit2.Response.success(
                AttachmentResponse(
                    AttachmentWrapper(
                        listOf(AttachmentData("audio/mp4", payload.size.toLong(), VideoData(url), null))
                    )
                )
            )
        }
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                if (req.url().toString().endsWith("/old")) {
                    buildHttpResponse(req, 403)
                } else {
                    buildHttpResponse(req, 200, payload, contentType = "audio/mp4")
                }
            }
            .build()

        val sourates = mapOf(1 to makeSourate(1))
        val reciters = mapOf(1 to makeReciter(1, isZeroRated = true))
        val audio = AudioEntity(10L, 1, 1, 50_000L, "messenger://mid_1", null, "mid_1", 1)
        val audioDao = InMemoryAudioDao(listOf(audio), sourates, reciters)
        val manager = createManager(
            audioDao = audioDao,
            sourates = sourates,
            reciters = reciters,
            httpClient = client,
            messengerRepository = MessengerRepository(fbApi, { "tok" })
        )

        assertEquals(EnqueueResult.Started(1), manager.enqueueSurah(1, 1))
        awaitIdle(manager)

        assertEquals(2, resolveCalls.get())
        val updated = audioDao.getAudioById(10L)!!
        val file = File(updated.pathLocal!!)
        assertTrue(file.isFile)
        assertTrue(file.name.endsWith(".m4a"))
        assertEquals(payload.toList(), file.readBytes().toList())
    }

    @Test
    fun wifiOnlyStrict_blocksBothClassicAndZeroRatedOnEnqueueAndMidQueue() = runBlocking {
        val sourates = mapOf(1 to makeSourate(1), 2 to makeSourate(2))
        val reciters = mapOf(
            1 to makeReciter(1, isZeroRated = true),
            2 to makeReciter(2, isZeroRated = false)
        )
        val audios = listOf(
            AudioEntity(1L, 1, 1, 1000L, "messenger://m1", null, "m1", 1),
            AudioEntity(2L, 2, 1, 1000L, "https://cdn.example.com/001.mp3", null, null, 1),
            AudioEntity(3L, 2, 2, 1000L, "https://cdn.example.com/002.mp3", null, null, 1)
        )
        val audioDao = InMemoryAudioDao(audios, sourates, reciters)
        val net = FakeNetworkChecker(connected = true, wifi = false)
        val client = OkHttpClient.Builder()
            .addInterceptor { chain -> buildHttpResponse(chain.request(), 200, byteArrayOf(1, 2, 3)) }
            .build()
        val manager = createManager(
            audioDao = audioDao,
            sourates = sourates,
            reciters = reciters,
            httpClient = client,
            networkChecker = net,
            wifiOnlyProvider = { true }
        )

        // Enqueue blocked for BOTH zero-rated and classic when Wi-Fi is OFF
        assertEquals(EnqueueResult.BlockedByWifiOnly, manager.enqueueSurah(1, 1))
        assertEquals(EnqueueResult.BlockedByWifiOnly, manager.enqueueSurah(2, 1))

        // Offline check
        net.connected = false
        assertEquals(EnqueueResult.NoInternet, manager.enqueueSurah(1, 1))

        // Mid-queue Wi-Fi drop stops remaining batch immediately
        net.connected = true
        net.wifi = true
        val droppedClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val url = chain.request().url().toString()
                if (url.endsWith("001.mp3")) {
                    // Drop Wi-Fi before next queued surah
                    net.wifi = false
                    buildHttpResponse(chain.request(), 200, byteArrayOf(1, 2, 3))
                } else {
                    throw AssertionError("Second surah must not be fetched after Wi-Fi dropped")
                }
            }
            .build()
        val midQueueManager = createManager(
            audioDao = audioDao,
            sourates = sourates,
            reciters = reciters,
            httpClient = droppedClient,
            networkChecker = net,
            wifiOnlyProvider = { true }
        )
        val events = mutableListOf<DownloadEvent>()
        val eventJob = launch {
            midQueueManager.events.collect { events.add(it) }
        }
        delay(20L)

        assertEquals(EnqueueResult.Started(2), midQueueManager.enqueueReciter(2))
        awaitIdle(midQueueManager)
        delay(50L)
        eventJob.cancel()

        assertNotNull(audioDao.getAudioById(2L)?.pathLocal)
        assertNull(audioDao.getAudioById(3L)?.pathLocal)
        assertTrue(
            events.any {
                it is DownloadEvent.Error &&
                    it.key == SurahDownloadKey(2, 2) &&
                    it.errorType == DownloadErrorType.WIFI_ONLY_BLOCKED
            }
        )
    }

    @Test
    fun rangeResume206_and416Recovery_workCleanly() = runBlocking {
        val fullBytes = "0123456789ABCDEF".toByteArray()
        val reciterDir = File(downloadsDir, "r_2").apply { mkdirs() }
        val existingPart = File(reciterDir, "s_1_p_1.mp3.part").apply {
            writeBytes(fullBytes.copyOfRange(0, 6))
        }
        var seenRange: String? = null
        val client206 = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                seenRange = req.header("Range")
                val tail = fullBytes.copyOfRange(6, fullBytes.size)
                buildHttpResponse(
                    req,
                    206,
                    tail,
                    headers = mapOf("Content-Range" to "bytes 6-${fullBytes.size - 1}/${fullBytes.size}")
                )
            }
            .build()

        val sourates = mapOf(1 to makeSourate(1), 2 to makeSourate(2))
        val reciters = mapOf(2 to makeReciter(2, isZeroRated = false))
        val audioDao = InMemoryAudioDao(
            listOf(
                AudioEntity(1L, 2, 1, 1000L, "https://cdn.example.com/001.mp3", null, null, 1),
                AudioEntity(2L, 2, 2, 1000L, "https://cdn.example.com/002.mp3", null, null, 1)
            ),
            sourates,
            reciters
        )
        val manager206 = createManager(audioDao, sourates, reciters, client206)
        assertEquals(EnqueueResult.Started(1), manager206.enqueueSurah(2, 1))
        awaitIdle(manager206)

        assertEquals("bytes=6-", seenRange)
        assertFalse(existingPart.exists())
        val finalFile1 = File(audioDao.getAudioById(1L)!!.pathLocal!!)
        assertEquals(fullBytes.toList(), finalFile1.readBytes().toList())

        // Now test 416 recovery: stale oversized .part file triggers retry from 0
        File(reciterDir, "s_2_p_1.mp3.part").writeBytes(ByteArray(50) { 9 })
        val attempts = AtomicInteger(0)
        val client416 = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val attempt = attempts.incrementAndGet()
                if (attempt == 1) {
                    assertEquals("bytes=50-", req.header("Range"))
                    buildHttpResponse(req, 416)
                } else {
                    assertNull(req.header("Range"))
                    buildHttpResponse(req, 200, fullBytes)
                }
            }
            .build()
        val manager416 = createManager(audioDao, sourates, reciters, client416)
        assertEquals(EnqueueResult.Started(1), manager416.enqueueSurah(2, 2))
        awaitIdle(manager416)

        assertEquals(2, attempts.get())
        val finalFile2 = File(audioDao.getAudioById(2L)!!.pathLocal!!)
        assertEquals(fullBytes.toList(), finalFile2.readBytes().toList())
    }

    @Test
    fun storageFull_blocksBeforeRequestAndAfterHeaders() = runBlocking {
        val sourates = mapOf(1 to makeSourate(1))
        val reciters = mapOf(2 to makeReciter(2, isZeroRated = false))
        val audioDao = InMemoryAudioDao(
            listOf(AudioEntity(1L, 2, 1, 1000L, "https://cdn.example.com/001.mp3", null, null, 1)),
            sourates,
            reciters
        )
        val httpCalled = AtomicInteger(0)
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                httpCalled.incrementAndGet()
                buildHttpResponse(
                    chain.request(),
                    200,
                    streamOverride = ByteArrayInputStream(byteArrayOf(1, 2, 3)),
                    contentLengthOverride = 40_000_000L
                )
            }
            .build()

        // Before request: < 25 MB free
        val lowSpaceMgr = createManager(
            audioDao, sourates, reciters, client,
            freeSpaceProvider = { 10_000_000L }
        )
        assertEquals(EnqueueResult.Started(1), lowSpaceMgr.enqueueSurah(2, 1))
        awaitIdle(lowSpaceMgr)
        assertEquals(0, httpCalled.get())
        assertEquals(
            SurahDownloadStatus.Failed(DownloadErrorType.STORAGE_FULL),
            lowSpaceMgr.taskStates.value[SurahDownloadKey(2, 1)]
        )

        // After headers: 30 MB free, but file is 40 MB (+ 25 MB headroom)
        val headerSpaceMgr = createManager(
            audioDao, sourates, reciters, client,
            freeSpaceProvider = { 30_000_000L }
        )
        assertEquals(EnqueueResult.Started(1), headerSpaceMgr.enqueueSurah(2, 1))
        awaitIdle(headerSpaceMgr)
        assertEquals(1, httpCalled.get())
        assertEquals(
            SurahDownloadStatus.Failed(DownloadErrorType.STORAGE_FULL),
            headerSpaceMgr.taskStates.value[SurahDownloadKey(2, 1)]
        )
    }

    @Test
    fun cancelAll_cleansOrPreservesPartFilesAccordingToFlag() = runBlocking {
        val sourates = mapOf(1 to makeSourate(1))
        val reciters = mapOf(2 to makeReciter(2, isZeroRated = false))
        val audioDao = InMemoryAudioDao(
            listOf(AudioEntity(1L, 2, 1, 1000L, "https://cdn.example.com/001.mp3", null, null, 1)),
            sourates,
            reciters
        )

        val startedLatch = CountDownLatch(1)
        val releaseLatch = CountDownLatch(1)
        val slowClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val call = chain.call()
                val stream = object : InputStream() {
                    private var emitted = false
                    override fun read(): Int {
                        if (!emitted) {
                            emitted = true
                            startedLatch.countDown()
                            return 42
                        }
                        while (releaseLatch.count > 0 && !call.isCanceled) {
                            try {
                                releaseLatch.await(10L, java.util.concurrent.TimeUnit.MILLISECONDS)
                            } catch (_: InterruptedException) {
                                throw IOException("interrupted")
                            }
                        }
                        if (call.isCanceled) throw IOException("canceled")
                        return -1
                    }
                }
                buildHttpResponse(chain.request(), 200, streamOverride = stream, contentLengthOverride = 1000L)
            }
            .build()

        val mgrPreserve = createManager(audioDao, sourates, reciters, slowClient)
        assertEquals(EnqueueResult.Started(1), mgrPreserve.enqueueSurah(2, 1))
        startedLatch.await()
        delay(30L)
        mgrPreserve.cancelAll(preservePartFiles = true)
        releaseLatch.countDown()
        val partFile = File(downloadsDir, "r_2/s_1_p_1.mp3.part")
        assertTrue("Expected .part file preserved when preservePartFiles=true", partFile.exists())

        // Now cancel with preservePartFiles=false
        val startedLatch2 = CountDownLatch(1)
        val releaseLatch2 = CountDownLatch(1)
        val slowClient2 = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val call = chain.call()
                val stream = object : InputStream() {
                    private var emitted = false
                    override fun read(): Int {
                        if (!emitted) {
                            emitted = true
                            startedLatch2.countDown()
                            return 42
                        }
                        while (releaseLatch2.count > 0 && !call.isCanceled) {
                            try {
                                releaseLatch2.await(10L, java.util.concurrent.TimeUnit.MILLISECONDS)
                            } catch (_: InterruptedException) {
                                throw IOException("interrupted")
                            }
                        }
                        if (call.isCanceled) throw IOException("canceled")
                        return -1
                    }
                }
                buildHttpResponse(chain.request(), 200, streamOverride = stream, contentLengthOverride = 1000L)
            }
            .build()
        val mgrDelete = createManager(audioDao, sourates, reciters, slowClient2)
        assertEquals(EnqueueResult.Started(1), mgrDelete.enqueueSurah(2, 1))
        startedLatch2.await()
        delay(30L)
        mgrDelete.cancelAll(preservePartFiles = false)
        releaseLatch2.countDown()
        assertFalse("Expected .part file deleted when preservePartFiles=false", partFile.exists())
    }

    @Test
    fun deleteSurahReciterAndAll_removeFilesAndClearDbPaths() = runBlocking {
        val sourates = mapOf(1 to makeSourate(1), 2 to makeSourate(2))
        val reciters = mapOf(1 to makeReciter(1, true), 2 to makeReciter(2, false))
        val r1Dir = File(downloadsDir, "r_1").apply { mkdirs() }
        val r2Dir = File(downloadsDir, "r_2").apply { mkdirs() }
        val f1 = File(r1Dir, "s_1_p_1.mp3").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val f2 = File(r1Dir, "s_2_p_1.mp3").apply { writeBytes(byteArrayOf(4, 5, 6)) }
        val f3 = File(r2Dir, "s_1_p_1.mp3").apply { writeBytes(byteArrayOf(7, 8, 9)) }

        val audioDao = InMemoryAudioDao(
            listOf(
                AudioEntity(1L, 1, 1, 1000L, "messenger://m1", f1.absolutePath, "m1", 1),
                AudioEntity(2L, 1, 2, 1000L, "messenger://m2", f2.absolutePath, "m2", 1),
                AudioEntity(3L, 2, 1, 1000L, "https://cdn.example.com/001.mp3", f3.absolutePath, null, 1)
            ),
            sourates,
            reciters
        )
        val manager = createManager(audioDao, sourates, reciters, OkHttpClient())

        manager.deleteSurahDownload(1, 1)
        assertFalse(f1.exists())
        assertNull(audioDao.getAudioById(1L)?.pathLocal)
        assertTrue(f2.exists())

        manager.deleteReciterDownloads(1)
        assertFalse(f2.exists())
        assertNull(audioDao.getAudioById(2L)?.pathLocal)
        assertTrue(f3.exists())

        manager.deleteAllDownloads()
        assertFalse(f3.exists())
        assertNull(audioDao.getAudioById(3L)?.pathLocal)
        assertEquals(0L, manager.totalDownloadedBytes.first())
    }

    @Test
    fun reconcileDownloads_isBidirectionalAndHandlesStaleParts() = runBlocking {
        val now = 100_000_000_000L
        val r1Dir = File(downloadsDir, "r_1").apply { mkdirs() }
        val validFile = File(r1Dir, "s_1_p_1.mp3").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
        val zeroByteFile = File(r1Dir, "s_2_p_1.mp3").apply { writeBytes(ByteArray(0)) }
        val orphanFile = File(r1Dir, "s_99_p_1.mp3").apply {
            writeBytes(byteArrayOf(5, 6))
            setLastModified(now - 5_000L)
        }
        val freshUnreferencedFile = File(r1Dir, "s_98_p_1.mp3").apply {
            writeBytes(byteArrayOf(11, 12))
            setLastModified(now - 500L)
        }
        val stalePart = File(r1Dir, "s_3_p_1.mp3.part").apply {
            writeBytes(byteArrayOf(7, 8))
            setLastModified(now - AudioDownloadManager.STALE_PART_AGE_MS - 1_000L)
        }
        val freshPart = File(r1Dir, "s_4_p_1.mp3.part").apply {
            writeBytes(byteArrayOf(9, 10))
            setLastModified(now - 60_000L)
        }

        val sourates = mapOf(1 to makeSourate(1), 2 to makeSourate(2), 3 to makeSourate(3))
        val reciters = mapOf(1 to makeReciter(1, true))
        val audioDao = InMemoryAudioDao(
            listOf(
                AudioEntity(1L, 1, 1, 1000L, "messenger://m1", validFile.absolutePath, "m1", 1),
                AudioEntity(2L, 1, 2, 1000L, "messenger://m2", zeroByteFile.absolutePath, "m2", 1),
                AudioEntity(3L, 1, 3, 1000L, "messenger://m3", File(r1Dir, "missing.mp3").absolutePath, "m3", 1)
            ),
            sourates,
            reciters
        )
        val manager = createManager(audioDao, sourates, reciters, OkHttpClient(), clock = { now })
        manager.reconcileDownloads()

        assertEquals(validFile.absolutePath, audioDao.getAudioById(1L)?.pathLocal)
        assertNull(audioDao.getAudioById(2L)?.pathLocal)
        assertNull(audioDao.getAudioById(3L)?.pathLocal)
        assertTrue(validFile.exists())
        assertFalse(zeroByteFile.exists())
        assertFalse(orphanFile.exists())
        assertTrue(freshUnreferencedFile.exists())
        assertFalse(stalePart.exists())
        assertTrue(freshPart.exists())
    }

    @Test
    fun groupDownloadedRecords_handlesMultiPartMissingAndIncompleteParts() {
        val s1 = makeSourate(1)
        val s2 = makeSourate(2)
        val r1 = makeReciter(1, true)
        val records = listOf(
            AudioDao.DownloadedAudioRecord(AudioEntity(1L, 1, 1, 1000L, "messenger://m1", "/ok/1.mp3", "m1", 1), s1, r1),
            AudioDao.DownloadedAudioRecord(AudioEntity(2L, 1, 2, 1000L, "messenger://m2_p1", "/ok/2_p1.mp3", "m2_p1", 1), s2, r1),
            AudioDao.DownloadedAudioRecord(AudioEntity(3L, 1, 2, 1000L, "messenger://m2_p2", "/ok/2_p2.mp3", "m2_p2", 2), s2, r1)
        )
        val sizes = mapOf("/ok/1.mp3" to 100L, "/ok/2_p1.mp3" to 200L, "/ok/2_p2.mp3" to 300L)

        // All parts present
        val groupedAll = groupDownloadedRecords(
            records = records,
            fileSizeProvider = { sizes[it] ?: 0L },
            allPartsCountByKey = mapOf(SurahDownloadKey(1, 1) to 1, SurahDownloadKey(1, 2) to 2)
        )
        assertEquals(1, groupedAll.size)
        assertEquals(600L, groupedAll[0].totalSizeBytes)
        assertEquals(listOf(1, 2), groupedAll[0].surahs.map { it.sourate.numero })
        assertEquals(500L, groupedAll[0].surahs[1].totalSizeBytes)

        // Expected 3 parts for surah 2 -> excluded
        val groupedIncomplete = groupDownloadedRecords(
            records = records,
            fileSizeProvider = { sizes[it] ?: 0L },
            allPartsCountByKey = mapOf(SurahDownloadKey(1, 1) to 1, SurahDownloadKey(1, 2) to 3)
        )
        assertEquals(listOf(1), groupedIncomplete[0].surahs.map { it.sourate.numero })

        // Part 2 file is 0-byte -> entire surah 2 excluded
        val groupedZeroByte = groupDownloadedRecords(
            records = records,
            fileSizeProvider = { if (it == "/ok/2_p2.mp3") 0L else sizes[it] ?: 0L }
        )
        assertEquals(listOf(1), groupedZeroByte[0].surahs.map { it.sourate.numero })
    }

    @Test
    fun arabicFormattingHelpers_handleUnitsBoundariesAndDigitPreference() {
        DigitHelper.useArabicIndic = true
        assertEquals("٠ بايت", 0L.formatFileSizeArabic())
        assertEquals("٠ بايت", (-50L).formatFileSizeArabic())
        assertEquals("٥١٢ بايت", 512L.formatFileSizeArabic())
        assertEquals("١ ك.ب", 1024L.formatFileSizeArabic())
        assertEquals("١٫٥ ك.ب", 1536L.formatFileSizeArabic())
        assertEquals("٢٫٥ م.ب", (2L * 1024 * 1024 + 512 * 1024).formatFileSizeArabic())
        assertEquals("١٫٥ ج.ب", (1024L * 1024 * 1024 + 512L * 1024 * 1024).formatFileSizeArabic())
        assertEquals("٠٪", 0.formatPercentArabic())
        assertEquals("٤٥٪", 45.formatPercentArabic())
        assertEquals("١٠٠٪", 120.formatPercentArabic())

        DigitHelper.useArabicIndic = false
        assertEquals("0 بايت", 0L.formatFileSizeArabic())
        assertEquals("1.5 ك.ب", 1536L.formatFileSizeArabic())
        assertEquals("2.5 م.ب", (2L * 1024 * 1024 + 512 * 1024).formatFileSizeArabic())
        assertEquals("45%", 45.formatPercentArabic())
        assertEquals("100%", 100.formatPercentArabic())
    }

    @Test
    fun chunkedZeroRatedDownload_succeedsDespiteAdvisorySizeMismatchWithout416Loop() = runBlocking {
        val payload = "transcoded-chunked-audio-bytes-12345".toByteArray()
        val advisoryWrongSize = payload.size.toLong() + 500L
        val httpCalls = AtomicInteger(0)

        val fbApi = FakeFacebookApi {
            retrofit2.Response.success(
                AttachmentResponse(
                    AttachmentWrapper(
                        listOf(
                            AttachmentData(
                                mimeType = "audio/mp4",
                                size = advisoryWrongSize,
                                videoData = VideoData("https://cdn.fb.test/chunked"),
                                fileUrl = null
                            )
                        )
                    )
                )
            )
        }
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                httpCalls.incrementAndGet()
                val req = chain.request()
                assertNull("Should not loop with Range retry", req.header("Range"))
                buildHttpResponse(
                    request = req,
                    code = 200,
                    contentType = "audio/mp4",
                    streamOverride = ByteArrayInputStream(payload),
                    contentLengthOverride = -1L
                )
            }
            .build()

        val sourates = mapOf(1 to makeSourate(1))
        val reciters = mapOf(1 to makeReciter(1, isZeroRated = true))
        val audio = AudioEntity(20L, 1, 1, 50_000L, "messenger://mid_chunked", null, "mid_chunked", 1)
        val audioDao = InMemoryAudioDao(listOf(audio), sourates, reciters)
        val manager = createManager(
            audioDao = audioDao,
            sourates = sourates,
            reciters = reciters,
            httpClient = client,
            messengerRepository = MessengerRepository(fbApi, { "tok" })
        )

        assertEquals(EnqueueResult.Started(1), manager.enqueueSurah(1, 1))
        awaitIdle(manager)

        assertEquals(1, httpCalls.get())
        val updated = audioDao.getAudioById(20L)!!
        assertNotNull(updated.pathLocal)
        val finalFile = File(updated.pathLocal!!)
        assertTrue(finalFile.isFile)
        assertEquals(payload.toList(), finalFile.readBytes().toList())
        assertEquals(
            SurahDownloadStatus.Downloaded(payload.size.toLong()),
            manager.taskStates.value[SurahDownloadKey(1, 1)]
        )
    }

    @Test
    fun enqueueKeys_fastFinishDoesNotLeaveActiveSummaryStuck() = runBlocking {
        val sourates = mapOf(1 to makeSourate(1))
        val reciters = mapOf(2 to makeReciter(2, isZeroRated = false))
        val audio = AudioEntity(30L, 2, 1, 1000L, "https://cdn.example.com/001.mp3", null, null, 1)
        val audioDao = InMemoryAudioDao(listOf(audio), sourates, reciters)
        val net = FakeNetworkChecker(connected = true, wifi = true)
        val client = OkHttpClient.Builder()
            .addInterceptor { chain -> buildHttpResponse(chain.request(), 200, byteArrayOf(1, 2, 3)) }
            .build()

        // Use an Unconfined scope and drop network inside startService() so runQueueLoop
        // finishes synchronously inside enqueueKeys() before enqueueSurah() returns.
        val immediateScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            var managerRef: AudioDownloadManager? = null
            var sawActiveAtStart = false
            val serviceCtrl = object : DownloadServiceController {
                val starts = AtomicInteger(0)
                val stops = AtomicInteger(0)
                override fun startService() {
                    starts.incrementAndGet()
                    sawActiveAtStart = managerRef?.activeSummary?.value?.isActive == true
                    net.connected = false
                }

                override fun stopService() {
                    stops.incrementAndGet()
                }
            }
            val manager = AudioDownloadManager(
                downloadsRootDir = downloadsDir,
                audioDao = audioDao,
                sourateDao = FakeSourateDao(sourates),
                reciteurDao = FakeReciteurDao(reciters),
                playlistDao = FakePlaylistDao(),
                messengerRepository = MessengerRepository(
                    apiService = FakeFacebookApi { throw AssertionError("Unexpected FB call") },
                    accessTokenProvider = { "tok" }
                ),
                baseOkHttpClient = client,
                networkChecker = net,
                serviceController = serviceCtrl,
                wifiOnlyProvider = { false },
                freeSpaceProvider = { 200_000_000L },
                scope = immediateScope
            )
            managerRef = manager

            assertEquals(EnqueueResult.Started(1), manager.enqueueSurah(2, 1))
            assertTrue(sawActiveAtStart)
            assertFalse("Fast-finished download must not leave activeSummary.isActive == true", manager.activeSummary.value.isActive)
            assertEquals(
                SurahDownloadStatus.Failed(DownloadErrorType.NO_INTERNET),
                manager.taskStates.value[SurahDownloadKey(2, 1)]
            )
            assertTrue(serviceCtrl.starts.get() >= 1)
            assertTrue(serviceCtrl.stops.get() >= 1)
        } finally {
            immediateScope.cancel()
        }
    }

    @Test
    fun deleteSurahDownload_duringActiveDownloadDoesNotResurrectFileOrDbPath() = runBlocking {
        val sourates = mapOf(1 to makeSourate(1))
        val reciters = mapOf(2 to makeReciter(2, isZeroRated = false))
        val audio = AudioEntity(40L, 2, 1, 1000L, "https://cdn.example.com/001.mp3", null, null, 1)
        val audioDao = InMemoryAudioDao(listOf(audio), sourates, reciters)

        val startedLatch = CountDownLatch(1)
        val allowFinishLatch = CountDownLatch(1)
        val payload = ByteArray(512) { 7 }

        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val stream = object : InputStream() {
                    private var idx = 0
                    override fun read(): Int {
                        if (idx == 0) {
                            startedLatch.countDown()
                            allowFinishLatch.await(3, java.util.concurrent.TimeUnit.SECONDS)
                        }
                        return if (idx < payload.size) payload[idx++].toInt() and 0xFF else -1
                    }
                }
                buildHttpResponse(
                    chain.request(),
                    200,
                    streamOverride = stream,
                    contentLengthOverride = payload.size.toLong()
                )
            }
            .build()

        val manager = createManager(audioDao, sourates, reciters, client)
        assertEquals(EnqueueResult.Started(1), manager.enqueueSurah(2, 1))
        assertTrue(startedLatch.await(3, java.util.concurrent.TimeUnit.SECONDS))

        // Kick off deleteSurahDownload while download is mid-stream, then let stream return remaining bytes
        val deleteJob = launch(Dispatchers.IO) {
            manager.deleteSurahDownload(2, 1)
        }
        delay(30L)
        allowFinishLatch.countDown()
        deleteJob.join()
        awaitIdle(manager)

        assertNull("DB pathLocal must stay null after deleteSurahDownload", audioDao.getAudioById(40L)?.pathLocal)
        assertNull("Task state must not be resurrected to Downloaded", manager.taskStates.value[SurahDownloadKey(2, 1)])
        val reciterDir = File(downloadsDir, "r_2")
        val remainingFiles = reciterDir.listFiles()?.toList().orEmpty()
        assertTrue("Expected no resurrected files, found $remainingFiles", remainingFiles.isEmpty())
    }
}
