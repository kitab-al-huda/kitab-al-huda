package com.alfred.kitabalhuda.download

import android.os.StatFs
import android.util.Log
import com.alfred.kitabalhuda.database.dao.AudioDao
import com.alfred.kitabalhuda.database.dao.PlaylistDao
import com.alfred.kitabalhuda.database.dao.ReciteurDao
import com.alfred.kitabalhuda.database.dao.SourateDao
import com.alfred.kitabalhuda.database.entity.AudioEntity
import com.alfred.kitabalhuda.repository.AudioResolutionResult
import com.alfred.kitabalhuda.repository.MessengerRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.coroutineContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class AudioDownloadManager(
    private val downloadsRootDir: File,
    private val audioDao: AudioDao,
    private val sourateDao: SourateDao,
    private val reciteurDao: ReciteurDao,
    private val playlistDao: PlaylistDao,
    private val messengerRepository: MessengerRepository,
    baseOkHttpClient: OkHttpClient,
    private val networkChecker: DownloadNetworkChecker,
    private val serviceController: DownloadServiceController,
    private val wifiOnlyProvider: () -> Boolean,
    private val freeSpaceProvider: (File) -> Long = { dir ->
        dir.mkdirs()
        StatFs(dir.absolutePath).availableBytes
    },
    private val clock: () -> Long = System::currentTimeMillis,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
) {

    companion object {
        private const val TAG = "AudioDownloadManager"
        internal const val MIN_FREE_SPACE_BYTES = 25_000_000L
        internal const val MAX_CONSECUTIVE_TRANSIENT_ERRORS = 3
        internal const val STALE_PART_AGE_MS = 7L * 24L * 60L * 60L * 1000L
        private const val BUFFER_SIZE_BYTES = 16 * 1024
        private const val PROGRESS_EMIT_INTERVAL_MS = 200L
        private const val CONNECT_TIMEOUT_SECONDS = 15L
        private const val READ_TIMEOUT_SECONDS = 60L
        private const val HTTP_PARTIAL_CONTENT = 206
        private const val HTTP_OK = 200
        private const val HTTP_FORBIDDEN = 403
        private const val HTTP_NOT_FOUND = 404
        private const val HTTP_GONE = 410
        private const val HTTP_RANGE_NOT_SATISFIABLE = 416

        internal fun resolveAudioExtension(mimeType: String?, url: String): String {
            val cleanMime = mimeType?.lowercase(Locale.US)?.substringBefore(";")?.trim().orEmpty()
            when {
                cleanMime.contains("aac") -> return "aac"
                cleanMime.contains("m4a") || cleanMime.contains("mp4") -> return "m4a"
                cleanMime.contains("mpeg") || cleanMime.contains("mp3") -> return "mp3"
            }

            val path = url.substringBefore("?").substringBefore("#").lowercase(Locale.US)
            return when {
                path.endsWith(".aac") -> "aac"
                path.endsWith(".m4a") -> "m4a"
                path.endsWith(".mp4") -> "mp4"
                path.endsWith(".mp3") -> "mp3"
                else -> "mp3"
            }
        }

        internal fun parseTotalLengthFromContentRange(header: String?): Long? {
            if (header.isNullOrBlank()) return null
            val slashIdx = header.lastIndexOf('/')
            if (slashIdx < 0 || slashIdx + 1 >= header.length) return null
            val totalPart = header.substring(slashIdx + 1).trim()
            if (totalPart == "*") return null
            return totalPart.toLongOrNull()?.takeIf { it > 0L }
        }
    }

    private val downloadClient: OkHttpClient = baseOkHttpClient.newBuilder()
        .connectTimeout(CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .readTimeout(READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .callTimeout(0L, TimeUnit.MILLISECONDS)
        .build()

    private val queueMutex = Mutex()
    private val pendingQueue = ArrayDeque<SurahDownloadKey>()
    private val queuedKeys = mutableSetOf<SurahDownloadKey>()
    private val cancelledKeys = mutableSetOf<SurahDownloadKey>()
    private val activeCall = AtomicReference<Call?>(null)
    private var activeKey: SurahDownloadKey? = null
    private var activeDeferred: CompletableDeferred<Unit>? = null
    private var activeReciterId: Int = -1
    private var currentSurahName: String = ""
    private var currentReciterName: String = ""
    private var batchCompleted: Int = 0
    private var batchTotal: Int = 0
    private var consecutiveTransientErrors: Int = 0
    private var workerJob: Job? = null
    private var isWorkerRunning: Boolean = false
    private var workerGeneration: Long = 0L
    @Volatile
    private var cancelAllPreservePartFiles: Boolean = false
    @Volatile
    private var cancelAllRequested: Boolean = false

    private val _taskStates = MutableStateFlow<Map<SurahDownloadKey, SurahDownloadStatus>>(emptyMap())
    val taskStates: StateFlow<Map<SurahDownloadKey, SurahDownloadStatus>> = _taskStates.asStateFlow()

    private val _activeSummary = MutableStateFlow(ActiveDownloadsSummary())
    val activeSummary: StateFlow<ActiveDownloadsSummary> = _activeSummary.asStateFlow()

    private val _events = MutableSharedFlow<DownloadEvent>(extraBufferCapacity = 32)
    val events: SharedFlow<DownloadEvent> = _events.asSharedFlow()

    val totalDownloadedBytes: Flow<Long> = audioDao.getDownloadedTracks()
        .map { records ->
            val seenPaths = mutableSetOf<String>()
            var sum = 0L
            for (record in records) {
                val path = record.audio.pathLocal ?: continue
                val file = File(path)
                val canonical = safeCanonicalPath(file)
                if (seenPaths.add(canonical)) {
                    val length = if (file.isFile) file.length() else 0L
                    if (length > 0L) sum += length
                }
            }
            sum
        }
        .flowOn(Dispatchers.IO)
        .distinctUntilChanged()

    fun isCellularConnection(): Boolean =
        networkChecker.isConnected() && !networkChecker.isWifiConnected()

    suspend fun enqueueSurah(reciteurId: Int, sourateNumero: Int): EnqueueResult {
        val key = SurahDownloadKey(reciteurId, sourateNumero)
        val alreadyDownloadedSize: Long? = withContext(Dispatchers.IO) {
            val parts = audioDao.getAudioPartsForSurah(reciteurId, sourateNumero)
            if (parts.isEmpty()) return@withContext -1L
            if (isSurahFullyDownloaded(parts)) parts.sumOf { fileLength(it.pathLocal) } else null
        }
        if (alreadyDownloadedSize == -1L) return EnqueueResult.NothingToDownload
        if (alreadyDownloadedSize != null) {
            updateTaskState(key, SurahDownloadStatus.Downloaded(alreadyDownloadedSize))
            return EnqueueResult.AlreadyDownloaded
        }

        precheckNetwork()?.let { return it }
        return enqueueKeys(listOf(key))
    }

    suspend fun enqueueReciter(reciteurId: Int): EnqueueResult {
        val (hasAudios, alreadyDownloaded, missingKeys) = withContext(Dispatchers.IO) {
            val allAudios = audioDao.getAudiosByReciteurDirect(reciteurId)
            if (allAudios.isEmpty()) return@withContext Triple(false, emptyList<Pair<SurahDownloadKey, Long>>(), emptyList<SurahDownloadKey>())

            val downloaded = mutableListOf<Pair<SurahDownloadKey, Long>>()
            val missing = mutableListOf<SurahDownloadKey>()
            val grouped = allAudios.groupBy { it.sourateNumero }.toSortedMap()
            for ((sourateNumero, parts) in grouped) {
                val key = SurahDownloadKey(reciteurId, sourateNumero)
                if (isSurahFullyDownloaded(parts)) {
                    downloaded.add(key to parts.sumOf { fileLength(it.pathLocal) })
                } else {
                    missing.add(key)
                }
            }
            Triple(true, downloaded, missing)
        }
        if (!hasAudios) return EnqueueResult.NothingToDownload
        for ((key, totalSize) in alreadyDownloaded) {
            updateTaskState(key, SurahDownloadStatus.Downloaded(totalSize))
        }
        if (missingKeys.isEmpty()) return EnqueueResult.AlreadyDownloaded

        precheckNetwork()?.let { return it }
        return enqueueKeys(missingKeys)
    }

    suspend fun enqueuePlaylist(playlistId: Int): EnqueueResult {
        val audioIds = withContext(Dispatchers.IO) {
            playlistDao.getAudioIdsInPlaylist(playlistId)
        }
        if (audioIds.isEmpty()) return EnqueueResult.NothingToDownload

        val keysOrdered = LinkedHashSet<SurahDownloadKey>()
        withContext(Dispatchers.IO) {
            for (audioId in audioIds) {
                val audio = audioDao.getAudioById(audioId) ?: continue
                keysOrdered.add(SurahDownloadKey(audio.reciteurId, audio.sourateNumero))
            }
        }
        if (keysOrdered.isEmpty()) return EnqueueResult.NothingToDownload

        val missingKeys = mutableListOf<SurahDownloadKey>()
        withContext(Dispatchers.IO) {
            for (key in keysOrdered) {
                val parts = audioDao.getAudioPartsForSurah(key.reciteurId, key.sourateNumero)
                if (parts.isEmpty()) continue
                if (isSurahFullyDownloaded(parts)) {
                    val totalSize = parts.sumOf { fileLength(it.pathLocal) }
                    updateTaskState(key, SurahDownloadStatus.Downloaded(totalSize))
                } else {
                    missingKeys.add(key)
                }
            }
        }
        if (missingKeys.isEmpty()) return EnqueueResult.AlreadyDownloaded

        precheckNetwork()?.let { return it }
        return enqueueKeys(missingKeys)
    }

    private fun precheckNetwork(): EnqueueResult? {
        if (!networkChecker.isConnected()) return EnqueueResult.NoInternet
        if (wifiOnlyProvider() && !networkChecker.isWifiConnected()) return EnqueueResult.BlockedByWifiOnly
        return null
    }

    private suspend fun enqueueKeys(keys: List<SurahDownloadKey>): EnqueueResult {
        val addedKeys = mutableListOf<SurahDownloadKey>()
        var shouldStartService = false
        var generationToLaunch: Long? = null

        queueMutex.withLock {
            for (key in keys) {
                cancelledKeys.remove(key)
                if (key == activeKey || key in queuedKeys) continue
                pendingQueue.addLast(key)
                queuedKeys.add(key)
                addedKeys.add(key)
            }
            if (addedKeys.isEmpty()) {
                return EnqueueResult.Started(0)
            }

            if (!isWorkerRunning) {
                isWorkerRunning = true
                cancelAllRequested = false
                cancelAllPreservePartFiles = false
                batchTotal = addedKeys.size
                batchCompleted = 0
                consecutiveTransientErrors = 0
                workerGeneration++
                generationToLaunch = workerGeneration
                shouldStartService = true
            } else {
                batchTotal += addedKeys.size
            }

            _taskStates.update { current ->
                val mutable = current.toMutableMap()
                for (key in addedKeys) {
                    mutable[key] = SurahDownloadStatus.Queued
                }
                mutable
            }

            val summarySnapshot = buildSummaryLocked(currentProgress = _activeSummary.value.currentProgress)
            _activeSummary.value = summarySnapshot
        }

        if (shouldStartService) {
            serviceController.startService()
        }
        if (generationToLaunch != null) {
            val gen = generationToLaunch!!
            val launched = scope.launch { runQueueLoop(gen) }
            queueMutex.withLock {
                if (workerGeneration == gen && isWorkerRunning) {
                    workerJob = launched
                }
            }
        }
        return EnqueueResult.Started(addedKeys.size)
    }

    suspend fun cancelSurah(reciteurId: Int, sourateNumero: Int) {
        val key = SurahDownloadKey(reciteurId, sourateNumero)
        var callToCancel: Call? = null
        var deferredToAwait: CompletableDeferred<Unit>? = null
        var removeFromTaskMap = false
        var summarySnapshot: ActiveDownloadsSummary? = null

        queueMutex.withLock {
            if (pendingQueue.remove(key)) {
                queuedKeys.remove(key)
                batchTotal = (batchTotal - 1).coerceAtLeast(batchCompleted)
                removeFromTaskMap = true
            }
            if (activeKey == key) {
                cancelledKeys.add(key)
                callToCancel = activeCall.get()
                deferredToAwait = activeDeferred
            }
            if (activeKey != null || pendingQueue.isNotEmpty()) {
                summarySnapshot = buildSummaryLocked(currentProgress = _activeSummary.value.currentProgress)
            }
        }

        callToCancel?.cancel()
        deferredToAwait?.await()
        if (removeFromTaskMap) {
            removeTaskState(key)
        }
        summarySnapshot?.let { snapshot ->
            if (snapshot.isActive) {
                _activeSummary.update { current -> if (current.isActive) snapshot else current }
            }
        }
    }

    suspend fun cancelAll(preservePartFiles: Boolean = false) {
        val removedQueued = mutableListOf<SurahDownloadKey>()
        val activeToCancel: SurahDownloadKey?
        val jobToCancel: Job?
        val callToCancel: Call?
        val cancelledGeneration: Long

        queueMutex.withLock {
            cancelAllRequested = true
            cancelAllPreservePartFiles = preservePartFiles
            workerGeneration++
            cancelledGeneration = workerGeneration
            removedQueued.addAll(pendingQueue)
            pendingQueue.clear()
            queuedKeys.clear()
            activeToCancel = activeKey
            if (activeToCancel != null) {
                cancelledKeys.add(activeToCancel)
            }
            jobToCancel = workerJob
            callToCancel = activeCall.get()
            workerJob = null
            isWorkerRunning = false
            activeKey = null
            activeDeferred = null
            activeReciterId = -1
            currentSurahName = ""
            currentReciterName = ""
            batchCompleted = 0
            batchTotal = 0
            consecutiveTransientErrors = 0
        }

        callToCancel?.cancel()
        jobToCancel?.cancel()
        if (jobToCancel != null) {
            runCatching { jobToCancel.join() }
        }

        val stillSameGeneration = queueMutex.withLock { workerGeneration == cancelledGeneration }
        if (!stillSameGeneration) {
            return
        }

        if (!preservePartFiles && activeToCancel != null) {
            withContext(Dispatchers.IO) {
                deletePartFilesForSurah(activeToCancel.reciteurId, activeToCancel.sourateNumero)
            }
        }

        _taskStates.update { current ->
            val mutable = current.toMutableMap()
            for (key in removedQueued) {
                mutable.remove(key)
            }
            if (activeToCancel != null && mutable[activeToCancel] is SurahDownloadStatus.Downloading) {
                mutable.remove(activeToCancel)
            }
            mutable
        }
        _activeSummary.value = ActiveDownloadsSummary()
        serviceController.stopService()
    }

    suspend fun deleteSurahDownload(reciteurId: Int, sourateNumero: Int) {
        cancelSurah(reciteurId, sourateNumero)
        withContext(Dispatchers.IO) {
            val parts = audioDao.getAudioPartsForSurah(reciteurId, sourateNumero)
            for (part in parts) {
                deleteFileQuietly(part.pathLocal)
            }
            deleteSurahFilesOnDisk(reciteurId, sourateNumero)
            audioDao.clearLocalPathForSurah(reciteurId, sourateNumero)
        }
        removeTaskState(SurahDownloadKey(reciteurId, sourateNumero))
    }

    suspend fun deleteReciterDownloads(reciteurId: Int) {
        var callToCancel: Call? = null
        var deferredToAwait: CompletableDeferred<Unit>? = null
        var summarySnapshot: ActiveDownloadsSummary? = null

        queueMutex.withLock {
            val iter = pendingQueue.iterator()
            while (iter.hasNext()) {
                val pending = iter.next()
                if (pending.reciteurId == reciteurId) {
                    iter.remove()
                    queuedKeys.remove(pending)
                    batchTotal = (batchTotal - 1).coerceAtLeast(batchCompleted)
                }
            }
            val active = activeKey
            if (active != null && active.reciteurId == reciteurId) {
                cancelledKeys.add(active)
                callToCancel = activeCall.get()
                deferredToAwait = activeDeferred
            }
            if (activeKey != null || pendingQueue.isNotEmpty()) {
                summarySnapshot = buildSummaryLocked(currentProgress = _activeSummary.value.currentProgress)
            }
        }

        callToCancel?.cancel()
        deferredToAwait?.await()
        summarySnapshot?.let { snapshot ->
            if (snapshot.isActive) {
                _activeSummary.update { current -> if (current.isActive) snapshot else current }
            }
        }

        withContext(Dispatchers.IO) {
            val downloaded = audioDao.getDownloadedAudiosByReciteurDirect(reciteurId)
            for (audio in downloaded) {
                deleteFileQuietly(audio.pathLocal)
            }
            val reciterDir = File(downloadsRootDir, "r_$reciteurId")
            if (reciterDir.exists()) {
                reciterDir.deleteRecursively()
            }
            audioDao.clearLocalPathsForReciter(reciteurId)
        }

        _taskStates.update { current ->
            current.filterKeys { it.reciteurId != reciteurId }
        }
    }

    suspend fun deleteAllDownloads() {
        cancelAll(preservePartFiles = false)
        withContext(Dispatchers.IO) {
            val allDownloaded = audioDao.getAllDownloadedAudiosDirect()
            for (audio in allDownloaded) {
                deleteFileQuietly(audio.pathLocal)
            }
            if (downloadsRootDir.exists()) {
                downloadsRootDir.deleteRecursively()
            }
            audioDao.clearAllLocalPaths()
        }
        _taskStates.value = emptyMap()
    }

    suspend fun reconcileDownloads() = withContext(Dispatchers.IO) {
        val snapshotTimeMs = clock()
        val isIdle = queueMutex.withLock { activeKey == null && pendingQueue.isEmpty() }

        val referencedPaths = mutableSetOf<String>()
        val dbRows = audioDao.getAllDownloadedAudiosDirect()
        for (audio in dbRows) {
            val path = audio.pathLocal
            if (path.isNullOrBlank()) {
                audioDao.updateLocalPath(audio.id, null)
                continue
            }
            val file = File(path)
            if (!file.isFile || file.length() <= 0L) {
                if (file.isFile) {
                    runCatching { file.delete() }
                }
                audioDao.updateLocalPath(audio.id, null)
            } else {
                referencedPaths.add(safeCanonicalPath(file))
            }
        }

        if (!isIdle || !downloadsRootDir.exists()) return@withContext

        val now = clock()
        downloadsRootDir.listFiles()?.forEach { entry ->
            if (entry.isDirectory) {
                entry.listFiles()?.forEach { file ->
                    reconcileSingleFile(file, referencedPaths, now, snapshotTimeMs)
                }
                queueMutex.withLock {
                    if (activeKey == null && pendingQueue.isEmpty() && entry.listFiles()?.isEmpty() == true) {
                        runCatching { entry.delete() }
                    }
                }
            } else {
                reconcileSingleFile(entry, referencedPaths, now, snapshotTimeMs)
            }
        }
    }

    private suspend fun reconcileSingleFile(
        file: File,
        referencedPaths: Set<String>,
        nowMs: Long,
        snapshotTimeMs: Long
    ) {
        if (!file.isFile) return
        if (file.name.endsWith(".part")) {
            if (nowMs - file.lastModified() > STALE_PART_AGE_MS) {
                queueMutex.withLock {
                    if (activeKey == null && pendingQueue.isEmpty()) {
                        runCatching { file.delete() }
                    }
                }
            }
            return
        }
        if (file.lastModified() >= snapshotTimeMs - 1_000L) {
            return
        }
        if (safeCanonicalPath(file) !in referencedPaths) {
            queueMutex.withLock {
                if (activeKey == null && pendingQueue.isEmpty()) {
                    runCatching { file.delete() }
                }
            }
        }
    }

    private suspend fun runQueueLoop(generation: Long) {
        var currentDeferred: CompletableDeferred<Unit>? = null
        try {
            while (true) {
                val key: SurahDownloadKey = queueMutex.withLock {
                    if (generation != workerGeneration || cancelAllRequested || pendingQueue.isEmpty()) {
                        if (generation == workerGeneration) {
                            activeKey = null
                            activeDeferred = null
                            activeReciterId = -1
                            currentSurahName = ""
                            currentReciterName = ""
                        }
                        return@runQueueLoop
                    }
                    val next = pendingQueue.removeFirst()
                    queuedKeys.remove(next)
                    val deferred = CompletableDeferred<Unit>()
                    activeKey = next
                    activeDeferred = deferred
                    activeReciterId = next.reciteurId
                    currentDeferred = deferred
                    next
                }

                try {
                    // Strict Wi-Fi-only and connectivity checks BEFORE every queued item
                    if (wifiOnlyProvider() && !networkChecker.isWifiConnected()) {
                        handleQueueAborted(key, DownloadErrorType.WIFI_ONLY_BLOCKED, generation)
                        return
                    }
                    if (!networkChecker.isConnected()) {
                        handleQueueAborted(key, DownloadErrorType.NO_INTERNET, generation)
                        return
                    }

                    val sourate = runCatching { sourateDao.getSourateById(key.sourateNumero) }.getOrNull()
                    val reciteur = runCatching { reciteurDao.getReciteurById(key.reciteurId) }.getOrNull()
                    val summary = queueMutex.withLock {
                        if (generation != workerGeneration || cancelAllRequested) {
                            null
                        } else {
                            currentSurahName = sourate?.nomArabe ?: ""
                            currentReciterName = reciteur?.nom ?: ""
                            buildSummaryLocked(currentProgress = 0f)
                        }
                    }
                    if (summary != null) {
                        _activeSummary.value = summary
                    }

                    val outcome = downloadSurah(key)
                    when (outcome) {
                        is SurahOutcome.Success -> {
                            val wasCancelled = queueMutex.withLock {
                                val cancelled = isKeyCancelledLocked(key) || generation != workerGeneration
                                cancelledKeys.remove(key)
                                if (!cancelled) {
                                    consecutiveTransientErrors = 0
                                    batchCompleted++
                                }
                                cancelled
                            }
                            if (wasCancelled) {
                                removeTaskState(key)
                            } else {
                                updateTaskState(key, SurahDownloadStatus.Downloaded(outcome.totalSizeBytes))
                            }
                        }

                        is SurahOutcome.Cancelled -> {
                            val preserve = queueMutex.withLock {
                                cancelledKeys.remove(key)
                                cancelAllPreservePartFiles
                            }
                            if (!preserve) {
                                deletePartFilesForSurah(key.reciteurId, key.sourateNumero)
                            }
                            removeTaskState(key)
                        }

                        is SurahOutcome.Failure -> {
                            val isCurrentGeneration = queueMutex.withLock {
                                cancelledKeys.remove(key)
                                generation == workerGeneration
                            }
                            updateTaskState(key, SurahDownloadStatus.Failed(outcome.errorType))
                            _events.tryEmit(DownloadEvent.Error(key, outcome.errorType))

                            val shouldStopBatch = queueMutex.withLock {
                                if (generation != workerGeneration) return@withLock true
                                if (outcome.isTransient) {
                                    consecutiveTransientErrors++
                                } else if (outcome.errorType == DownloadErrorType.NOT_FOUND) {
                                    consecutiveTransientErrors = 0
                                }
                                outcome.stopQueue ||
                                    (outcome.isTransient && consecutiveTransientErrors >= MAX_CONSECUTIVE_TRANSIENT_ERRORS)
                            }

                            if (shouldStopBatch) {
                                if (isCurrentGeneration) {
                                    clearRemainingPendingQueue()
                                }
                                return
                            }
                        }
                    }
                } finally {
                    withContext(NonCancellable) {
                        queueMutex.withLock {
                            if (generation == workerGeneration) {
                                if (activeKey == key) activeKey = null
                                if (activeDeferred === currentDeferred) activeDeferred = null
                            }
                            cancelledKeys.remove(key)
                        }
                    }
                    currentDeferred?.complete(Unit)
                    currentDeferred = null
                }
            }
        } catch (e: CancellationException) {
            currentDeferred?.complete(Unit)
            throw e
        } finally {
            val shouldStopService = withContext(NonCancellable) {
                queueMutex.withLock {
                    if (generation != workerGeneration) {
                        false
                    } else {
                        activeKey = null
                        activeDeferred = null
                        val stillActive = pendingQueue.isNotEmpty() && !cancelAllRequested
                        if (!stillActive) {
                            activeReciterId = -1
                            currentSurahName = ""
                            currentReciterName = ""
                            workerJob = null
                            isWorkerRunning = false
                        }
                        !stillActive
                    }
                }
            }
            currentDeferred?.complete(Unit)
            if (shouldStopService) {
                _activeSummary.value = ActiveDownloadsSummary()
                serviceController.stopService()
            }
        }
    }

    private suspend fun handleQueueAborted(
        key: SurahDownloadKey,
        errorType: DownloadErrorType,
        generation: Long
    ) {
        updateTaskState(key, SurahDownloadStatus.Failed(errorType))
        _events.tryEmit(DownloadEvent.Error(key, errorType))
        if (queueMutex.withLock { generation == workerGeneration }) {
            clearRemainingPendingQueue()
        }
    }

    private suspend fun clearRemainingPendingQueue() {
        val cleared = mutableListOf<SurahDownloadKey>()
        queueMutex.withLock {
            cleared.addAll(pendingQueue)
            pendingQueue.clear()
            queuedKeys.clear()
        }
        if (cleared.isNotEmpty()) {
            _taskStates.update { current ->
                val mutable = current.toMutableMap()
                for (key in cleared) {
                    mutable.remove(key)
                }
                mutable
            }
        }
    }

    private sealed class SurahOutcome {
        data class Success(val totalSizeBytes: Long) : SurahOutcome()
        data object Cancelled : SurahOutcome()
        data class Failure(
            val errorType: DownloadErrorType,
            val stopQueue: Boolean,
            val isTransient: Boolean
        ) : SurahOutcome()
    }

    private class PartDownloadException(
        val errorType: DownloadErrorType,
        val stopQueue: Boolean = false,
        val isTransient: Boolean = false
    ) : Exception(errorType.name)

    private suspend fun downloadSurah(key: SurahDownloadKey): SurahOutcome {
        val parts = audioDao.getAudioPartsForSurah(key.reciteurId, key.sourateNumero)
        if (parts.isEmpty()) {
            return SurahOutcome.Failure(DownloadErrorType.NOT_FOUND, stopQueue = false, isTransient = false)
        }

        val totalParts = parts.size
        var completedParts = 0
        var completedBytes = 0L

        updateTaskState(key, SurahDownloadStatus.Downloading(0f, 0L, 0L))

        for (part in parts) {
            if (isKeyCancelled(key)) return SurahOutcome.Cancelled
            if (isSurahPartAlreadyValid(part)) {
                val partLen = fileLength(part.pathLocal)
                completedParts++
                completedBytes += partLen
                continue
            }

            // Re-check strict Wi-Fi-only and connectivity before each part of a multi-part surah
            if (wifiOnlyProvider() && !networkChecker.isWifiConnected()) {
                return SurahOutcome.Failure(
                    errorType = DownloadErrorType.WIFI_ONLY_BLOCKED,
                    stopQueue = true,
                    isTransient = false
                )
            }
            if (!networkChecker.isConnected()) {
                return SurahOutcome.Failure(
                    errorType = DownloadErrorType.NO_INTERNET,
                    stopQueue = true,
                    isTransient = false
                )
            }

            try {
                val finalSize = downloadPart(
                    key = key,
                    part = part,
                    onPartProgress = { partBytes, partTotal ->
                        val partFraction = if (partTotal > 0L) {
                            (partBytes.toFloat() / partTotal.toFloat()).coerceIn(0f, 1f)
                        } else {
                            0f
                        }
                        val unifiedProgress = ((completedParts + partFraction) / totalParts.toFloat())
                            .coerceIn(0f, 1f)
                        val totalDownloaded = completedBytes + partBytes
                        val totalKnown = if (partTotal > 0L) {
                            completedBytes + partTotal
                        } else {
                            0L
                        }
                        updateTaskState(
                            key,
                            SurahDownloadStatus.Downloading(
                                progress = unifiedProgress,
                                bytesDownloaded = totalDownloaded,
                                totalBytes = totalKnown
                            )
                        )
                        _activeSummary.update { current ->
                            if (current.isActive) current.copy(currentProgress = unifiedProgress) else current
                        }
                    }
                )
                completedParts++
                completedBytes += finalSize
            } catch (e: CancellationException) {
                return if (isKeyCancelled(key) || cancelAllRequested) {
                    SurahOutcome.Cancelled
                } else {
                    throw e
                }
            } catch (e: PartDownloadException) {
                if (e.errorType == DownloadErrorType.CANCELLED) {
                    return SurahOutcome.Cancelled
                }
                return SurahOutcome.Failure(
                    errorType = e.errorType,
                    stopQueue = e.stopQueue,
                    isTransient = e.isTransient
                )
            } catch (e: IOException) {
                if (isKeyCancelled(key) || cancelAllRequested) {
                    return SurahOutcome.Cancelled
                }
                if (isStorageFullIoException(e)) {
                    return SurahOutcome.Failure(
                        errorType = DownloadErrorType.STORAGE_FULL,
                        stopQueue = true,
                        isTransient = false
                    )
                }
                safeLogWarn("I/O error downloading $key part=${part.partNumber}: ${e.javaClass.simpleName}")
                return SurahOutcome.Failure(
                    errorType = if (!networkChecker.isConnected()) {
                        DownloadErrorType.NO_INTERNET
                    } else {
                        DownloadErrorType.SERVER_ERROR
                    },
                    stopQueue = !networkChecker.isConnected(),
                    isTransient = true
                )
            } catch (e: Exception) {
                if (isKeyCancelled(key) || cancelAllRequested) {
                    return SurahOutcome.Cancelled
                }
                safeLogWarn("Unexpected error downloading $key part=${part.partNumber}: ${e.javaClass.simpleName}")
                return SurahOutcome.Failure(
                    errorType = DownloadErrorType.SERVER_ERROR,
                    stopQueue = false,
                    isTransient = true
                )
            }
        }

        return SurahOutcome.Success(completedBytes)
    }

    private suspend fun downloadPart(
        key: SurahDownloadKey,
        part: AudioEntity,
        onPartProgress: (bytesDownloaded: Long, totalBytes: Long) -> Unit
    ): Long {
        if (freeSpaceProvider(downloadsRootDir) < MIN_FREE_SPACE_BYTES) {
            throw PartDownloadException(DownloadErrorType.STORAGE_FULL, stopQueue = true)
        }

        val isZeroRated = !part.fbMessageId.isNullOrBlank()
        var forceRefreshDone = false
        var rangeResetDone = false
        var currentUrl: String
        var currentMimeType: String?
        var knownSizeBytes: Long?

        if (isZeroRated) {
            val resolved = resolveZeroRated(part.fbMessageId!!, forceRefresh = false)
            currentUrl = resolved.url
            currentMimeType = resolved.mimeType
            knownSizeBytes = resolved.sizeBytes
        } else {
            currentUrl = part.urlWeb
            currentMimeType = null
            knownSizeBytes = null
        }

        while (true) {
            coroutineContext.ensureActive()
            if (isKeyCancelled(key)) throw PartDownloadException(DownloadErrorType.CANCELLED)

            val ext = resolveAudioExtension(currentMimeType, currentUrl)
            val reciterDir = File(downloadsRootDir, "r_${part.reciteurId}")
            reciterDir.mkdirs()
            val finalFile = File(reciterDir, "s_${part.sourateNumero}_p_${part.partNumber}.$ext")
            val partFile = File(reciterDir, "s_${part.sourateNumero}_p_${part.partNumber}.$ext.part")

            val existingLen = if (partFile.isFile) partFile.length() else 0L
            val useRange = existingLen > 0L

            val requestBuilder = Request.Builder()
                .url(currentUrl)
                .header("Accept-Encoding", "identity")
            if (useRange) {
                requestBuilder.header("Range", "bytes=$existingLen-")
            }

            val call = downloadClient.newCall(requestBuilder.build())
            activeCall.set(call)
            if (isKeyCancelled(key)) {
                activeCall.compareAndSet(call, null)
                call.cancel()
                throw PartDownloadException(DownloadErrorType.CANCELLED)
            }
            val response = try {
                awaitResponse(call)
            } catch (e: IOException) {
                if (isKeyCancelled(key) || cancelAllRequested) {
                    throw PartDownloadException(DownloadErrorType.CANCELLED)
                }
                throw e
            }

            val outcome = try {
                response.use { resp ->
                    val code = resp.code()

                    if (isZeroRated && (code == HTTP_FORBIDDEN || code == HTTP_GONE) && !forceRefreshDone) {
                        forceRefreshDone = true
                        val refreshed = resolveZeroRated(part.fbMessageId!!, forceRefresh = true)
                        val newExt = resolveAudioExtension(refreshed.mimeType, refreshed.url)
                        if (newExt != ext) {
                            runCatching { partFile.delete() }
                        }
                        currentUrl = refreshed.url
                        currentMimeType = refreshed.mimeType
                        knownSizeBytes = refreshed.sizeBytes
                        return@use RetrySignal
                    }

                    if (code == HTTP_RANGE_NOT_SATISFIABLE && useRange && !rangeResetDone) {
                        rangeResetDone = true
                        runCatching { partFile.delete() }
                        return@use RetrySignal
                    }

                    if (code == HTTP_NOT_FOUND || code == HTTP_GONE) {
                        throw PartDownloadException(DownloadErrorType.NOT_FOUND, stopQueue = false)
                    }

                    if (code != HTTP_OK && code != HTTP_PARTIAL_CONTENT) {
                        throw PartDownloadException(
                            DownloadErrorType.SERVER_ERROR,
                            stopQueue = false,
                            isTransient = true
                        )
                    }

                    val body = resp.body()
                        ?: throw PartDownloadException(
                            DownloadErrorType.SERVER_ERROR,
                            stopQueue = false,
                            isTransient = true
                        )
                    val bodyLength = body.contentLength()
                    val appendMode: Boolean
                    val startOffset: Long
                    val authoritativeExpectedTotal: Long
                    val progressExpectedTotal: Long
                    val remainingBytes: Long

                    if (code == HTTP_PARTIAL_CONTENT && useRange) {
                        val contentRange = resp.header("Content-Range")
                        if (contentRange == null || !contentRange.startsWith("bytes $existingLen-")) {
                            if (!rangeResetDone) {
                                rangeResetDone = true
                                runCatching { partFile.delete() }
                                return@use RetrySignal
                            }
                            throw PartDownloadException(
                                DownloadErrorType.SERVER_ERROR,
                                stopQueue = false,
                                isTransient = true
                            )
                        }
                        appendMode = true
                        startOffset = existingLen
                        val rangeTotal = parseTotalLengthFromContentRange(contentRange)
                        authoritativeExpectedTotal = rangeTotal
                            ?: if (bodyLength > 0L) existingLen + bodyLength else -1L
                        progressExpectedTotal = if (authoritativeExpectedTotal > 0L) {
                            authoritativeExpectedTotal
                        } else {
                            knownSizeBytes ?: -1L
                        }
                        remainingBytes = if (bodyLength > 0L) {
                            bodyLength
                        } else if (progressExpectedTotal > existingLen) {
                            progressExpectedTotal - existingLen
                        } else {
                            -1L
                        }
                    } else {
                        appendMode = false
                        startOffset = 0L
                        authoritativeExpectedTotal = if (bodyLength > 0L) bodyLength else -1L
                        progressExpectedTotal = if (authoritativeExpectedTotal > 0L) {
                            authoritativeExpectedTotal
                        } else {
                            knownSizeBytes ?: -1L
                        }
                        remainingBytes = progressExpectedTotal
                    }

                    val requiredBytes = if (remainingBytes > 0L) {
                        remainingBytes + MIN_FREE_SPACE_BYTES
                    } else {
                        MIN_FREE_SPACE_BYTES
                    }
                    if (freeSpaceProvider(downloadsRootDir) < requiredBytes) {
                        throw PartDownloadException(DownloadErrorType.STORAGE_FULL, stopQueue = true)
                    }

                    var writtenTotal = startOffset
                    var lastEmitMs = monotonicNowMs()
                    val buffer = ByteArray(BUFFER_SIZE_BYTES)
                    body.byteStream().use { input ->
                        FileOutputStream(partFile, appendMode).use { output ->
                            while (true) {
                                coroutineContext.ensureActive()
                                if (isKeyCancelled(key)) {
                                    throw PartDownloadException(DownloadErrorType.CANCELLED)
                                }
                                val read = input.read(buffer)
                                if (read == -1) break
                                output.write(buffer, 0, read)
                                writtenTotal += read
                                val now = monotonicNowMs()
                                if (now - lastEmitMs >= PROGRESS_EMIT_INTERVAL_MS) {
                                    lastEmitMs = now
                                    onPartProgress(writtenTotal, progressExpectedTotal)
                                }
                            }
                            output.flush()
                        }
                    }

                    val actualSize = partFile.length()
                    if (actualSize <= 0L) {
                        runCatching { partFile.delete() }
                        throw PartDownloadException(
                            DownloadErrorType.SERVER_ERROR,
                            stopQueue = false,
                            isTransient = true
                        )
                    }
                    if (authoritativeExpectedTotal > 0L && actualSize != authoritativeExpectedTotal) {
                        if (actualSize > authoritativeExpectedTotal) {
                            runCatching { partFile.delete() }
                        }
                        throw PartDownloadException(
                            DownloadErrorType.SERVER_ERROR,
                            stopQueue = false,
                            isTransient = true
                        )
                    }

                    onPartProgress(actualSize, actualSize)
                    queueMutex.withLock {
                        if (isKeyCancelledLocked(key)) {
                            runCatching { partFile.delete() }
                            throw PartDownloadException(DownloadErrorType.CANCELLED)
                        }
                        val latestRow = audioDao.getAudioById(part.id)
                        if (latestRow == null ||
                            latestRow.urlWeb != part.urlWeb ||
                            latestRow.fbMessageId != part.fbMessageId
                        ) {
                            runCatching { partFile.delete() }
                            throw PartDownloadException(DownloadErrorType.CANCELLED)
                        }

                        val backupFile = File(reciterDir, "${finalFile.name}.bak")
                        var hadExistingFinal = false
                        if (finalFile.exists()) {
                            if (backupFile.exists()) runCatching { backupFile.delete() }
                            if (finalFile.renameTo(backupFile)) {
                                hadExistingFinal = true
                            } else {
                                throw PartDownloadException(
                                    DownloadErrorType.SERVER_ERROR,
                                    stopQueue = false,
                                    isTransient = true
                                )
                            }
                        }
                        if (!partFile.renameTo(finalFile)) {
                            if (hadExistingFinal) {
                                runCatching { backupFile.renameTo(finalFile) }
                            }
                            throw PartDownloadException(
                                DownloadErrorType.SERVER_ERROR,
                                stopQueue = false,
                                isTransient = true
                            )
                        }
                        if (hadExistingFinal) {
                            runCatching { backupFile.delete() }
                        }
                        deleteSiblingParts(reciterDir, part.sourateNumero, part.partNumber, exclude = finalFile)

                        audioDao.updateLocalPath(part.id, finalFile.absolutePath)
                        finalFile.length()
                    }
                }
            } finally {
                activeCall.compareAndSet(call, null)
            }

            if (outcome === RetrySignal) continue
            return outcome as Long
        }
    }

    private object RetrySignal

    private suspend fun resolveZeroRated(
        messageId: String,
        forceRefresh: Boolean
    ): AudioResolutionResult.Success {
        return when (val result = messengerRepository.resolveAudio(messageId, forceRefresh = forceRefresh)) {
            is AudioResolutionResult.Success -> result
            is AudioResolutionResult.NetworkError -> throw PartDownloadException(
                errorType = DownloadErrorType.NO_INTERNET,
                stopQueue = true,
                isTransient = true
            )
            is AudioResolutionResult.Timeout -> throw PartDownloadException(
                errorType = DownloadErrorType.SERVER_ERROR,
                stopQueue = false,
                isTransient = true
            )
            is AudioResolutionResult.TokenExpired -> throw PartDownloadException(
                errorType = DownloadErrorType.AUTH_EXPIRED,
                stopQueue = true,
                isTransient = false
            )
            is AudioResolutionResult.AttachmentMissing -> throw PartDownloadException(
                errorType = DownloadErrorType.NOT_FOUND,
                stopQueue = false,
                isTransient = false
            )
            is AudioResolutionResult.ServerError -> throw PartDownloadException(
                errorType = DownloadErrorType.SERVER_ERROR,
                stopQueue = false,
                isTransient = true
            )
        }
    }

    private suspend fun awaitResponse(call: Call): Response =
        suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation {
                call.cancel()
            }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) {
                        continuation.resumeWithException(e)
                    }
                }

                override fun onResponse(call: Call, response: Response) {
                    if (continuation.isActive) {
                        continuation.resume(response)
                    } else {
                        response.close()
                    }
                }
            })
        }

    private fun buildSummaryLocked(currentProgress: Float): ActiveDownloadsSummary {
        val active = activeKey != null || pendingQueue.isNotEmpty()
        return ActiveDownloadsSummary(
            isActive = active,
            activeReciterId = activeReciterId,
            currentSurahName = currentSurahName,
            currentReciterName = currentReciterName,
            currentProgress = currentProgress,
            completedInBatch = batchCompleted,
            totalInBatch = batchTotal,
            queuedCount = pendingQueue.size
        )
    }

    private fun isKeyCancelledLocked(key: SurahDownloadKey): Boolean =
        cancelAllRequested || key in cancelledKeys

    private suspend fun isKeyCancelled(key: SurahDownloadKey): Boolean = queueMutex.withLock {
        isKeyCancelledLocked(key)
    }

    private fun monotonicNowMs(): Long = System.nanoTime() / 1_000_000L

    private fun updateTaskState(key: SurahDownloadKey, status: SurahDownloadStatus) {
        _taskStates.update { current ->
            current + (key to status)
        }
    }

    private fun removeTaskState(key: SurahDownloadKey) {
        _taskStates.update { current ->
            current - key
        }
    }

    private fun isSurahFullyDownloaded(parts: List<AudioEntity>): Boolean =
        parts.isNotEmpty() && parts.all { isSurahPartAlreadyValid(it) }

    private fun isSurahPartAlreadyValid(part: AudioEntity): Boolean =
        fileLength(part.pathLocal) > 0L

    private fun fileLength(pathLocal: String?): Long {
        if (pathLocal.isNullOrBlank()) return 0L
        val file = File(pathLocal)
        return if (file.isFile) file.length() else 0L
    }

    private fun deleteFileQuietly(pathLocal: String?) {
        if (pathLocal.isNullOrBlank()) return
        runCatching {
            val file = File(pathLocal)
            if (file.exists()) {
                file.delete()
            }
        }
    }

    private fun deletePartFilesForSurah(reciteurId: Int, sourateNumero: Int) {
        val reciterDir = File(downloadsRootDir, "r_$reciteurId")
        if (!reciterDir.isDirectory) return
        val prefix = "s_${sourateNumero}_p_"
        reciterDir.listFiles()?.forEach { file ->
            if (file.isFile && file.name.startsWith(prefix) && file.name.endsWith(".part")) {
                runCatching { file.delete() }
            }
        }
    }

    private fun deleteSurahFilesOnDisk(reciteurId: Int, sourateNumero: Int) {
        val reciterDir = File(downloadsRootDir, "r_$reciteurId")
        if (!reciterDir.isDirectory) return
        val prefix = "s_${sourateNumero}_p_"
        reciterDir.listFiles()?.forEach { file ->
            if (file.isFile && file.name.startsWith(prefix)) {
                runCatching { file.delete() }
            }
        }
    }

    private fun deleteSiblingParts(
        reciterDir: File,
        sourateNumero: Int,
        partNumber: Int,
        exclude: File
    ) {
        val prefix = "s_${sourateNumero}_p_${partNumber}."
        val excludePath = safeCanonicalPath(exclude)
        reciterDir.listFiles()?.forEach { file ->
            if (file.isFile &&
                file.name.startsWith(prefix) &&
                safeCanonicalPath(file) != excludePath
            ) {
                runCatching { file.delete() }
            }
        }
    }

    private fun safeCanonicalPath(file: File): String =
        runCatching { file.canonicalPath }.getOrElse { file.absolutePath }

    private fun isStorageFullIoException(e: IOException): Boolean {
        val msg = e.message?.lowercase(Locale.US).orEmpty()
        return msg.contains("no space left") || msg.contains("enospc")
    }

    private fun safeLogWarn(message: String) {
        try {
            Log.w(TAG, message)
        } catch (_: RuntimeException) {
            // Unmocked android.util.Log in plain JVM unit tests
        }
    }
}
