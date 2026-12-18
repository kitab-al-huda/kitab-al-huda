package com.alfred.kitabalhuda.ui.library

import androidx.lifecycle.LiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.alfred.kitabalhuda.database.dao.PlaylistDao
import com.alfred.kitabalhuda.database.entity.PlaylistEntity
import com.alfred.kitabalhuda.repository.PlaylistRepository
import kotlinx.coroutines.launch

class LibraryViewModel(
    private val repository: PlaylistRepository
) : ViewModel() {

    val allPlaylists: LiveData<List<PlaylistEntity>> = repository.allPlaylists
    val allPlaylistsWithCount: LiveData<List<PlaylistDao.PlaylistWithCount>> = repository.allPlaylistsWithCount

    fun createPlaylist(name: String) {
        viewModelScope.launch {
            repository.createPlaylist(name)
        }
    }

    fun createPlaylistWithTracks(name: String, audioIds: List<Long>) {
        viewModelScope.launch {
            val playlistId = repository.createPlaylist(name)
            repository.addAudioPartsToPlaylist(playlistId.toInt(), audioIds)
        }
    }
    
    fun deletePlaylist(playlist: PlaylistEntity) {
        viewModelScope.launch {
            repository.deletePlaylist(playlist)
        }
    }

    fun updatePlaylist(playlist: PlaylistEntity) {
        viewModelScope.launch {
            repository.updatePlaylist(playlist)
        }
    }

    /**
     * Adds ALL parts of a surah to a playlist.
     * For single-part surahs: audioIds has 1 element.
     * For multi-part surahs (e.g. Al-Baqara with 5 Minshawi parts): all 5 are inserted in order.
     */
    fun addTracksToPlaylist(playlistId: Int, audioIds: List<Long>) {
        viewModelScope.launch {
            repository.addAudioPartsToPlaylist(playlistId, audioIds)
        }
    }
}