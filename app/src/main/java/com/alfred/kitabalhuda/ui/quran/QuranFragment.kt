package com.alfred.kitabalhuda.ui.quran

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.compose.runtime.getValue
import androidx.compose.runtime.livedata.observeAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.alfred.kitabalhuda.R
import com.alfred.kitabalhuda.ui.player.PlayerUiState
import com.alfred.kitabalhuda.ui.player.PlayerViewModel
import com.alfred.kitabalhuda.ui.theme.KitabAlHudaTheme
import com.alfred.kitabalhuda.utils.ReciterPreferences
import kotlinx.coroutines.launch
import org.koin.androidx.viewmodel.ext.android.activityViewModel
import org.koin.androidx.viewmodel.ext.android.viewModel

class QuranFragment : Fragment() {

    private val viewModel: SourateViewModel by viewModel()
    private val playerViewModel: PlayerViewModel by activityViewModel()

    private var availableSurahNumbersState by mutableStateOf<Set<Int>>(emptySet())
    private var selectedReciterNameState by mutableStateOf("")

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        selectedReciterNameState = ReciterPreferences.getSelectedReciterName(requireContext())
        updateAvailableSurahs()
        setupFragmentResultListeners()

        return ComposeView(requireContext()).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                KitabAlHudaTheme {
                    val sourates by viewModel.sourates.observeAsState(emptyList())
                    val searchQuery by viewModel.searchQuery.observeAsState("")
                    val filterType by viewModel.filterType.observeAsState("ALL")
                    val playerUiState by playerViewModel.playerUiState.observeAsState(PlayerUiState.Idle)

                    val currentPlayingSurah = when (val s = playerUiState) {
                        is PlayerUiState.Playing -> s.surahNumber
                        is PlayerUiState.Paused -> s.surahNumber
                        else -> -1
                    }
                    val isAudioPlaying = playerUiState is PlayerUiState.Playing
                    val bottomPadding = if (playerUiState !is PlayerUiState.Idle) 64 else 0

                    QuranScreen(
                        sourates = sourates,
                        searchQuery = searchQuery,
                        onSearchQueryChange = { viewModel.searchQuery.value = it },
                        selectedFilter = filterType,
                        onFilterSelected = { viewModel.filterType.value = it },
                        selectedReciterName = selectedReciterNameState,
                        onReciterChipClick = {
                            val sheet = ReciterSelectionBottomSheet.newInstance(requestKey = REQUEST_CHANGE_DEFAULT_RECITER)
                            sheet.show(parentFragmentManager, ReciterSelectionBottomSheet.TAG)
                        },
                        availableSurahNumbers = availableSurahNumbersState,
                        currentPlayingSurahNumber = currentPlayingSurah,
                        isAudioPlaying = isAudioPlaying,
                        onSurahClick = { sourate ->
                            lifecycleScope.launch {
                                val selectedReciterId = ReciterPreferences.getSelectedReciterId(requireContext())
                                val audioExists = viewModel.hasAudioForSurah(selectedReciterId, sourate.numero)
                                if (audioExists) {
                                    Toast.makeText(context, getString(R.string.playing_surah, sourate.nomArabe), Toast.LENGTH_SHORT).show()
                                    playerViewModel.playSurah(sourate.numero)
                                } else {
                                    AlertDialog.Builder(requireContext())
                                        .setTitle(R.string.surah_unavailable_title)
                                        .setMessage(getString(R.string.surah_unavailable_message, getString(R.string.reciter_default_name)))
                                        .setPositiveButton(getString(R.string.listen_with_reciter, getString(R.string.reciter_default_name))) { _, _ ->
                                            playerViewModel.playSurahWithReciter(
                                                sourate.numero,
                                                1, // Al-Afasy ID
                                                getString(R.string.reciter_default_name)
                                            )
                                        }
                                        .setNegativeButton("إلغاء", null)
                                        .show()
                                }
                            }
                        },
                        onOptionsClick = { sourate ->
                            lifecycleScope.launch {
                                val selectedReciterId = ReciterPreferences.getSelectedReciterId(requireContext())
                                val audioParts = viewModel.getAudioPartsForSurah(selectedReciterId, sourate.numero)
                                if (audioParts.isNotEmpty()) {
                                    val sheet = com.alfred.kitabalhuda.ui.library.AddToPlaylistBottomSheet
                                        .newInstance(audioParts.map { it.id })
                                    sheet.show(parentFragmentManager, com.alfred.kitabalhuda.ui.library.AddToPlaylistBottomSheet.TAG)
                                } else {
                                    Toast.makeText(context, getString(R.string.audio_not_found), Toast.LENGTH_SHORT).show()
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

    private fun updateAvailableSurahs() {
        lifecycleScope.launch {
            val reciterId = ReciterPreferences.getSelectedReciterId(requireContext())
            availableSurahNumbersState = viewModel.getAvailableSurahNumbers(reciterId)
        }
    }

    private fun setupFragmentResultListeners() {
        parentFragmentManager.setFragmentResultListener(
            REQUEST_CHANGE_DEFAULT_RECITER,
            this
        ) { _, bundle ->
            val name = bundle.getString(ReciterSelectionBottomSheet.RESULT_RECITER_NAME) ?: return@setFragmentResultListener
            selectedReciterNameState = name
            updateAvailableSurahs()
        }

        parentFragmentManager.setFragmentResultListener(
            REQUEST_PLAY_SURAH_WITH_RECITER,
            this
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
