package com.alfred.kitabalhuda.ui.library

import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.OfflinePin
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRowDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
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
import com.alfred.kitabalhuda.database.dao.ListeningHistoryDao.HistoryItem
import com.alfred.kitabalhuda.database.dao.PlaylistDao.PlaylistWithCount
import com.alfred.kitabalhuda.database.entity.PlaylistEntity
import com.alfred.kitabalhuda.download.ActiveDownloadsSummary
import com.alfred.kitabalhuda.download.DownloadedReciterGroup
import com.alfred.kitabalhuda.download.DownloadedSurahEntry
import com.alfred.kitabalhuda.ui.theme.GoldContainer
import com.alfred.kitabalhuda.ui.theme.GoldLight
import com.alfred.kitabalhuda.ui.theme.GoldPrimary
import com.alfred.kitabalhuda.ui.theme.TealAccent
import com.alfred.kitabalhuda.ui.theme.TealDark
import com.alfred.kitabalhuda.ui.theme.TextSecondary
import com.alfred.kitabalhuda.ui.theme.TextTertiary
import com.alfred.kitabalhuda.utils.formatFileSizeArabic
import com.alfred.kitabalhuda.utils.formatPercentArabic
import com.alfred.kitabalhuda.utils.toArabicIndic

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    playlistsWithCount: List<PlaylistWithCount>,
    historyItems: List<HistoryItem>,
    onPlaylistClick: (PlaylistEntity) -> Unit,
    onEditPlaylistClick: (PlaylistEntity) -> Unit,
    onDeletePlaylistClick: (PlaylistEntity) -> Unit,
    onCreatePlaylistClick: () -> Unit,
    onHistoryItemClick: (HistoryItem) -> Unit,
    reciterGroups: List<DownloadedReciterGroup> = emptyList(),
    totalDownloadedSurahs: Int = 0,
    totalDownloadedSizeBytes: Long = 0L,
    activeSummary: ActiveDownloadsSummary = ActiveDownloadsSummary(),
    onCancelAllDownloadsClick: () -> Unit = {},
    onPlayOfflineClick: (reciterId: Int, reciterName: String, startSurahNumber: Int) -> Unit = { _, _, _ -> },
    onDeleteDownloadedSurahClick: (reciterId: Int, sourateNumero: Int) -> Unit = { _, _ -> },
    onDeleteDownloadedReciterClick: (reciterId: Int) -> Unit = {},
    onDeleteAllDownloadsClick: () -> Unit = {},
    bottomPadding: Int = 0,
    modifier: Modifier = Modifier
) {
    var selectedTabIndex by rememberSaveable { mutableIntStateOf(0) }
    val tabTitles = listOf(
        stringResource(id = R.string.tab_playlists),
        stringResource(id = R.string.tab_history),
        stringResource(id = R.string.tab_downloads)
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding()
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Tab Row
            PrimaryTabRow(
                selectedTabIndex = selectedTabIndex,
                containerColor = MaterialTheme.colorScheme.surface,
                contentColor = TealAccent,
                indicator = {
                    TabRowDefaults.PrimaryIndicator(
                        modifier = Modifier.tabIndicatorOffset(selectedTabIndex),
                        color = TealAccent
                    )
                }
            ) {
                tabTitles.forEachIndexed { index, title ->
                    Tab(
                        selected = selectedTabIndex == index,
                        onClick = { selectedTabIndex = index },
                        text = {
                            Text(
                                text = title,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = if (selectedTabIndex == index) FontWeight.Bold else FontWeight.Medium,
                                color = if (selectedTabIndex == index) TealAccent else TextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    )
                }
            }

            // Tab Content
            when (selectedTabIndex) {
                0 -> PlaylistsTabContent(
                    playlistsWithCount = playlistsWithCount,
                    onPlaylistClick = onPlaylistClick,
                    onEditPlaylistClick = onEditPlaylistClick,
                    onDeletePlaylistClick = onDeletePlaylistClick,
                    bottomPadding = bottomPadding
                )
                1 -> HistoryTabContent(
                    historyItems = historyItems,
                    onHistoryItemClick = onHistoryItemClick,
                    bottomPadding = bottomPadding
                )
                2 -> DownloadsTabContent(
                    reciterGroups = reciterGroups,
                    totalDownloadedSurahs = totalDownloadedSurahs,
                    totalDownloadedSizeBytes = totalDownloadedSizeBytes,
                    activeSummary = activeSummary,
                    onCancelAllDownloadsClick = onCancelAllDownloadsClick,
                    onPlayOfflineClick = onPlayOfflineClick,
                    onDeleteDownloadedSurahClick = onDeleteDownloadedSurahClick,
                    onDeleteDownloadedReciterClick = onDeleteDownloadedReciterClick,
                    onDeleteAllDownloadsClick = onDeleteAllDownloadsClick,
                    bottomPadding = bottomPadding
                )
            }
        }

        // Floating Action Button for Creating Playlists (Visible strictly on Tab 0)
        if (selectedTabIndex == 0) {
            FloatingActionButton(
                onClick = onCreatePlaylistClick,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(
                        start = 20.dp,
                        top = 20.dp,
                        end = 20.dp,
                        bottom = (bottomPadding + 20).dp
                    ),
                containerColor = TealAccent,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                shape = CircleShape
            ) {
                Icon(
                    imageVector = Icons.Default.Add,
                    contentDescription = stringResource(id = R.string.create_playlist)
                )
            }
        }
    }
}

@Composable
private fun PlaylistsTabContent(
    playlistsWithCount: List<PlaylistWithCount>,
    onPlaylistClick: (PlaylistEntity) -> Unit,
    onEditPlaylistClick: (PlaylistEntity) -> Unit,
    onDeletePlaylistClick: (PlaylistEntity) -> Unit,
    bottomPadding: Int
) {
    if (playlistsWithCount.isEmpty()) {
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
                    text = stringResource(id = R.string.no_playlists_yet),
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
                top = 14.dp,
                end = 16.dp,
                bottom = (bottomPadding + 16).dp
            ),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            items(playlistsWithCount, key = { it.playlist.id }) { item ->
                PlaylistItemCard(
                    item = item,
                    onClick = { onPlaylistClick(item.playlist) },
                    onEditClick = { onEditPlaylistClick(item.playlist) },
                    onDeleteClick = { onDeletePlaylistClick(item.playlist) }
                )
            }
        }
    }
}

@Composable
private fun PlaylistItemCard(
    item: PlaylistWithCount,
    onClick: () -> Unit,
    onEditClick: () -> Unit,
    onDeleteClick: () -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .shadow(2.dp, RoundedCornerShape(16.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(46.dp)
                    .clip(CircleShape)
                    .background(TealDark),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.PlaylistPlay,
                    contentDescription = null,
                    tint = TealAccent,
                    modifier = Modifier.size(26.dp)
                )
            }

            Spacer(modifier = Modifier.width(14.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.playlist.name,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(2.dp))
                val tracksCountLabel = "${item.trackCount.toArabicIndic()} ${stringResource(id = R.string.tracks_count)}"
                Text(
                    text = tracksCountLabel,
                    style = MaterialTheme.typography.bodySmall,
                    color = GoldPrimary
                )
            }

            Box {
                IconButton(onClick = { menuExpanded = true }) {
                    Icon(
                        imageVector = Icons.Default.MoreVert,
                        contentDescription = stringResource(id = R.string.options),
                        tint = TextSecondary
                    )
                }

                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                    modifier = Modifier.background(MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = stringResource(id = R.string.edit_playlist),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Default.Edit,
                                contentDescription = null,
                                tint = TealAccent
                            )
                        },
                        onClick = {
                            menuExpanded = false
                            onEditClick()
                        }
                    )
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = stringResource(id = R.string.delete),
                                color = MaterialTheme.colorScheme.error
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Default.Delete,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error
                            )
                        },
                        onClick = {
                            menuExpanded = false
                            onDeleteClick()
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun HistoryTabContent(
    historyItems: List<HistoryItem>,
    onHistoryItemClick: (HistoryItem) -> Unit,
    bottomPadding: Int
) {
    if (historyItems.isEmpty()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(start = 32.dp, top = 32.dp, end = 32.dp, bottom = (bottomPadding + 32).dp),
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(
                    imageVector = Icons.Default.History,
                    contentDescription = null,
                    tint = TextTertiary,
                    modifier = Modifier.size(64.dp)
                )
                Spacer(modifier = Modifier.height(16.dp))
                Text(
                    text = stringResource(id = R.string.no_history_yet),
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
                top = 14.dp,
                end = 16.dp,
                bottom = (bottomPadding + 16).dp
            ),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            items(historyItems, key = { it.history.id }) { item ->
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .shadow(2.dp, RoundedCornerShape(16.dp))
                        .clickable { onHistoryItemClick(item) },
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surface
                    )
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(42.dp)
                                .clip(CircleShape)
                                .background(TealDark),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.PlayArrow,
                                contentDescription = null,
                                tint = TealAccent,
                                modifier = Modifier.size(24.dp)
                            )
                        }

                        Spacer(modifier = Modifier.width(14.dp))

                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = item.sourate.nomArabe,
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                fontWeight = FontWeight.Bold
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = item.reciteur.nom,
                                style = MaterialTheme.typography.bodySmall,
                                color = GoldPrimary
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DownloadsTabContent(
    reciterGroups: List<DownloadedReciterGroup>,
    totalDownloadedSurahs: Int,
    totalDownloadedSizeBytes: Long,
    activeSummary: ActiveDownloadsSummary,
    onCancelAllDownloadsClick: () -> Unit,
    onPlayOfflineClick: (reciterId: Int, reciterName: String, startSurahNumber: Int) -> Unit,
    onDeleteDownloadedSurahClick: (reciterId: Int, sourateNumero: Int) -> Unit,
    onDeleteDownloadedReciterClick: (reciterId: Int) -> Unit,
    onDeleteAllDownloadsClick: () -> Unit,
    bottomPadding: Int
) {
    var expandedReciterIds by rememberSaveable { mutableStateOf(IntArray(0)) }
    var showDeleteAllDialog by remember { mutableStateOf(false) }
    var pendingDeleteReciter by remember { mutableStateOf<DownloadedReciterGroup?>(null) }
    var pendingDeleteSurah by remember { mutableStateOf<DownloadedSurahEntry?>(null) }

    if (reciterGroups.isEmpty() && !activeSummary.isActive) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(start = 32.dp, top = 32.dp, end = 32.dp, bottom = (bottomPadding + 32).dp),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(16.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.CloudDownload,
                    contentDescription = null,
                    tint = GoldPrimary,
                    modifier = Modifier.size(64.dp)
                )
                Spacer(modifier = Modifier.height(16.dp))
                Text(
                    text = stringResource(id = R.string.download_empty_title),
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = stringResource(id = R.string.download_empty_subtitle),
                    style = MaterialTheme.typography.bodyMedium,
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
                top = 14.dp,
                end = 16.dp,
                bottom = (bottomPadding + 16).dp
            ),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (activeSummary.isActive) {
                item(key = "active_downloads_banner") {
                    ActiveDownloadsBanner(
                        summary = activeSummary,
                        onCancelAllClick = onCancelAllDownloadsClick
                    )
                }
            }

            if (reciterGroups.isNotEmpty()) {
                item(key = "storage_summary_card") {
                    StorageSummaryCard(
                        totalSurahs = totalDownloadedSurahs,
                        totalSizeBytes = totalDownloadedSizeBytes,
                        onDeleteAllClick = { showDeleteAllDialog = true }
                    )
                }
            }

            items(reciterGroups, key = { "reciter_${it.reciteur.id}" }) { group ->
                val isExpanded = expandedReciterIds.contains(group.reciteur.id)
                DownloadedReciterCard(
                    group = group,
                    isExpanded = isExpanded,
                    onToggleExpand = {
                        expandedReciterIds = if (isExpanded) {
                            expandedReciterIds.filter { it != group.reciteur.id }.toIntArray()
                        } else {
                            expandedReciterIds + group.reciteur.id
                        }
                    },
                    onPlayOfflineClick = {
                        val firstSurahNumber = group.surahs.firstOrNull()?.sourate?.numero ?: return@DownloadedReciterCard
                        onPlayOfflineClick(group.reciteur.id, group.reciteur.nom, firstSurahNumber)
                    },
                    onDeleteReciterClick = { pendingDeleteReciter = group },
                    onSurahClick = { entry ->
                        onPlayOfflineClick(group.reciteur.id, group.reciteur.nom, entry.sourate.numero)
                    },
                    onDeleteSurahClick = { entry -> pendingDeleteSurah = entry }
                )
            }
        }
    }

    if (showDeleteAllDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteAllDialog = false },
            title = {
                Text(
                    text = stringResource(id = R.string.download_delete_all_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
            },
            text = {
                Text(
                    text = stringResource(
                        id = R.string.download_delete_all_message,
                        totalDownloadedSizeBytes.formatFileSizeArabic()
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteAllDialog = false
                        onDeleteAllDownloadsClick()
                    }
                ) {
                    Text(
                        text = stringResource(id = R.string.delete),
                        color = MaterialTheme.colorScheme.error,
                        fontWeight = FontWeight.Bold
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteAllDialog = false }) {
                    Text(
                        text = stringResource(id = R.string.cancel),
                        color = TealAccent
                    )
                }
            },
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
            shape = RoundedCornerShape(16.dp)
        )
    }

    pendingDeleteReciter?.let { group ->
        AlertDialog(
            onDismissRequest = { pendingDeleteReciter = null },
            title = {
                Text(
                    text = stringResource(id = R.string.download_delete_reciter_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
            },
            text = {
                Text(
                    text = stringResource(
                        id = R.string.download_delete_reciter_message,
                        group.reciteur.nom
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingDeleteReciter = null
                        onDeleteDownloadedReciterClick(group.reciteur.id)
                    }
                ) {
                    Text(
                        text = stringResource(id = R.string.delete),
                        color = MaterialTheme.colorScheme.error,
                        fontWeight = FontWeight.Bold
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteReciter = null }) {
                    Text(
                        text = stringResource(id = R.string.cancel),
                        color = TealAccent
                    )
                }
            },
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
            shape = RoundedCornerShape(16.dp)
        )
    }

    pendingDeleteSurah?.let { entry ->
        AlertDialog(
            onDismissRequest = { pendingDeleteSurah = null },
            title = {
                Text(
                    text = stringResource(id = R.string.download_delete_surah_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
            },
            text = {
                Text(
                    text = stringResource(
                        id = R.string.download_delete_surah_message,
                        entry.sourate.nomArabe,
                        entry.reciteur.nom
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingDeleteSurah = null
                        onDeleteDownloadedSurahClick(entry.reciteur.id, entry.sourate.numero)
                    }
                ) {
                    Text(
                        text = stringResource(id = R.string.delete),
                        color = MaterialTheme.colorScheme.error,
                        fontWeight = FontWeight.Bold
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteSurah = null }) {
                    Text(
                        text = stringResource(id = R.string.cancel),
                        color = TealAccent
                    )
                }
            },
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
            shape = RoundedCornerShape(16.dp)
        )
    }
}

@Composable
private fun ActiveDownloadsBanner(
    summary: ActiveDownloadsSummary,
    onCancelAllClick: () -> Unit
) {
    val progress = summary.currentProgress.coerceIn(0f, 1f)
    val progressPercent = (progress * 100f).toInt().formatPercentArabic()
    val titleText = if (summary.currentSurahName.isNotBlank()) {
        stringResource(id = R.string.download_active_banner_title, summary.currentSurahName)
    } else {
        stringResource(id = R.string.download_notification_preparing)
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .shadow(2.dp, RoundedCornerShape(16.dp)),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = TealDark
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Default.CloudDownload,
                    contentDescription = null,
                    tint = TealAccent,
                    modifier = Modifier.size(22.dp)
                )
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = titleText,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (summary.currentReciterName.isNotBlank()) {
                        Text(
                            text = summary.currentReciterName,
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = progressPercent,
                    style = MaterialTheme.typography.labelLarge,
                    color = TealAccent,
                    fontWeight = FontWeight.Bold
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            if (progress > 0f) {
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(3.dp)),
                    color = TealAccent,
                    trackColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.5f)
                )
            } else {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(3.dp)),
                    color = TealAccent,
                    trackColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.5f)
                )
            }

            Spacer(modifier = Modifier.height(6.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                val queueInfo = buildString {
                    if (summary.queuedCount > 0) {
                        append(
                            stringResource(
                                id = R.string.download_active_banner_queue,
                                summary.queuedCount.toArabicIndic()
                            )
                        )
                    }
                    if (summary.totalInBatch > 1) {
                        if (isNotEmpty()) append(" · ")
                        append("${summary.completedInBatch.toArabicIndic()}/${summary.totalInBatch.toArabicIndic()}")
                    }
                }
                Text(
                    text = queueInfo,
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )

                TextButton(onClick = onCancelAllClick) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = stringResource(id = R.string.download_cancel_all),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.error,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun StorageSummaryCard(
    totalSurahs: Int,
    totalSizeBytes: Long,
    onDeleteAllClick: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .shadow(2.dp, RoundedCornerShape(16.dp)),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(TealDark),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.OfflinePin,
                        contentDescription = null,
                        tint = TealAccent,
                        modifier = Modifier.size(22.dp)
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(id = R.string.downloads_title),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = stringResource(
                            id = R.string.download_storage_summary,
                            totalSurahs.toArabicIndic(),
                            totalSizeBytes.formatFileSizeArabic()
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = GoldPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            TextButton(onClick = onDeleteAllClick) {
                Icon(
                    imageVector = Icons.Default.DeleteSweep,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = stringResource(id = R.string.download_delete_all),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.error,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun DownloadedReciterCard(
    group: DownloadedReciterGroup,
    isExpanded: Boolean,
    onToggleExpand: () -> Unit,
    onPlayOfflineClick: () -> Unit,
    onDeleteReciterClick: () -> Unit,
    onSurahClick: (DownloadedSurahEntry) -> Unit,
    onDeleteSurahClick: (DownloadedSurahEntry) -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .shadow(2.dp, RoundedCornerShape(16.dp)),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        )
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // Header area (tap toggles expansion)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggleExpand)
                    .padding(start = 14.dp, top = 8.dp, end = 6.dp, bottom = 4.dp)
            ) {
                // Line 1: Reciter name + optional zero-rated badge + expand/collapse chevron
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = group.reciteur.nom,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )

                    if (group.reciteur.isZeroRated) {
                        Spacer(modifier = Modifier.width(8.dp))
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(GoldContainer)
                                .border(1.dp, GoldPrimary.copy(alpha = 0.5f), RoundedCornerShape(8.dp))
                                .padding(horizontal = 8.dp, vertical = 2.dp)
                        ) {
                            Text(
                                text = stringResource(id = R.string.badge_zero_rated),
                                style = MaterialTheme.typography.labelSmall,
                                color = GoldLight,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1
                            )
                        }
                    }

                    IconButton(
                        onClick = onToggleExpand,
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            imageVector = if (isExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                            contentDescription = stringResource(
                                id = if (isExpanded) R.string.download_collapse_reciter else R.string.download_expand_reciter
                            ),
                            tint = TextSecondary
                        )
                    }
                }

                // Line 2: Count + size + compact Play Offline & Delete Reciter actions
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(
                            id = R.string.download_storage_summary,
                            group.surahs.size.toArabicIndic(),
                            group.totalSizeBytes.formatFileSizeArabic()
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = GoldPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )

                    IconButton(
                        onClick = onPlayOfflineClick,
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.PlayArrow,
                            contentDescription = stringResource(id = R.string.download_play_offline),
                            tint = TealAccent
                        )
                    }

                    IconButton(
                        onClick = onDeleteReciterClick,
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Delete,
                            contentDescription = stringResource(id = R.string.download_delete_reciter_title),
                            tint = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }

            // Expanded surahs list
            AnimatedVisibility(visible = isExpanded) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 14.dp),
                        color = MaterialTheme.colorScheme.outlineVariant
                    )
                    group.surahs.forEachIndexed { idx, entry ->
                        DownloadedSurahRow(
                            entry = entry,
                            onClick = { onSurahClick(entry) },
                            onDeleteClick = { onDeleteSurahClick(entry) }
                        )
                        if (idx < group.surahs.lastIndex) {
                            HorizontalDivider(
                                modifier = Modifier.padding(horizontal = 14.dp),
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DownloadedSurahRow(
    entry: DownloadedSurahEntry,
    onClick: () -> Unit,
    onDeleteClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(start = 14.dp, top = 6.dp, end = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(TealDark)
                .border(1.dp, TealAccent.copy(alpha = 0.6f), CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = entry.sourate.numero.toArabicIndic(),
                style = MaterialTheme.typography.labelSmall,
                color = TealAccent,
                fontWeight = FontWeight.Bold
            )
        }

        Spacer(modifier = Modifier.width(12.dp))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = entry.sourate.nomArabe,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = entry.totalSizeBytes.formatFileSizeArabic(),
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        IconButton(
            onClick = onDeleteClick,
            modifier = Modifier.size(48.dp)
        ) {
            Icon(
                imageVector = Icons.Default.Delete,
                contentDescription = stringResource(id = R.string.download_delete),
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}
