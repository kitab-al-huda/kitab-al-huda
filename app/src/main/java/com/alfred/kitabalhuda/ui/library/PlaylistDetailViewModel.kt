package com.alfred.kitabalhuda.ui.library

import androidx.lifecycle.LiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.alfred.kitabalhuda.database.dao.PlaylistDao
import com.alfred.kitabalhuda.database.entity.PlaylistItemEntity
import com.alfred.kitabalhuda.repository.PlaylistRepository
import kotlinx.coroutines.launch

class PlaylistDetailViewModel(
    private val repository: PlaylistRepository
) : ViewModel() {

    fun getPlaylistTracks(playlistId: Int): LiveData<List<PlaylistDao.PlaylistTrack>> {
        return repository.getPlaylistTracks(playlistId)
    }

    fun removeTrack(item: PlaylistItemEntity) {
        viewModelScope.launch {
            repository.removeTrackFromPlaylist(item)
        }
    }

    fun removeSurahGroup(group: PlaylistSurahGroup) {
        viewModelScope.launch {
            repository.removeTracksFromPlaylist(group.parts.map { it.item })
        }
    }

    fun moveSurahGroup(groups: List<PlaylistSurahGroup>, fromIndex: Int, toIndex: Int) {
        if (fromIndex == toIndex || fromIndex !in groups.indices || toIndex !in groups.indices) return
        viewModelScope.launch {
            val updates = reorderPlaylistGroups(groups, fromIndex, toIndex)
            repository.updateTrackOrder(updates)
        }
    }

    fun updateOrder(items: List<PlaylistDao.PlaylistTrack>) {
        viewModelScope.launch {
            // Update each item's orderIndex based on the list position
            val updates = items.mapIndexed { index, track ->
                track.item.copy(orderIndex = index)
            }
            repository.updateTrackOrder(updates)
        }
    }
}
