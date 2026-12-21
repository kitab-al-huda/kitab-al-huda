package com.alfred.kitabalhuda.ui.quran

import android.Manifest
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.livedata.observeAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentManager
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.alfred.kitabalhuda.R
import com.alfred.kitabalhuda.database.dao.AudioDao
import com.alfred.kitabalhuda.database.entity.SourateEntity
import com.alfred.kitabalhuda.download.AudioDownloadManager
import com.alfred.kitabalhuda.download.DownloadNotificationPermissionHelper
import com.alfred.kitabalhuda.download.EnqueueResult
import com.alfred.kitabalhuda.download.SurahDownloadKey
import com.alfred.kitabalhuda.download.SurahDownloadStatus
import com.alfred.kitabalhuda.download.groupDownloadedRecords
import com.alfred.kitabalhuda.repository.ReciteurRepository
import com.alfred.kitabalhuda.ui.player.FullPlayerFragment
import com.alfred.kitabalhuda.ui.player.PlayerUiState
import com.alfred.kitabalhuda.ui.player.PlayerViewModel
import com.alfred.kitabalhuda.ui.theme.KitabAlHudaTheme
import com.alfred.kitabalhuda.utils.ReciterPreferences
import com.alfred.kitabalhuda.utils.toArabicIndic
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.koin.android.ext.android.inject
import org.koin.androidx.viewmodel.ext.android.activityViewModel
import org.koin.androidx.viewmodel.ext.android.viewModel
import java.io.File

class QuranFragment : Fragment() {

    private val viewModel: SourateViewModel by viewModel()
    private val playerViewModel: PlayerViewModel by activityViewModel()
    private val audioDownloadManager: AudioDownloadManager by inject()
    private val audioDao: AudioDao by inject()
    private val reciteurRepository: ReciteurRepository by inject()

    private var selectedReciterIdState by mutableStateOf(-1)
    private var selectedReciterNameState by mutableStateOf("")
    private var selectedReciterIsZeroRatedState by mutableStateOf(false)
    private var isAvailableLoadedState by mutableStateOf(false)
    private var availableSurahNumbersState by mutableStateOf<Set<Int>>(emptySet())
    private var downloadedSurahNumbersState by mutableStateOf<Set<Int>>(emptySet())

    private val selectedReciterIdFlow = MutableStateFlow(-1)
    private val allPartsCountByKeyFlow = MutableStateFlow<Map<SurahDownloadKey, Int>>(emptyMap())

    private val fullPlayerDismissCallback = object : FragmentManager.FragmentLifecycleCallbacks() {
        override fun onFragmentViewDestroyed(fm: FragmentManager, f: Fragment) {
            if (f is FullPlayerFragment) {
                refreshSelectedReciterFromPrefs()
            }
        }
    }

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
        val ctx = requireContext()
        val initialReciterId = ReciterPreferences.getSelectedReciterId(ctx)
        selectedReciterIdState = initialReciterId
        selectedReciterNameState = ReciterPreferences.getSelectedReciterName(ctx)
        if (selectedReciterIdFlow.value != initialReciterId) {
            resetReciterDerivedState()
        }
        selectedReciterIdFlow.value = initialReciterId

        return ComposeView(ctx).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                KitabAlHudaTheme {
                    val sourates by viewModel.sourates.observeAsState(emptyList())
                    val searchQuery by viewModel.searchQuery.observeAsState("")
                    val filterType by viewModel.filterType.observeAsState("ALL")
                    val playerUiState by playerViewModel.playerUiState.observeAsState(PlayerUiState.Idle)
                    val taskStates by audioDownloadManager.taskStates.collectAsState()
                    val activeSummary by audioDownloadManager.activeSummary.collectAsState()

                    val currentPlayingSurah = when (val s = playerUiState) {
                        is PlayerUiState.Playing -> s.surahNumber
                        is PlayerUiState.Paused -> s.surahNumber
                        else -> -1
                    }
                    val isAudioPlaying = playerUiState is PlayerUiState.Playing
                    val bottomPadding = if (playerUiState !is PlayerUiState.Idle) 80 else 0

                    QuranScreen(
                        sourates = sourates,
                        searchQuery = searchQuery,
                        onSearchQueryChange = { viewModel.searchQuery.value = it },
                        selectedFilter = filterType,
                        onFilterSelected = { viewModel.filterType.value = it },
                        selectedReciterId = selectedReciterIdState,
                        selectedReciterName = selectedReciterNameState,
                        onReciterChipClick = {
                            val sheet = ReciterSelectionBottomSheet.newInstance(requestKey = REQUEST_CHANGE_DEFAULT_RECITER)
                            sheet.show(parentFragmentManager, ReciterSelectionBottomSheet.TAG)
                        },
                        isAvailableLoaded = isAvailableLoadedState,
                        availableSurahNumbers = availableSurahNumbersState,
                        downloadedSurahNumbers = downloadedSurahNumbersState,
                        taskStates = taskStates,
                        activeSummary = activeSummary,
                        currentPlayingSurahNumber = currentPlayingSurah,
                        isAudioPlaying = isAudioPlaying,
                        onDownloadAllClick = { showDownloadAllConfirmationDialog() },
                        onCancelAllDownloadsClick = {
                            viewLifecycleOwner.lifecycleScope.launch {
                                audioDownloadManager.cancelAll()
                            }
                        },
                        onSurahDownloadClick = { sourate, status ->
                            handleSurahDownloadAction(sourate, status)
                        },
                        onSurahClick = { sourate ->
                            viewLifecycleOwner.lifecycleScope.launch {
                                val ctxSafe = context ?: return@launch
                                val selectedReciterId = ReciterPreferences.getSelectedReciterId(ctxSafe)
                                val audioExists = viewModel.hasAudioForSurah(selectedReciterId, sourate.numero)
                                if (audioExists) {
                                    Toast.makeText(ctxSafe, getString(R.string.playing_surah, sourate.nomArabe), Toast.LENGTH_SHORT).show()
                                    playerViewModel.playSurah(sourate.numero)
                                } else {
                                    AlertDialog.Builder(ctxSafe)
                                        .setTitle(R.string.surah_unavailable_title)
                                        .setMessage(getString(R.string.surah_unavailable_message, getString(R.string.reciter_default_name)))
                                        .setPositiveButton(getString(R.string.listen_with_reciter, getString(R.string.reciter_default_name))) { _, _ ->
                                            playerViewModel.playSurahWithReciter(
                                                sourate.numero,
                                                1, // Al-Afasy ID
                                                getString(R.string.reciter_default_name)
                                            )
                                        }
                                        .setNegativeButton(R.string.cancel, null)
                                        .show()
                                }
                            }
                        },
                        onOptionsClick = { sourate ->
                            viewLifecycleOwner.lifecycleScope.launch {
                                val ctxSafe = context ?: return@launch
                                val selectedReciterId = ReciterPreferences.getSelectedReciterId(ctxSafe)
                                val audioParts = viewModel.getAudioPartsForSurah(selectedReciterId, sourate.numero)
                                if (audioParts.isNotEmpty()) {
                                    val sheet = com.alfred.kitabalhuda.ui.library.AddToPlaylistBottomSheet
                                        .newInstance(audioParts.map { it.id })
                                    sheet.show(parentFragmentManager, com.alfred.kitabalhuda.ui.library.AddToPlaylistBottomSheet.TAG)
                                } else {
                                    Toast.makeText(ctxSafe, getString(R.string.audio_not_found), Toast.LENGTH_SHORT).show()
                                }
                            }
                        },
                        onSurahLongClick = { sourate ->
                            val sheet = ReciterSelectionBottomSheet.newInstance(
                                requestKey = REQUEST_PLAY_SURAH_WITH_RECITER,
                                sourateNumero = sourate.numero,
                                sourateNom = sourate.nomArabe
                            )
                            sheet.show(parentFragmentManager, ReciterSelectionBottomSheet.TAG)
                        },
                        bottomPadding = bottomPadding
                    )
                }
            }
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        setupFragmentResultListeners()
        observeDownloadsAndEvents()
        activity?.supportFragmentManager?.registerFragmentLifecycleCallbacks(fullPlayerDismissCallback, true)
    }

    override fun onDestroyView() {
        activity?.supportFragmentManager?.unregisterFragmentLifecycleCallbacks(fullPlayerDismissCallback)
        super.onDestroyView()
    }

    override fun onResume() {
        super.onResume()
        refreshSelectedReciterFromPrefs()
    }

    private fun refreshSelectedReciterFromPrefs() {
        val ctx = context ?: return
        val newId = ReciterPreferences.getSelectedReciterId(ctx)
        val newName = ReciterPreferences.getSelectedReciterName(ctx)
        val idChanged = newId != selectedReciterIdState
        selectedReciterIdState = newId
        selectedReciterNameState = newName
        if (idChanged) {
            resetReciterDerivedState()
        }
        selectedReciterIdFlow.value = newId
    }

    private fun resetReciterDerivedState() {
        isAvailableLoadedState = false
        availableSurahNumbersState = emptySet()
        selectedReciterIsZeroRatedState = false
        downloadedSurahNumbersState = emptySet()
        allPartsCountByKeyFlow.value = emptyMap()
    }

    private data class ReciterAudioSnapshot(
        val reciterId: Int,
        val partsMap: Map<SurahDownloadKey, Int>,
        val availableSurahs: Set<Int>,
        val isZeroRated: Boolean,
        val hasAudios: Boolean
    )

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun observeDownloadsAndEvents() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    selectedReciterIdFlow
                        .flatMapLatest { reciterId ->
                            if (reciterId <= 0) {
                                flowOf(null)
                            } else {
                                audioDao.getAudiosByReciteur(reciterId)
                                    .map { audios ->
                                        val reciteur = reciteurRepository.getReciteurById(reciterId)
                                        val partsMap = audios
                                            .groupBy { SurahDownloadKey(reciterId, it.sourateNumero) }
                                            .mapValues { it.value.size }
                                        ReciterAudioSnapshot(
                                            reciterId = reciterId,
                                            partsMap = partsMap,
                                            availableSurahs = audios.map { it.sourateNumero }.toSet(),
                                            isZeroRated = reciteur?.isZeroRated == true,
                                            hasAudios = audios.isNotEmpty()
                                        )
                                    }
                            }
                        }
                        .flowOn(Dispatchers.IO)
                        .collect { snapshot ->
                            if (snapshot == null) {
                                resetReciterDerivedState()
                                return@collect
                            }
                            if (snapshot.reciterId != selectedReciterIdState) return@collect
                            allPartsCountByKeyFlow.value = snapshot.partsMap
                            availableSurahNumbersState = snapshot.availableSurahs
                            selectedReciterIsZeroRatedState = snapshot.isZeroRated
                            isAvailableLoadedState = snapshot.hasAudios
                        }
                }

                launch {
                    combine(
                        audioDao.getDownloadedTracks(),
                        selectedReciterIdFlow,
                        allPartsCountByKeyFlow
                    ) { records, reciterId, partsCounts ->
                        if (reciterId <= 0) return@combine emptySet()
                        val reciterRecords = records.filter { it.audio.reciteurId == reciterId }
                        val groups = groupDownloadedRecords(
                            records = reciterRecords,
                            fileSizeProvider = { path ->
                                val f = File(path)
                                if (f.isFile) f.length() else 0L
                            },
                            allPartsCountByKey = partsCounts.ifEmpty { null }
                        )
                        groups.firstOrNull()?.surahs?.map { it.sourate.numero }?.toSet() ?: emptySet()
                    }
                        .flowOn(Dispatchers.IO)
                        .collect { downloadedSurahs ->
                            downloadedSurahNumbersState = downloadedSurahs
                        }
                }
            }
        }
    }

    private fun handleSurahDownloadAction(sourate: SourateEntity, status: SurahDownloadStatus) {
        val reciterId = selectedReciterIdState
        if (reciterId <= 0) return
        when (status) {
            is SurahDownloadStatus.Idle,
            is SurahDownloadStatus.Failed -> {
                requestNotificationPermissionAndRun {
                    enqueueSurahDownload(reciterId, sourate.numero)
                }
            }

            is SurahDownloadStatus.Queued,
            is SurahDownloadStatus.Downloading -> {
                viewLifecycleOwner.lifecycleScope.launch {
                    audioDownloadManager.cancelSurah(reciterId, sourate.numero)
                }
            }

            is SurahDownloadStatus.Downloaded -> {
                val ctx = context ?: return
                AlertDialog.Builder(ctx)
                    .setTitle(R.string.download_delete_surah_title)
                    .setMessage(
                        getString(
                            R.string.download_delete_surah_message,
                            sourate.nomArabe,
                            selectedReciterNameState
                        )
                    )
                    .setPositiveButton(R.string.delete) { _, _ ->
                        lifecycleScope.launch {
                            audioDownloadManager.deleteSurahDownload(reciterId, sourate.numero)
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

    private fun showDownloadAllConfirmationDialog() {
        val ctx = context ?: return
        if (!isAvailableLoadedState || availableSurahNumbersState.isEmpty()) return
        val remainingCount = availableSurahNumbersState.count { it !in downloadedSurahNumbersState }
        if (remainingCount <= 0) {
            Toast.makeText(ctx, R.string.download_already_all_downloaded, Toast.LENGTH_SHORT).show()
            return
        }

        val reciterId = selectedReciterIdState
        val baseMessage = getString(
            R.string.download_all_confirm_message,
            remainingCount.toArabicIndic(),
            selectedReciterNameState
        )
        val message = if (!selectedReciterIsZeroRatedState && audioDownloadManager.isCellularConnection()) {
            "$baseMessage\n\n${getString(R.string.download_all_confirm_cellular_warning)}"
        } else {
            baseMessage
        }

        AlertDialog.Builder(ctx)
            .setTitle(R.string.download_all_confirm_title)
            .setMessage(message)
            .setPositiveButton(R.string.download_confirm_button) { _, _ ->
                requestNotificationPermissionAndRun {
                    enqueueReciterDownload(reciterId)
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun enqueueSurahDownload(reciterId: Int, sourateNumero: Int) {
        lifecycleScope.launch {
            val result = audioDownloadManager.enqueueSurah(reciterId, sourateNumero)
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

    private fun enqueueReciterDownload(reciterId: Int) {
        lifecycleScope.launch {
            val result = audioDownloadManager.enqueueReciter(reciterId)
            val ctx = context ?: return@launch
            when (result) {
                is EnqueueResult.Started -> {
                    if (result.count > 0) {
                        Toast.makeText(
                            ctx,
                            getString(R.string.download_batch_started_toast, result.count.toArabicIndic()),
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
                EnqueueResult.AlreadyDownloaded -> {
                    Toast.makeText(ctx, R.string.download_already_all_downloaded, Toast.LENGTH_SHORT).show()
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
        val ctx = context ?: return
        if (DownloadNotificationPermissionHelper.shouldRequestPermission(ctx)) {
            DownloadNotificationPermissionHelper.markPrompted(ctx)
            pendingAfterNotificationPermission = action
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }
        action()
    }

    private fun setupFragmentResultListeners() {
        parentFragmentManager.setFragmentResultListener(
            REQUEST_CHANGE_DEFAULT_RECITER,
            viewLifecycleOwner
        ) { _, bundle ->
            val reciterId = bundle.getInt(ReciterSelectionBottomSheet.RESULT_RECITER_ID, -1)
            val name = bundle.getString(ReciterSelectionBottomSheet.RESULT_RECITER_NAME) ?: return@setFragmentResultListener
            val resolvedId = if (reciterId > 0) reciterId else ReciterPreferences.getSelectedReciterId(requireContext())
            val idChanged = resolvedId != selectedReciterIdState
            selectedReciterIdState = resolvedId
            selectedReciterNameState = name
            if (idChanged) {
                resetReciterDerivedState()
            }
            selectedReciterIdFlow.value = resolvedId
        }

        parentFragmentManager.setFragmentResultListener(
            REQUEST_PLAY_SURAH_WITH_RECITER,
            viewLifecycleOwner
        ) { _, bundle ->
            val reciterId = bundle.getInt(ReciterSelectionBottomSheet.RESULT_RECITER_ID)
            val reciterName = bundle.getString(ReciterSelectionBottomSheet.RESULT_RECITER_NAME) ?: return@setFragmentResultListener
            val sourateNumero = bundle.getInt(ReciterSelectionBottomSheet.RESULT_SOURATE_NUMERO)

            playerViewModel.playSurahWithReciter(
                sourateNumero,
                reciterId,
                reciterName
            )
        }
    }

    companion object {
        private const val REQUEST_CHANGE_DEFAULT_RECITER = "changeDefaultReciterRequest"
        private const val REQUEST_PLAY_SURAH_WITH_RECITER = "playSurahWithReciterRequest"
    }
}
