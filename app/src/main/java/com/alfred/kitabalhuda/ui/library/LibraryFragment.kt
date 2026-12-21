package com.alfred.kitabalhuda.ui.library

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.livedata.observeAsState
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.alfred.kitabalhuda.R
import com.alfred.kitabalhuda.download.DownloadEvent
import com.alfred.kitabalhuda.ui.player.PlayerUiState
import com.alfred.kitabalhuda.ui.player.PlayerViewModel
import com.alfred.kitabalhuda.ui.theme.KitabAlHudaTheme
import kotlinx.coroutines.launch
import org.koin.androidx.viewmodel.ext.android.activityViewModel
import org.koin.androidx.viewmodel.ext.android.viewModel

class LibraryFragment : Fragment() {

    private val libraryViewModel: LibraryViewModel by activityViewModel()
    private val historyViewModel: HistoryViewModel by viewModel()
    private val downloadsViewModel: DownloadsViewModel by viewModel()
    private val playerViewModel: PlayerViewModel by activityViewModel()

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        setupFragmentResultListeners()

        return ComposeView(requireContext()).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                KitabAlHudaTheme {
                    val playlistsWithCount by libraryViewModel.allPlaylistsWithCount.observeAsState(emptyList())
                    val historyItems by historyViewModel.recentHistory.observeAsState(emptyList())
                    val playerUiState by playerViewModel.playerUiState.observeAsState(PlayerUiState.Idle)
                    val reciterGroups by downloadsViewModel.reciterGroups.collectAsState()
                    val totalDownloadedSurahs by downloadsViewModel.totalDownloadedSurahs.collectAsState()
                    val totalDownloadedSizeBytes by downloadsViewModel.totalSizeBytes.collectAsState()
                    val activeSummary by downloadsViewModel.activeSummary.collectAsState()

                    val bottomPadding = if (playerUiState !is PlayerUiState.Idle) 80 else 0

                    LibraryScreen(
                        playlistsWithCount = playlistsWithCount,
                        historyItems = historyItems,
                        reciterGroups = reciterGroups,
                        totalDownloadedSurahs = totalDownloadedSurahs,
                        totalDownloadedSizeBytes = totalDownloadedSizeBytes,
                        activeSummary = activeSummary,
                        onPlaylistClick = { playlist ->
                            val fragment = PlaylistDetailFragment.newInstance(playlist.id, playlist.name)
                            requireActivity().supportFragmentManager.beginTransaction()
                                .replace(R.id.nav_host_fragment_activity_main, fragment)
                                .addToBackStack(null)
                                .commit()
                        },
                        onEditPlaylistClick = { playlist ->
                            val dialog = EditPlaylistDialog.newInstance(playlist.id, playlist.name, playlist.description)
                            dialog.show(parentFragmentManager, EditPlaylistDialog.TAG)
                        },
                        onDeletePlaylistClick = { playlist ->
                            AlertDialog.Builder(requireContext())
                                .setTitle(R.string.delete)
                                .setMessage(R.string.delete_playlist_confirmation)
                                .setPositiveButton(R.string.delete) { _, _ ->
                                    libraryViewModel.deletePlaylist(playlist)
                                }
                                .setNegativeButton(R.string.cancel, null)
                                .show()
                        },
                        onCreatePlaylistClick = {
                            val bottomSheet = CreatePlaylistBottomSheet.newInstance()
                            bottomSheet.show(parentFragmentManager, CreatePlaylistBottomSheet.TAG)
                        },
                        onHistoryItemClick = { historyItem ->
                            playerViewModel.playSurahWithReciter(
                                historyItem.sourate.numero,
                                historyItem.reciteur.id,
                                historyItem.reciteur.nom
                            )
                            Toast.makeText(
                                context,
                                getString(R.string.playing_surah, historyItem.sourate.nomArabe),
                                Toast.LENGTH_SHORT
                            ).show()
                        },
                        onCancelAllDownloadsClick = {
                            downloadsViewModel.cancelAll()
                        },
                        onPlayOfflineClick = { reciterId, reciterName, startSurahNumber ->
                            playerViewModel.playDownloadedSurahs(reciterId, reciterName, startSurahNumber)
                        },
                        onDeleteDownloadedSurahClick = { reciterId, sourateNumero ->
                            downloadsViewModel.deleteSurah(reciterId, sourateNumero)
                            Toast.makeText(context, R.string.download_deleted_toast, Toast.LENGTH_SHORT).show()
                        },
                        onDeleteDownloadedReciterClick = { reciterId ->
                            downloadsViewModel.deleteReciter(reciterId)
                            Toast.makeText(context, R.string.download_deleted_toast, Toast.LENGTH_SHORT).show()
                        },
                        onDeleteAllDownloadsClick = {
                            downloadsViewModel.deleteAll()
                            Toast.makeText(context, R.string.download_deleted_toast, Toast.LENGTH_SHORT).show()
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
                downloadsViewModel.events.collect { event ->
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

    private fun setupFragmentResultListeners() {
        parentFragmentManager.setFragmentResultListener(
            EditPlaylistDialog.REQUEST_KEY,
            this
        ) { _, bundle ->
            val id = bundle.getInt(EditPlaylistDialog.RESULT_ID)
            val newName = bundle.getString(EditPlaylistDialog.RESULT_NAME) ?: return@setFragmentResultListener
            val newDescription = bundle.getString(EditPlaylistDialog.RESULT_DESCRIPTION)

            libraryViewModel.allPlaylists.value?.find { it.id == id }?.let { original ->
                libraryViewModel.updatePlaylist(original.copy(name = newName, description = newDescription))
            }
        }
    }
}
