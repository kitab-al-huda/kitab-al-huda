package com.alfred.kitabalhuda.ui.library

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.livedata.observeAsState
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.fragment.app.Fragment
import com.alfred.kitabalhuda.R
import com.alfred.kitabalhuda.ui.player.PlayerUiState
import com.alfred.kitabalhuda.ui.player.PlayerViewModel
import com.alfred.kitabalhuda.ui.theme.KitabAlHudaTheme
import org.koin.androidx.viewmodel.ext.android.activityViewModel
import org.koin.androidx.viewmodel.ext.android.viewModel

class PlaylistDetailFragment : Fragment() {

    private val viewModel: PlaylistDetailViewModel by viewModel()
    private val playerViewModel: PlayerViewModel by activityViewModel()

    private var playlistId: Int = -1
    private var playlistName: String = ""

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

                    val currentMediaId = when (val s = playerUiState) {
                        is PlayerUiState.Playing -> s.mediaId
                        is PlayerUiState.Paused -> s.mediaId
                        else -> null
                    }
                    val isAudioPlaying = playerUiState is PlayerUiState.Playing
                    val bottomPadding = if (playerUiState !is PlayerUiState.Idle) 64 else 0

                    PlaylistDetailScreen(
                        playlistName = playlistName,
                        groups = groups,
                        currentPlayingMediaId = currentMediaId,
                        isAudioPlaying = isAudioPlaying,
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
