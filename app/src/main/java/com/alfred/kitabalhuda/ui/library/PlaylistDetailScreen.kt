package com.alfred.kitabalhuda.ui.library

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.alfred.kitabalhuda.R
import com.alfred.kitabalhuda.download.SurahDownloadKey
import com.alfred.kitabalhuda.download.SurahDownloadStatus
import com.alfred.kitabalhuda.ui.player.RadialAudioBars
import com.alfred.kitabalhuda.ui.theme.GoldPrimary
import com.alfred.kitabalhuda.ui.theme.TealAccent
import com.alfred.kitabalhuda.ui.theme.TealDark
import com.alfred.kitabalhuda.ui.theme.TextSecondary
import com.alfred.kitabalhuda.ui.theme.TextTertiary
import com.alfred.kitabalhuda.utils.formatAyahCountArabic
import com.alfred.kitabalhuda.utils.formatTrackCountArabic
import com.alfred.kitabalhuda.utils.toArabicIndic

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlaylistDetailScreen(
    playlistName: String,
    groups: List<PlaylistSurahGroup>,
    currentPlayingMediaId: String?,
    isAudioPlaying: Boolean,
    onBackClick: () -> Unit,
    onPlayAllClick: () -> Unit,
    onGroupClick: (PlaylistSurahGroup) -> Unit,
    onDeleteGroupClick: (PlaylistSurahGroup) -> Unit,
    onMoveGroupUpClick: (Int) -> Unit,
    onMoveGroupDownClick: (Int) -> Unit,
    downloadedKeys: Set<SurahDownloadKey> = emptySet(),
    taskStates: Map<SurahDownloadKey, SurahDownloadStatus> = emptyMap(),
    isCellularForNonZeroRated: () -> Boolean = { false },
    onDownloadPlaylistClick: () -> Unit = {},
    onCancelPlaylistDownloadClick: () -> Unit = {},
    bottomPadding: Int = 0,
    modifier: Modifier = Modifier
) {
    var showDownloadConfirmDialog by remember { mutableStateOf(false) }

    val uniqueGroupKeys = remember(groups) {
        groups.map { SurahDownloadKey(it.reciteur.id, it.sourate.numero) }.distinct()
    }
    val downloadedCount = remember(uniqueGroupKeys, downloadedKeys) {
        uniqueGroupKeys.count { it in downloadedKeys }
    }
    val pendingDownloadCount = (uniqueGroupKeys.size - downloadedCount).coerceAtLeast(0)
    val allDownloaded = uniqueGroupKeys.isNotEmpty() && pendingDownloadCount == 0

    val activeDownloadStatuses = uniqueGroupKeys.mapNotNull { key ->
        when (val status = taskStates[key]) {
            is SurahDownloadStatus.Downloading -> status
            is SurahDownloadStatus.Queued -> status
            else -> null
        }
    }
    val isPlaylistDownloading = activeDownloadStatuses.isNotEmpty()
    val currentDownloadingProgress = activeDownloadStatuses
        .filterIsInstance<SurahDownloadStatus.Downloading>()
        .firstOrNull()
        ?.progress
        ?.takeIf { it > 0f }
        ?.coerceIn(0f, 1f)

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = playlistName,
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBackClick) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(id = R.string.collapse),
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        },
        containerColor = MaterialTheme.colorScheme.background,
        modifier = modifier
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            // Header summary card (stacked vertically)
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant
                )
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(18.dp)
                ) {
                    Text(
                        text = playlistName,
                        style = MaterialTheme.typography.headlineSmall,
                        color = TealAccent,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    val countText = buildString {
                        append(formatTrackCountArabic(groups.size))
                        if (downloadedCount > 0 && uniqueGroupKeys.isNotEmpty()) {
                            append(" • ${downloadedCount.toArabicIndic()}/${uniqueGroupKeys.size.toArabicIndic()} ${stringResource(id = R.string.downloaded_badge)}")
                        }
                    }
                    Text(
                        text = countText,
                        style = MaterialTheme.typography.bodyMedium,
                        color = GoldPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )

                    if (groups.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(14.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Button(
                                onClick = onPlayAllClick,
                                modifier = Modifier.weight(1f),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = TealAccent,
                                    contentColor = MaterialTheme.colorScheme.onPrimary
                                ),
                                shape = RoundedCornerShape(14.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.PlayArrow,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = stringResource(id = R.string.play_all),
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            when {
                                isPlaylistDownloading -> {
                                    OutlinedButton(
                                        onClick = onCancelPlaylistDownloadClick,
                                        modifier = Modifier.weight(1f),
                                        shape = RoundedCornerShape(14.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Close,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.error,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = stringResource(id = R.string.download_cancel),
                                            style = MaterialTheme.typography.labelLarge,
                                            color = MaterialTheme.colorScheme.error,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }

                                allDownloaded -> {
                                    Surface(
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(40.dp)
                                            .border(
                                                width = 1.dp,
                                                color = TealAccent.copy(alpha = 0.25f),
                                                shape = RoundedCornerShape(14.dp)
                                            ),
                                        color = TealDark.copy(alpha = 0.45f),
                                        shape = RoundedCornerShape(14.dp)
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.Center,
                                            modifier = Modifier.padding(horizontal = 12.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.CheckCircle,
                                                contentDescription = null,
                                                tint = TealAccent.copy(alpha = 0.85f),
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text(
                                                text = stringResource(id = R.string.downloaded_all_badge),
                                                style = MaterialTheme.typography.labelMedium,
                                                color = TealAccent.copy(alpha = 0.9f),
                                                fontWeight = FontWeight.Medium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }

                                else -> {
                                    OutlinedButton(
                                        onClick = { showDownloadConfirmDialog = true },
                                        modifier = Modifier.weight(1f),
                                        shape = RoundedCornerShape(14.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.CloudDownload,
                                            contentDescription = null,
                                            tint = TealAccent,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = stringResource(id = R.string.download_playlist),
                                            style = MaterialTheme.typography.labelLarge,
                                            color = TealAccent,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }

                        if (isPlaylistDownloading) {
                            Spacer(modifier = Modifier.height(10.dp))
                            if (currentDownloadingProgress != null) {
                                LinearProgressIndicator(
                                    progress = { currentDownloadingProgress },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(4.dp)
                                        .clip(RoundedCornerShape(2.dp)),
                                    color = TealAccent,
                                    trackColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.5f)
                                )
                            } else {
                                LinearProgressIndicator(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(4.dp)
                                        .clip(RoundedCornerShape(2.dp)),
                                    color = TealAccent,
                                    trackColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.5f)
                                )
                            }
                        }
                    }
                }
            }

            // Surahs List or Empty State
            if (groups.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(start = 32.dp, top = 32.dp, end = 32.dp, bottom = (bottomPadding + 32).dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.QueueMusic,
                            contentDescription = null,
                            tint = TextTertiary,
                            modifier = Modifier.size(64.dp)
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        Text(
                            text = stringResource(id = R.string.no_tracks_in_playlist),
                            style = MaterialTheme.typography.bodyLarge,
                            color = TextSecondary,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = 16.dp,
                        top = 8.dp,
                        end = 16.dp,
                        bottom = (bottomPadding + 16).dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    itemsIndexed(groups, key = { _, group -> group.stableKey }) { index, group ->
                        val isCurrentPlaying = group.matchesMediaId(currentPlayingMediaId)
                        val downloadKey = SurahDownloadKey(group.reciteur.id, group.sourate.numero)
                        val isDownloaded = downloadKey in downloadedKeys
                        val taskStatus = taskStates[downloadKey]

                        PlaylistSurahCard(
                            group = group,
                            index = index,
                            isCurrentlyPlaying = isCurrentPlaying,
                            isAudioPlaying = isAudioPlaying,
                            isDownloaded = isDownloaded,
                            taskStatus = taskStatus,
                            canMoveUp = index > 0,
                            canMoveDown = index < groups.size - 1,
                            onClick = { onGroupClick(group) },
                            onDeleteClick = { onDeleteGroupClick(group) },
                            onMoveUpClick = { onMoveGroupUpClick(index) },
                            onMoveDownClick = { onMoveGroupDownClick(index) }
                        )
                    }
                }
            }
        }
    }

    if (showDownloadConfirmDialog) {
        val showCellularWarning = isCellularForNonZeroRated()
        val baseMessage = stringResource(
            id = R.string.download_playlist_confirm_message,
            pendingDownloadCount.toArabicIndic()
        )
        val fullMessage = if (showCellularWarning) {
            baseMessage + "\n\n" + stringResource(id = R.string.download_playlist_confirm_cellular_warning)
        } else {
            baseMessage
        }

        AlertDialog(
            onDismissRequest = { showDownloadConfirmDialog = false },
            title = {
                Text(
                    text = stringResource(id = R.string.download_playlist_confirm_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
            },
            text = {
                Text(
                    text = fullMessage,
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDownloadConfirmDialog = false
                        onDownloadPlaylistClick()
                    }
                ) {
                    Text(
                        text = stringResource(id = R.string.download_confirm_button),
                        color = TealAccent,
                        fontWeight = FontWeight.Bold
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showDownloadConfirmDialog = false }) {
                    Text(
                        text = stringResource(id = R.string.cancel),
                        color = TextSecondary
                    )
                }
            },
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
            shape = RoundedCornerShape(16.dp)
        )
    }
}

@Composable
private fun PlaylistSurahCard(
    group: PlaylistSurahGroup,
    index: Int,
    isCurrentlyPlaying: Boolean,
    isAudioPlaying: Boolean,
    isDownloaded: Boolean,
    taskStatus: SurahDownloadStatus?,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onClick: () -> Unit,
    onDeleteClick: () -> Unit,
    onMoveUpClick: () -> Unit,
    onMoveDownClick: () -> Unit
) {
    val isDownloadingOrQueued = taskStatus is SurahDownloadStatus.Downloading ||
        taskStatus is SurahDownloadStatus.Queued

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .shadow(2.dp, RoundedCornerShape(16.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (isCurrentlyPlaying) {
                MaterialTheme.colorScheme.surfaceVariant
            } else {
                MaterialTheme.colorScheme.surface
            }
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Track Number with RadialAudioBars when playing
            Box(
                modifier = Modifier.size(42.dp),
                contentAlignment = Alignment.Center
            ) {
                if (isCurrentlyPlaying) {
                    RadialAudioBars(
                        modifier = Modifier.size(42.dp),
                        isPlaying = isAudioPlaying,
                        barColor = TealAccent
                    )
                }

                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(
                            if (isCurrentlyPlaying) TealDark else MaterialTheme.colorScheme.surfaceVariant
                        )
                        .border(
                            width = 1.dp,
                            color = if (isCurrentlyPlaying) TealAccent else MaterialTheme.colorScheme.outlineVariant,
                            shape = CircleShape
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = (index + 1).toArabicIndic(),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isCurrentlyPlaying) TealAccent else GoldPrimary,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = group.sourate.nomArabe,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(2.dp))
                val versesCount = formatAyahCountArabic(group.sourate.nombreVersets)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "${group.reciteur.nom} • $versesCount",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (isDownloadingOrQueued) {
                        Spacer(modifier = Modifier.width(6.dp))
                        CircularProgressIndicator(
                            modifier = Modifier.size(14.dp),
                            strokeWidth = 1.8.dp,
                            color = TealAccent
                        )
                    } else if (taskStatus is SurahDownloadStatus.Failed) {
                        Spacer(modifier = Modifier.width(6.dp))
                        Icon(
                            imageVector = Icons.Default.ErrorOutline,
                            contentDescription = stringResource(id = R.string.download_cd_failed),
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(14.dp)
                        )
                    } else if (isDownloaded) {
                        Spacer(modifier = Modifier.width(6.dp))
                        Icon(
                            imageVector = Icons.Default.CheckCircle,
                            contentDescription = stringResource(id = R.string.downloaded_badge),
                            tint = TealAccent,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }
            }

            // Reorder actions (Up / Down) — keep fixed slots so columns align across every row
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (canMoveUp) {
                    IconButton(
                        onClick = onMoveUpClick,
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.KeyboardArrowUp,
                            contentDescription = stringResource(id = R.string.move_up),
                            tint = TextSecondary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                } else {
                    Spacer(modifier = Modifier.size(32.dp))
                }
                if (canMoveDown) {
                    IconButton(
                        onClick = onMoveDownClick,
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.KeyboardArrowDown,
                            contentDescription = stringResource(id = R.string.move_down),
                            tint = TextSecondary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                } else {
                    Spacer(modifier = Modifier.size(32.dp))
                }

                // Delete track button
                IconButton(
                    onClick = onDeleteClick,
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Delete,
                        contentDescription = stringResource(id = R.string.delete),
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}
