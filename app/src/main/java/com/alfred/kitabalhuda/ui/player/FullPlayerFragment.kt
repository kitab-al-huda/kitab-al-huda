package com.alfred.kitabalhuda.ui.player

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.livedata.observeAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.alfred.kitabalhuda.R
import com.alfred.kitabalhuda.database.dao.AudioDao
import com.alfred.kitabalhuda.download.AudioDownloadManager
import com.alfred.kitabalhuda.download.DownloadErrorType
import com.alfred.kitabalhuda.download.DownloadEvent
import com.alfred.kitabalhuda.download.EnqueueResult
import com.alfred.kitabalhuda.download.SurahDownloadKey
import com.alfred.kitabalhuda.download.SurahDownloadStatus
import com.alfred.kitabalhuda.download.groupDownloadedRecords
import com.alfred.kitabalhuda.repository.ReciteurRepository
import com.alfred.kitabalhuda.ui.theme.KitabAlHudaTheme
import com.alfred.kitabalhuda.utils.toArabicIndic
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.android.ext.android.inject
import org.koin.androidx.viewmodel.ext.android.activityViewModel
import java.io.File

class FullPlayerFragment : BottomSheetDialogFragment() {

    private val viewModel: PlayerViewModel by activityViewModel()
    private val audioDownloadManager: AudioDownloadManager by inject()
    private val audioDao: AudioDao by inject()
    private val reciteurRepository: ReciteurRepository by inject()

    private var isSleepTimerActiveState by mutableStateOf(false)
    private var downloadedKeyState by mutableStateOf<SurahDownloadKey?>(null)
    private val currentKeyFlow = MutableStateFlow<SurahDownloadKey?>(null)

    private var pendingAfterNotificationPermission: (() -> Unit)? = null

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ ->
        val action = pendingAfterNotificationPermission
        pendingAfterNotificationPermission = null
        action?.invoke()
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        return ComposeView(requireContext()).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                KitabAlHudaTheme {
                    val uiState by viewModel.playerUiState.observeAsState(PlayerUiState.Idle)
                    val progress by viewModel.playerProgress.observeAsState(PlayerProgress(0L, 0L))
                    val playbackMode by viewModel.playbackMode.observeAsState(PlaybackMode.SEQUENTIAL)
                    val taskStates by audioDownloadManager.taskStates.collectAsState()

                    val (activeReciterId, activeSurahNumber, activeTitle, activeArtist) = when (val s = uiState) {
                        is PlayerUiState.Playing -> Quad(s.reciterId, s.surahNumber, s.title, s.artist)
                        is PlayerUiState.Paused -> Quad(s.reciterId, s.surahNumber, s.title, s.artist)
                        else -> Quad(-1, -1, "", "")
                    }
                    val currentKey = if (activeReciterId > 0 && activeSurahNumber > 0) {
                        SurahDownloadKey(activeReciterId, activeSurahNumber)
                    } else {
                        null
                    }

                    LaunchedEffect(currentKey) {
                        currentKeyFlow.value = currentKey
                    }

                    val taskStatus = currentKey?.let { taskStates[it] }
                    val isCurrentDownloaded = currentKey != null && downloadedKeyState == currentKey
                    val downloadStatus = when {
                        currentKey == null -> SurahDownloadStatus.Idle
                        taskStatus is SurahDownloadStatus.Queued ||
                            taskStatus is SurahDownloadStatus.Downloading ||
                            taskStatus is SurahDownloadStatus.Failed -> taskStatus
                        isCurrentDownloaded -> (taskStatus as? SurahDownloadStatus.Downloaded)
                            ?: SurahDownloadStatus.Downloaded(0L)
                        else -> SurahDownloadStatus.Idle
                    }

                    FullPlayerScreen(
                        uiState = uiState,
                        progress = progress,
                        playbackMode = playbackMode,
                        onTogglePlay = { viewModel.togglePlayPause() },
                        onPrevious = { viewModel.seekToPrevSurah() },
                        onNext = { viewModel.seekToNextSurah() },
                        onSeek = { positionMs -> viewModel.seekTo(positionMs) },
                        onToggleShuffle = { viewModel.toggleShuffleMode() },
                        onSelectPlaybackMode = {
                            val currentMode = viewModel.playbackMode.value ?: PlaybackMode.SEQUENTIAL
                            val bottomSheet = PlaybackModeBottomSheet(currentMode) { mode ->
                                viewModel.setPlaybackMode(mode)
                            }
                            bottomSheet.show(parentFragmentManager, PlaybackModeBottomSheet.TAG)
                        },
                        onSleepTimerClick = {
                            val bottomSheet = SleepTimerBottomSheet { minutes ->
                                viewModel.setSleepTimer(minutes)
                                val message = if (minutes > 0) {
                                    getString(R.string.sleep_timer_set, minutes.toArabicIndic())
                                } else {
                                    getString(R.string.sleep_timer_off)
                                }
                                Toast.makeText(requireContext(), message, Toast.LENGTH_SHORT).show()
                                isSleepTimerActiveState = minutes > 0
                            }
                            bottomSheet.show(parentFragmentManager, SleepTimerBottomSheet.TAG)
                        },
                        onChangeReciterClick = {
                            val sheet = com.alfred.kitabalhuda.ui.quran.ReciterSelectionBottomSheet.newInstance(
                                requestKey = REQUEST_CHANGE_RECITER_FULL
                            )
                            sheet.show(parentFragmentManager, com.alfred.kitabalhuda.ui.quran.ReciterSelectionBottomSheet.TAG)
                        },
                        onCollapse = { dismiss() },
                        onRetry = { viewModel.retry() },
                        isSleepTimerActive = isSleepTimerActiveState,
                        downloadStatus = downloadStatus,
                        isDownloadEnabled = currentKey != null,
                        onDownloadClick = {
                            if (currentKey != null) {
                                handleDownloadClick(
                                    key = currentKey,
                                    status = downloadStatus,
                                    surahTitle = activeTitle,
                                    artistFallback = activeArtist
                                )
                            }
                        }
                    )
                }
            }
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        setupFragmentResultListeners()
        observeDownloadsAndEvents()
    }

    private fun observeDownloadsAndEvents() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    combine(
                        audioDao.getDownloadedTracks(),
                        currentKeyFlow
                    ) { records, key ->
                        if (key == null) return@combine null
                        val allParts = audioDao.getAudioPartsForSurah(key.reciteurId, key.sourateNumero)
                        if (allParts.isEmpty()) return@combine null
                        val surahRecords = records.filter {
                            it.audio.reciteurId == key.reciteurId &&
                                it.audio.sourateNumero == key.sourateNumero
                        }
                        val groups = groupDownloadedRecords(
                            records = surahRecords,
                            fileSizeProvider = { path ->
                                val f = File(path)
                                if (f.isFile) f.length() else 0L
                            },
                            allPartsCountByKey = mapOf(key to allParts.size)
                        )
                        if (groups.isNotEmpty()) key else null
                    }
                        .flowOn(Dispatchers.IO)
                        .collect { key ->
                            downloadedKeyState = key
                        }
                }

                launch {
                    audioDownloadManager.events.collect { event ->
                        if (event is DownloadEvent.Error) {
                            val resId = mapDownloadErrorRes(event.errorType) ?: return@collect
                            context?.let { ctx ->
                                Toast.makeText(ctx, ctx.getString(resId), Toast.LENGTH_LONG).show()
                            }
                        }
                    }
                }
            }
        }
    }

    private fun handleDownloadClick(
        key: SurahDownloadKey,
        status: SurahDownloadStatus,
        surahTitle: String,
        artistFallback: String
    ) {
        when (status) {
            is SurahDownloadStatus.Idle,
            is SurahDownloadStatus.Failed -> {
                requestNotificationPermissionAndRun {
                    enqueueSurahDownload(key)
                }
            }

            is SurahDownloadStatus.Queued,
            is SurahDownloadStatus.Downloading -> {
                viewLifecycleOwner.lifecycleScope.launch {
                    audioDownloadManager.cancelSurah(key.reciteurId, key.sourateNumero)
                }
            }

            is SurahDownloadStatus.Downloaded -> {
                viewLifecycleOwner.lifecycleScope.launch {
                    val reciterName = withContext(Dispatchers.IO) {
                        reciteurRepository.getReciteurById(key.reciteurId)?.nom
                    } ?: artistFallback
                    val ctx = context ?: return@launch
                    AlertDialog.Builder(ctx)
                        .setTitle(R.string.download_delete_surah_title)
                        .setMessage(
                            getString(
                                R.string.download_delete_surah_message,
                                surahTitle,
                                reciterName
                            )
                        )
                        .setPositiveButton(R.string.delete) { _, _ ->
                            viewLifecycleOwner.lifecycleScope.launch {
                                audioDownloadManager.deleteSurahDownload(key.reciteurId, key.sourateNumero)
                                context?.let { safeCtx ->
                                    Toast.makeText(safeCtx, R.string.download_deleted_toast, Toast.LENGTH_SHORT).show()
                                }
                            }
                        }
                        .setNegativeButton(R.string.cancel, null)
                        .show()
                }
            }
        }
    }

    private fun enqueueSurahDownload(key: SurahDownloadKey) {
        viewLifecycleOwner.lifecycleScope.launch {
            val result = audioDownloadManager.enqueueSurah(key.reciteurId, key.sourateNumero)
            val ctx = context ?: return@launch
            when (result) {
                is EnqueueResult.Started -> {
                    if (result.count > 0) {
                        Toast.makeText(ctx, R.string.download_started_toast, Toast.LENGTH_SHORT).show()
                    }
                }
                EnqueueResult.AlreadyDownloaded -> {
                    Toast.makeText(ctx, R.string.downloaded_badge, Toast.LENGTH_SHORT).show()
                }
                EnqueueResult.BlockedByWifiOnly -> {
                    Toast.makeText(ctx, R.string.download_error_wifi_only, Toast.LENGTH_LONG).show()
                }
                EnqueueResult.NoInternet -> {
                    Toast.makeText(ctx, R.string.download_error_no_internet, Toast.LENGTH_LONG).show()
                }
                EnqueueResult.NothingToDownload -> {
                    Toast.makeText(ctx, R.string.download_error_not_found, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun requestNotificationPermissionAndRun(action: () -> Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val ctx = context ?: return
            val granted = ContextCompat.checkSelfPermission(
                ctx,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            val prefs = ctx.getSharedPreferences(PREFS_DOWNLOAD_UI, Context.MODE_PRIVATE)
            if (!granted && !prefs.getBoolean(KEY_NOTIF_PROMPTED, false)) {
                prefs.edit().putBoolean(KEY_NOTIF_PROMPTED, true).apply()
                pendingAfterNotificationPermission = action
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                return
            }
        }
        action()
    }

    private fun mapDownloadErrorRes(errorType: DownloadErrorType): Int? = when (errorType) {
        DownloadErrorType.NO_INTERNET -> R.string.download_error_no_internet
        DownloadErrorType.WIFI_ONLY_BLOCKED -> R.string.download_error_wifi_only
        DownloadErrorType.AUTH_EXPIRED -> R.string.download_error_auth_expired
        DownloadErrorType.NOT_FOUND -> R.string.download_error_not_found
        DownloadErrorType.STORAGE_FULL -> R.string.download_error_storage_full
        DownloadErrorType.SERVER_ERROR -> R.string.download_error_server
        DownloadErrorType.CANCELLED -> null
    }

    private data class Quad(
        val reciterId: Int,
        val surahNumber: Int,
        val title: String,
        val artist: String
    )

    override fun getTheme(): Int = R.style.Theme_KitabAlHuda_BottomSheet

    override fun onStart() {
        super.onStart()
        dialog?.let { dialog ->
            val bottomSheet = dialog.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
            bottomSheet?.let { sheet ->
                val behavior = com.google.android.material.bottomsheet.BottomSheetBehavior.from(sheet)
                behavior.state = com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED
                behavior.skipCollapsed = true

                val layoutParams = sheet.layoutParams
                layoutParams.height = ViewGroup.LayoutParams.MATCH_PARENT
                sheet.layoutParams = layoutParams
            }
        }
    }

    private fun setupFragmentResultListeners() {
        parentFragmentManager.setFragmentResultListener(
            REQUEST_CHANGE_RECITER_FULL,
            viewLifecycleOwner
        ) { _, bundle ->
            val reciterId = bundle.getInt(com.alfred.kitabalhuda.ui.quran.ReciterSelectionBottomSheet.RESULT_RECITER_ID)
            val reciterName = bundle.getString(com.alfred.kitabalhuda.ui.quran.ReciterSelectionBottomSheet.RESULT_RECITER_NAME) ?: return@setFragmentResultListener

            val currentTitle = viewModel.getCurrentSurahName()
            val surahNo = viewModel.getCurrentSurahNumber()
            if (currentTitle != null && surahNo > 0) {
                com.alfred.kitabalhuda.utils.ReciterPreferences.setSelectedReciter(
                    requireContext(), reciterId, reciterName
                )
                viewModel.playSurahWithReciter(surahNo, reciterId, reciterName)
            }
        }
    }

    companion object {
        private const val REQUEST_CHANGE_RECITER_FULL = "changeReciterFullPlayerRequest"
        private const val PREFS_DOWNLOAD_UI = "kitab_download_ui"
        private const val KEY_NOTIF_PROMPTED = "post_notifications_requested"
    }
}

