package com.alfred.kitabalhuda.ui.library

import com.alfred.kitabalhuda.database.dao.PlaylistDao
import com.alfred.kitabalhuda.database.entity.PlaylistItemEntity
import com.alfred.kitabalhuda.database.entity.ReciteurEntity
import com.alfred.kitabalhuda.database.entity.SourateEntity
import com.alfred.kitabalhuda.service.AudioPlayerService

/**
 * Represents a single logical surah entry inside a playlist, collapsing any multi-part
 * zero-rated audio rows (e.g., Al-Baqara parts 1..3) into one UI item while preserving
 * all underlying [PlaylistDao.PlaylistTrack] parts for playback, deletion, and reordering.
 */
data class PlaylistSurahGroup(
    val parts: List<PlaylistDao.PlaylistTrack>
) {
    init {
        require(parts.isNotEmpty()) { "PlaylistSurahGroup must contain at least one part" }
    }

    val sourate: SourateEntity
        get() = parts.first().sourate

    val reciteur: ReciteurEntity
        get() = parts.first().reciteur

    val firstItem: PlaylistItemEntity
        get() = parts.first().item

    val stableKey: Long
        get() = parts.first().item.id

    val totalDurationMs: Long
        get() = parts.sumOf { it.audio.duree }

    /**
     * Checks whether [mediaId] matches any part in this surah group for both zero-rated
     * (`messenger://<fbMessageId>` or bare `<fbMessageId>`) and classic reciters
     * (`urlWeb` or `audio.id.toString()`), mirroring `PlayerViewModel.buildMediaItem`.
     */
    fun matchesMediaId(mediaId: String?): Boolean {
        if (mediaId.isNullOrBlank()) return false
        return parts.any { track ->
            val audio = track.audio
            val fbId = audio.fbMessageId
            if (!fbId.isNullOrEmpty()) {
                mediaId == "${AudioPlayerService.MESSENGER_URI_SCHEME}$fbId" ||
                    mediaId == fbId ||
                    (audio.urlWeb.isNotBlank() && mediaId == audio.urlWeb)
            } else {
                (audio.urlWeb.isNotBlank() && mediaId == audio.urlWeb) ||
                    mediaId == audio.id.toString()
            }
        }
    }
}

/**
 * Groups contiguous [PlaylistDao.PlaylistTrack] rows sharing the same
 * `(audio.reciteurId, audio.sourateNumero)` into a single [PlaylistSurahGroup]
 * with its parts sorted by `partNumber` ascending.
 */
fun groupPlaylistTracks(tracks: List<PlaylistDao.PlaylistTrack>): List<PlaylistSurahGroup> {
    if (tracks.isEmpty()) return emptyList()

    val result = mutableListOf<PlaylistSurahGroup>()
    var currentGroup = mutableListOf<PlaylistDao.PlaylistTrack>()
    var currentReciteurId = tracks.first().audio.reciteurId
    var currentSourateNumero = tracks.first().audio.sourateNumero

    for (track in tracks) {
        if (track.audio.reciteurId == currentReciteurId &&
            track.audio.sourateNumero == currentSourateNumero
        ) {
            currentGroup.add(track)
        } else {
            result.add(PlaylistSurahGroup(currentGroup.sortedBy { it.audio.partNumber }))
            currentGroup = mutableListOf(track)
            currentReciteurId = track.audio.reciteurId
            currentSourateNumero = track.audio.sourateNumero
        }
    }

    if (currentGroup.isNotEmpty()) {
        result.add(PlaylistSurahGroup(currentGroup.sortedBy { it.audio.partNumber }))
    }

    return result
}

/**
 * Moves an entire [PlaylistSurahGroup] from [fromIndex] to [toIndex] and flattens
 * all parts into [PlaylistItemEntity] updates with sequential `orderIndex = 0..N-1`,
 * keeping each surah's parts contiguous and ordered by `partNumber`.
 */
fun reorderPlaylistGroups(
    groups: List<PlaylistSurahGroup>,
    fromIndex: Int,
    toIndex: Int
): List<PlaylistItemEntity> {
    if (groups.isEmpty()) return emptyList()
    val reordered = groups.toMutableList()
    if (fromIndex in reordered.indices && toIndex in reordered.indices && fromIndex != toIndex) {
        val moved = reordered.removeAt(fromIndex)
        reordered.add(toIndex, moved)
    }
    return reordered
        .flatMap { group -> group.parts.sortedBy { it.audio.partNumber } }
        .mapIndexed { index, track -> track.item.copy(orderIndex = index) }
}
