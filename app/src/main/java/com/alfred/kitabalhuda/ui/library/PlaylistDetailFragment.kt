package com.alfred.kitabalhuda.ui.library

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.livedata.observeAsState
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.alfred.kitabalhuda.R
import com.alfred.kitabalhuda.database.dao.AudioDao
import com.alfred.kitabalhuda.download.AudioDownloadManager
import com.alfred.kitabalhuda.download.DownloadEvent
import com.alfred.kitabalhuda.download.EnqueueResult
import com.alfred.kitabalhuda.download.SurahDownloadKey
import com.alfred.kitabalhuda.download.SurahDownloadStatus
import com.alfred.kitabalhuda.download.groupDownloadedRecords
import com.alfred.kitabalhuda.ui.player.PlayerUiState
import com.alfred.kitabalhuda.ui.player.PlayerViewModel
import com.alfred.kitabalhuda.ui.theme.KitabAlHudaTheme
import com.alfred.kitabalhuda.utils.toArabicIndic
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.android.ext.android.inject
import org.koin.androidx.viewmodel.ext.android.activityViewModel
import org.koin.androidx.viewmodel.ext.android.viewModel
import java.io.File

class PlaylistDetailFragment : Fragment() {

    private val viewModel: PlaylistDetailViewModel by viewModel()
    private val playerViewModel: PlayerViewModel by activityViewModel()
    private val audioDownloadManager: AudioDownloadManager by inject()
    private val audioDao: AudioDao by inject()

    private var playlistId: Int = -1
    private var playlistName: String = ""

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ ->
        startPlaylistDownload()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        playlistId = arguments?.getInt(ARG_PLAYLIST_ID) ?: -1
        playlistName = arguments?.getString(ARG_PLAYLIST_NAME) ?: ""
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
                    val tracks by viewModel.getPlaylistTracks(playlistId).observeAsState(emptyList())
                    val groups = remember(tracks) { groupPlaylistTracks(tracks) }
                    val orderedTracks = remember(groups) { groups.flatMap { it.parts } }
                    val playerUiState by playerViewModel.playerUiState.observeAsState(PlayerUiState.Idle)
                    val taskStates by audioDownloadManager.taskStates.collectAsState()
                    val downloadedRecords by audioDao.getDownloadedTracks().collectAsState(initial = emptyList())

                    val downloadedKeys by produceState<Set<SurahDownloadKey>>(
                        initialValue = emptySet(),
                        key1 = downloadedRecords,
                        key2 = groups
                    ) {
                        value = withContext(Dispatchers.IO) {
                            if (downloadedRecords.isEmpty() || groups.isEmpty()) {
                                emptySet()
                            } else {
                                val playlistReciterIds = groups.mapTo(LinkedHashSet()) { it.reciteur.id }
                                val relevantRecords = downloadedRecords.filter {
                                    it.audio.reciteurId in playlistReciterIds
                                }
                                if (relevantRecords.isEmpty()) {
                                    emptySet()
                                } else {
                                    val allPartsCountByKey = mutableMapOf<SurahDownloadKey, Int>()
                                    for (reciterId in playlistReciterIds) {
                                        val reciterAudios = audioDao.getAudiosByReciteurDirect(reciterId)
                                        for (audio in reciterAudios) {
                                            val key = SurahDownloadKey(audio.reciteurId, audio.sourateNumero)
                                            allPartsCountByKey[key] = (allPartsCountByKey[key] ?: 0) + 1
                                        }
                                    }
                                    val grouped = groupDownloadedRecords(
                                        records = relevantRecords,
                                        fileSizeProvider = { path ->
                                            val file = File(path)
                                            if (file.isFile) file.length() else 0L
                                        },
                                        allPartsCountByKey = allPartsCountByKey
                                    )
                                    grouped.flatMapTo(mutableSetOf()) { reciterGroup ->
                                        reciterGroup.surahs.map { entry ->
                                            SurahDownloadKey(entry.reciteur.id, entry.sourate.numero)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    val currentMediaId = when (val s = playerUiState) {
                        is PlayerUiState.Playing -> s.mediaId
                        is PlayerUiState.Paused -> s.mediaId
                        else -> null
                    }
                    val isAudioPlaying = playerUiState is PlayerUiState.Playing
                    val bottomPadding = if (playerUiState !is PlayerUiState.Idle) 80 else 0

                    PlaylistDetailScreen(
                        playlistName = playlistName,
                        groups = groups,
                        currentPlayingMediaId = currentMediaId,
                        isAudioPlaying = isAudioPlaying,
                        downloadedKeys = downloadedKeys,
                        taskStates = taskStates,
                        isCellularForNonZeroRated = {
                            val hasNonZeroRatedToDownload = groups.any { group ->
                                val key = SurahDownloadKey(group.reciteur.id, group.sourate.numero)
                                key !in downloadedKeys && !group.reciteur.isZeroRated
                            }
                            hasNonZeroRatedToDownload && audioDownloadManager.isCellularConnection()
                        },
                        onBackClick = { parentFragmentManager.popBackStack() },
                        onPlayAllClick = {
                            if (orderedTracks.isNotEmpty()) {
                                playerViewModel.playPlaylist(orderedTracks, 0)
                                Toast.makeText(
                                    context,
                                    getString(R.string.playing_playlist, playlistName),
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        },
                        onDownloadPlaylistClick = {
                            requestNotificationPermissionAndDownload()
                        },
                        onCancelPlaylistDownloadClick = {
                            val keysToCancel = groups
                                .map { SurahDownloadKey(it.reciteur.id, it.sourate.numero) }
                                .distinct()
                                .filter { key ->
                                    val status = taskStates[key]
                                    status is SurahDownloadStatus.Downloading ||
                                        status is SurahDownloadStatus.Queued
                                }
                            viewLifecycleOwner.lifecycleScope.launch {
                                for (key in keysToCancel) {
                                    audioDownloadManager.cancelSurah(key.reciteurId, key.sourateNumero)
                                }
                            }
                        },
                        onGroupClick = { group ->
                            val startIndex = orderedTracks.indexOf(group.parts.first())
                            if (startIndex >= 0) {
                                playerViewModel.playPlaylist(orderedTracks, startIndex)
                                Toast.makeText(
                                    context,
                                    getString(R.string.playing_from, group.sourate.nomArabe),
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        },
                        onDeleteGroupClick = { group ->
                            viewModel.removeSurahGroup(group)
                        },
                        onMoveGroupUpClick = { index ->
                            if (index > 0) {
                                viewModel.moveSurahGroup(groups, index, index - 1)
                            }
                        },
                        onMoveGroupDownClick = { index ->
                            if (index < groups.size - 1) {
                                viewModel.moveSurahGroup(groups, index, index + 1)
                            }
                        },
                        bottomPadding = bottomPadding
                    )
                }
            }
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                audioDownloadManager.events.collect { event ->
                    when (event) {
                        is DownloadEvent.Error -> {
                            event.errorType.toMessageRes()?.let { msgRes ->
                                Toast.makeText(requireContext(), msgRes, Toast.LENGTH_LONG).show()
                            }
                        }
                    }
                }
            }
        }
    }

    private fun requestNotificationPermissionAndDownload() {
        val ctx = context ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            startPlaylistDownload()
        }
    }

    private fun startPlaylistDownload() {
        viewLifecycleOwner.lifecycleScope.launch {
            val result = audioDownloadManager.enqueuePlaylist(playlistId)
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
                is EnqueueResult.AlreadyDownloaded -> {
                    Toast.makeText(ctx, R.string.download_already_all_downloaded, Toast.LENGTH_SHORT).show()
                }
                is EnqueueResult.BlockedByWifiOnly -> {
                    Toast.makeText(ctx, R.string.download_error_wifi_only, Toast.LENGTH_LONG).show()
                }
                is EnqueueResult.NoInternet -> {
                    Toast.makeText(ctx, R.string.download_error_no_internet, Toast.LENGTH_LONG).show()
                }
                is EnqueueResult.NothingToDownload -> {
                    Toast.makeText(ctx, R.string.download_error_not_found, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    companion object {
        const val ARG_PLAYLIST_ID = "playlist_id"
        const val ARG_PLAYLIST_NAME = "playlist_name"

        fun newInstance(id: Int, name: String): PlaylistDetailFragment {
            val fragment = PlaylistDetailFragment()
            val args = Bundle()
            args.putInt(ARG_PLAYLIST_ID, id)
            args.putString(ARG_PLAYLIST_NAME, name)
            fragment.arguments = args
            return fragment
        }
    }
}
