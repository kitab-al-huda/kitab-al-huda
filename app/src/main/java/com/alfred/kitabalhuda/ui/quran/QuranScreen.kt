package com.alfred.kitabalhuda.ui.quran

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.alfred.kitabalhuda.R
import com.alfred.kitabalhuda.database.entity.SourateEntity
import com.alfred.kitabalhuda.download.ActiveDownloadsSummary
import com.alfred.kitabalhuda.download.SurahDownloadKey
import com.alfred.kitabalhuda.download.SurahDownloadStatus
import com.alfred.kitabalhuda.ui.player.RadialAudioBars
import com.alfred.kitabalhuda.ui.theme.GoldContainer
import com.alfred.kitabalhuda.ui.theme.GoldLight
import com.alfred.kitabalhuda.ui.theme.GoldPrimary
import com.alfred.kitabalhuda.ui.theme.TealAccent
import com.alfred.kitabalhuda.ui.theme.TealContainer
import com.alfred.kitabalhuda.ui.theme.TealDark
import com.alfred.kitabalhuda.ui.theme.TextPrimary
import com.alfred.kitabalhuda.ui.theme.TextSecondary
import com.alfred.kitabalhuda.ui.theme.TextTertiary
import com.alfred.kitabalhuda.utils.formatAyahCountArabic
import com.alfred.kitabalhuda.utils.formatPercentArabic
import com.alfred.kitabalhuda.utils.toArabicIndic

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun QuranScreen(
    sourates: List<SourateEntity>,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    selectedFilter: String, // "ALL", "MECCA", "MEDINA"
    onFilterSelected: (String) -> Unit,
    selectedReciterName: String,
    onReciterChipClick: () -> Unit,
    availableSurahNumbers: Set<Int>,
    currentPlayingSurahNumber: Int,
    isAudioPlaying: Boolean,
    onSurahClick: (SourateEntity) -> Unit,
    onOptionsClick: (SourateEntity) -> Unit,
    onSurahLongClick: (SourateEntity) -> Unit,
    selectedReciterId: Int = -1,
    isAvailableLoaded: Boolean = false,
    downloadedSurahNumbers: Set<Int> = emptySet(),
    taskStates: Map<SurahDownloadKey, SurahDownloadStatus> = emptyMap(),
    activeSummary: ActiveDownloadsSummary = ActiveDownloadsSummary(),
    onDownloadAllClick: () -> Unit = {},
    onCancelAllDownloadsClick: () -> Unit = {},
    onSurahDownloadClick: (SourateEntity, SurahDownloadStatus) -> Unit = { _, _ -> },
    bottomPadding: Int = 0,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding()
            .imePadding()
    ) {
        // Top Filter & Search Section
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp)
        ) {
            // Search Input
            OutlinedTextField(
                value = searchQuery,
                onValueChange = onSearchQueryChange,
                modifier = Modifier.fillMaxWidth(),
                placeholder = {
                    Text(
                        text = stringResource(id = R.string.search_hint),
                        color = TextTertiary
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Default.Search,
                        contentDescription = null,
                        tint = TealAccent
                    )
                },
                trailingIcon = {
                    if (searchQuery.isNotEmpty()) {
                        IconButton(onClick = { onSearchQueryChange("") }) {
                            Icon(
                                imageVector = Icons.Default.Clear,
                                contentDescription = null,
                                tint = TextSecondary
                            )
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = TealAccent,
                    unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                    focusedContainerColor = MaterialTheme.colorScheme.surface,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surface
                )
            )

            Spacer(modifier = Modifier.height(10.dp))

            // Reciter & Location Filter Chips Row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Selected Reciter Chip
                FilterChip(
                    selected = true,
                    onClick = onReciterChipClick,
                    modifier = Modifier.widthIn(max = 180.dp),
                    label = {
                        Text(
                            text = selectedReciterName,
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Default.Person,
                            contentDescription = null,
                            tint = GoldPrimary,
                            modifier = Modifier.size(16.dp)
                        )
                    },
                    shape = RoundedCornerShape(12.dp),
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                        selectedLabelColor = GoldLight
                    )
                )

                // Mecca Filter
                FilterChip(
                    selected = selectedFilter == "MECCA",
                    onClick = {
                        onFilterSelected(if (selectedFilter == "MECCA") "ALL" else "MECCA")
                    },
                    label = {
                        Text(
                            text = stringResource(id = R.string.filter_mecca),
                            style = MaterialTheme.typography.labelSmall
                        )
                    },
                    shape = RoundedCornerShape(12.dp),
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = TealContainer,
                        selectedLabelColor = TealAccent
                    )
                )

                // Medina Filter
                FilterChip(
                    selected = selectedFilter == "MEDINA",
                    onClick = {
                        onFilterSelected(if (selectedFilter == "MEDINA") "ALL" else "MEDINA")
                    },
                    label = {
                        Text(
                            text = stringResource(id = R.string.filter_medina),
                            style = MaterialTheme.typography.labelSmall
                        )
                    },
                    shape = RoundedCornerShape(12.dp),
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = TealContainer,
                        selectedLabelColor = TealAccent
                    )
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Compact Batch Download Strip
            val isBatchActiveForReciter =
                activeSummary.isActive && activeSummary.activeReciterId == selectedReciterId
            val allDownloaded =
                isAvailableLoaded &&
                    availableSurahNumbers.isNotEmpty() &&
                    availableSurahNumbers.all { it in downloadedSurahNumbers }
            val canDownloadAll = isAvailableLoaded && availableSurahNumbers.isNotEmpty()

            BatchDownloadStrip(
                isBatchActiveForReciter = isBatchActiveForReciter,
                allDownloaded = allDownloaded,
                canDownloadAll = canDownloadAll,
                activeSummary = activeSummary,
                onDownloadAllClick = onDownloadAllClick,
                onCancelAllDownloadsClick = onCancelAllDownloadsClick
            )
        }

        // Surah List
        LazyColumn(
            modifier = Modifier.fillMaxWidth().weight(1f),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = 4.dp,
                bottom = (bottomPadding + 16).dp
            ),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            items(sourates, key = { it.numero }) { sourate ->
                val isAvailable = availableSurahNumbers.isEmpty() || availableSurahNumbers.contains(sourate.numero)
                val isCurrentlyPlaying = currentPlayingSurahNumber == sourate.numero
                val key = SurahDownloadKey(selectedReciterId, sourate.numero)
                val taskStatus = taskStates[key]
                val effectiveStatus = when {
                    taskStatus is SurahDownloadStatus.Queued ||
                        taskStatus is SurahDownloadStatus.Downloading ||
                        taskStatus is SurahDownloadStatus.Failed -> taskStatus
                    sourate.numero in downloadedSurahNumbers ->
                        (taskStatus as? SurahDownloadStatus.Downloaded)
                            ?: SurahDownloadStatus.Downloaded(0L)
                    else -> SurahDownloadStatus.Idle
                }

                SurahItemCard(
                    sourate = sourate,
                    isAvailable = isAvailable,
                    isAvailableLoaded = isAvailableLoaded,
                    isCurrentlyPlaying = isCurrentlyPlaying,
                    isAudioPlaying = isAudioPlaying,
                    downloadStatus = effectiveStatus,
                    onClick = { onSurahClick(sourate) },
                    onDownloadClick = { onSurahDownloadClick(sourate, effectiveStatus) },
                    onOptionsClick = { onOptionsClick(sourate) },
                    onLongClick = { onSurahLongClick(sourate) }
                )
            }
        }
    }
}

@Composable
private fun BatchDownloadStrip(
    isBatchActiveForReciter: Boolean,
    allDownloaded: Boolean,
    canDownloadAll: Boolean,
    activeSummary: ActiveDownloadsSummary,
    onDownloadAllClick: () -> Unit,
    onCancelAllDownloadsClick: () -> Unit
) {
    when {
        isBatchActiveForReciter -> {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
                tonalElevation = 1.dp
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.CloudDownload,
                                    contentDescription = null,
                                    tint = TealAccent,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                val statusText = if (activeSummary.currentProgress > 0f) {
                                    stringResource(
                                        id = R.string.downloading_progress,
                                        (activeSummary.currentProgress * 100f).toInt().formatPercentArabic()
                                    )
                                } else {
                                    stringResource(id = R.string.downloading_short)
                                }
                                Text(
                                    text = statusText,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (activeSummary.totalInBatch > 0) {
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "${activeSummary.completedInBatch.toArabicIndic()}/${activeSummary.totalInBatch.toArabicIndic()}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = TealAccent,
                                    maxLines = 1
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        if (activeSummary.currentProgress > 0f) {
                            LinearProgressIndicator(
                                progress = { activeSummary.currentProgress.coerceIn(0f, 1f) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(4.dp)
                                    .clip(RoundedCornerShape(2.dp)),
                                color = TealAccent,
                                trackColor = MaterialTheme.colorScheme.outlineVariant
                            )
                        } else {
                            LinearProgressIndicator(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(4.dp)
                                    .clip(RoundedCornerShape(2.dp)),
                                color = TealAccent,
                                trackColor = MaterialTheme.colorScheme.outlineVariant
                            )
                        }
                    }

                    Spacer(modifier = Modifier.width(4.dp))

                    TextButton(
                        onClick = onCancelAllDownloadsClick,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = stringResource(id = R.string.download_cancel_all),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.error,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        allDownloaded -> {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                color = TealContainer
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.CheckCircle,
                        contentDescription = null,
                        tint = TealAccent,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = stringResource(id = R.string.downloaded_all_badge),
                        style = MaterialTheme.typography.labelMedium,
                        color = TealAccent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        else -> {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Start
            ) {
                FilledTonalButton(
                    onClick = onDownloadAllClick,
                    enabled = canDownloadAll,
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                    modifier = Modifier.heightIn(min = 38.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.CloudDownload,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = stringResource(id = R.string.download_all),
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SurahItemCard(
    sourate: SourateEntity,
    isAvailable: Boolean,
    isAvailableLoaded: Boolean,
    isCurrentlyPlaying: Boolean,
    isAudioPlaying: Boolean,
    downloadStatus: SurahDownloadStatus,
    onClick: () -> Unit,
    onDownloadClick: () -> Unit,
    onOptionsClick: () -> Unit,
    onLongClick: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .shadow(2.dp, RoundedCornerShape(16.dp))
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick
            ),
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
                .padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Surah Number Disc with RadialAudioBars animation when playing
            Box(
                modifier = Modifier.size(46.dp),
                contentAlignment = Alignment.Center
            ) {
                if (isCurrentlyPlaying) {
                    RadialAudioBars(
                        modifier = Modifier.size(46.dp),
                        isPlaying = isAudioPlaying,
                        barColor = TealAccent
                    )
                }

                Box(
                    modifier = Modifier
                        .size(36.dp)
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
                        text = sourate.numero.toArabicIndic(),
                        style = MaterialTheme.typography.labelMedium,
                        color = if (isCurrentlyPlaying) TealAccent else GoldPrimary,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            Spacer(modifier = Modifier.width(12.dp))

            // Surah Name and Verses Info
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = sourate.nomArabe,
                    style = MaterialTheme.typography.titleMedium,
                    color = if (isAvailable) MaterialTheme.colorScheme.onSurface else TextTertiary,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                Spacer(modifier = Modifier.height(2.dp))

                val place = if (sourate.lieuRevelation.equals("Meccan", ignoreCase = true) ||
                    sourate.lieuRevelation.equals("MECCA", ignoreCase = true)
                ) {
                    stringResource(id = R.string.filter_mecca)
                } else {
                    stringResource(id = R.string.filter_medina)
                }
                val verses = formatAyahCountArabic(sourate.nombreVersets)

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = if (isAvailable) "$place • $verses" else stringResource(id = R.string.surah_unavailable),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (isAvailable) TextSecondary else MaterialTheme.colorScheme.error,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )

                    if (isAvailable && isAvailableLoaded) {
                        when (downloadStatus) {
                            is SurahDownloadStatus.Downloaded -> {
                                Spacer(modifier = Modifier.width(6.dp))
                                Icon(
                                    imageVector = Icons.Default.CheckCircle,
                                    contentDescription = stringResource(id = R.string.downloaded_badge),
                                    tint = TealAccent,
                                    modifier = Modifier.size(14.dp)
                                )
                            }

                            is SurahDownloadStatus.Queued -> {
                                Spacer(modifier = Modifier.width(6.dp))
                                CircularProgressIndicator(
                                    modifier = Modifier.size(12.dp),
                                    color = TealAccent,
                                    strokeWidth = 1.5.dp
                                )
                            }

                            is SurahDownloadStatus.Downloading -> {
                                val safeProgress = downloadStatus.progress.coerceIn(0f, 1f)
                                Spacer(modifier = Modifier.width(6.dp))
                                if (downloadStatus.totalBytes > 0L || safeProgress > 0f) {
                                    CircularProgressIndicator(
                                        progress = { safeProgress },
                                        modifier = Modifier.size(12.dp),
                                        color = TealAccent,
                                        trackColor = MaterialTheme.colorScheme.outlineVariant,
                                        strokeWidth = 1.5.dp
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = (safeProgress * 100f).toInt().formatPercentArabic(),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = TealAccent,
                                        maxLines = 1
                                    )
                                } else {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(12.dp),
                                        color = TealAccent,
                                        strokeWidth = 1.5.dp
                                    )
                                }
                            }

                            is SurahDownloadStatus.Failed -> {
                                Spacer(modifier = Modifier.width(6.dp))
                                Icon(
                                    imageVector = Icons.Default.ErrorOutline,
                                    contentDescription = stringResource(id = R.string.download_cd_failed),
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(14.dp)
                                )
                            }

                            is SurahDownloadStatus.Idle -> Unit
                        }
                    }
                }
            }

            // Options (3 vertical dots) menu containing Add to Playlist & Download action
            var menuExpanded by remember { mutableStateOf(false) }
            Box {
                IconButton(
                    onClick = { menuExpanded = true },
                    modifier = Modifier.size(48.dp)
                ) {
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
                                text = stringResource(id = R.string.add_to_playlist),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.PlaylistAdd,
                                contentDescription = null,
                                tint = TealAccent
                            )
                        },
                        onClick = {
                            menuExpanded = false
                            onOptionsClick()
                        }
                    )

                    if (isAvailable && isAvailableLoaded) {
                        val (labelRes, icon, tint) = when (downloadStatus) {
                            is SurahDownloadStatus.Idle -> Triple(
                                R.string.download_surah,
                                Icons.Default.CloudDownload,
                                TealAccent
                            )
                            is SurahDownloadStatus.Queued,
                            is SurahDownloadStatus.Downloading -> Triple(
                                R.string.download_cancel,
                                Icons.Default.Close,
                                MaterialTheme.colorScheme.error
                            )
                            is SurahDownloadStatus.Downloaded -> Triple(
                                R.string.download_delete,
                                Icons.Default.Delete,
                                MaterialTheme.colorScheme.error
                            )
                            is SurahDownloadStatus.Failed -> Triple(
                                R.string.download_retry,
                                Icons.Default.Refresh,
                                TealAccent
                            )
                        }
                        val textColor = if (downloadStatus is SurahDownloadStatus.Queued ||
                            downloadStatus is SurahDownloadStatus.Downloading ||
                            downloadStatus is SurahDownloadStatus.Downloaded
                        ) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        }

                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = stringResource(id = labelRes),
                                    color = textColor
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = icon,
                                    contentDescription = null,
                                    tint = tint
                                )
                            },
                            onClick = {
                                menuExpanded = false
                                onDownloadClick()
                            }
                        )
                    }
                }
            }
        }
    }
}
