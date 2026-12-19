package com.alfred.kitabalhuda.ui.quran

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.DataSaverOn
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SearchOff
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.platform.rememberNestedScrollInteropConnection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.alfred.kitabalhuda.R
import com.alfred.kitabalhuda.database.entity.ReciteurEntity
import com.alfred.kitabalhuda.repository.CatalogSyncRepository
import com.alfred.kitabalhuda.repository.CatalogSyncResult
import com.alfred.kitabalhuda.repository.ReciteurRepository
import com.alfred.kitabalhuda.ui.theme.GoldContainer
import com.alfred.kitabalhuda.ui.theme.GoldLight
import com.alfred.kitabalhuda.ui.theme.GoldPrimary
import com.alfred.kitabalhuda.ui.theme.KitabAlHudaTheme
import com.alfred.kitabalhuda.ui.theme.TealAccent
import com.alfred.kitabalhuda.ui.theme.TealContainer
import com.alfred.kitabalhuda.ui.theme.TealDark
import com.alfred.kitabalhuda.ui.theme.TextSecondary
import com.alfred.kitabalhuda.ui.theme.TextTertiary
import com.alfred.kitabalhuda.utils.ReciterPreferences
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import kotlinx.coroutines.launch
import org.koin.android.ext.android.inject

class ReciterSelectionBottomSheet : BottomSheetDialogFragment() {

    private val repository: ReciteurRepository by inject()
    private val catalogSyncRepository: CatalogSyncRepository by inject()

    companion object {
        const val TAG = "ReciterSelectionBottomSheet"

        const val RESULT_RECITER_ID = "reciterId"
        const val RESULT_RECITER_NAME = "reciterName"
        const val RESULT_SOURATE_NUMERO = "sourateNumero"
        const val RESULT_SOURATE_NOM = "sourateNom"

        private const val ARG_REQUEST_KEY = "arg_request_key"
        private const val ARG_SOURATE_NUMERO = "arg_sourate_numero"
        private const val ARG_SOURATE_NOM = "arg_sourate_nom"

        fun newInstance(
            requestKey: String = "reciterSelectionRequest",
            sourateNumero: Int = -1,
            sourateNom: String? = null
        ): ReciterSelectionBottomSheet {
            val sheet = ReciterSelectionBottomSheet()
            val args = Bundle().apply {
                putString(ARG_REQUEST_KEY, requestKey)
                putInt(ARG_SOURATE_NUMERO, sourateNumero)
                putString(ARG_SOURATE_NOM, sourateNom)
            }
            sheet.arguments = args
            return sheet
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        val requestKey = arguments?.getString(ARG_REQUEST_KEY) ?: "reciterSelectionRequest"
        val sourateNumero = arguments?.getInt(ARG_SOURATE_NUMERO) ?: -1
        val sourateNom = arguments?.getString(ARG_SOURATE_NOM)
        val currentReciterId = ReciterPreferences.getSelectedReciterId(requireContext())

        return ComposeView(requireContext()).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                KitabAlHudaTheme {
                    val reciters by repository.getAllReciteurs().collectAsState(initial = emptyList())
                    val coroutineScope = rememberCoroutineScope()
                    var isSyncing by remember { mutableStateOf(false) }

                    ReciterSelectionContent(
                        reciters = reciters,
                        selectedReciterId = currentReciterId,
                        isSyncing = isSyncing,
                        onRefreshClick = {
                            if (!isSyncing) {
                                isSyncing = true
                                val appContext = requireContext().applicationContext
                                coroutineScope.launch {
                                    val messageRes = try {
                                        when (catalogSyncRepository.syncIfNeeded(force = true)) {
                                            is CatalogSyncResult.Updated -> R.string.catalog_sync_success
                                            is CatalogSyncResult.Skipped -> R.string.catalog_sync_up_to_date
                                            is CatalogSyncResult.NetworkError -> R.string.catalog_sync_failed
                                        }
                                    } finally {
                                        isSyncing = false
                                    }
                                    Toast.makeText(appContext, messageRes, Toast.LENGTH_SHORT).show()
                                }
                            }
                        },
                        onReciterSelected = { reciter ->
                            ReciterPreferences.setSelectedReciter(requireContext(), reciter.id, reciter.nom)

                            val result = Bundle().apply {
                                putInt(RESULT_RECITER_ID, reciter.id)
                                putString(RESULT_RECITER_NAME, reciter.nom)
                                putInt(RESULT_SOURATE_NUMERO, sourateNumero)
                                putString(RESULT_SOURATE_NOM, sourateNom)
                            }
                            parentFragmentManager.setFragmentResult(requestKey, result)
                            dismiss()
                        }
                    )
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        dialog?.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)?.let { sheet ->
            val behavior = BottomSheetBehavior.from(sheet)
            behavior.state = BottomSheetBehavior.STATE_EXPANDED
            behavior.skipCollapsed = true
        }
    }

    override fun getTheme(): Int = R.style.Theme_KitabAlHuda_BottomSheet
}

internal fun extractDistinctRiwayas(reciters: List<ReciteurEntity>): List<String> =
    reciters.mapNotNull { it.riwaya?.trim()?.takeIf { riwaya -> riwaya.isNotEmpty() } }
        .distinct()

internal fun filterReciters(
    reciters: List<ReciteurEntity>,
    query: String,
    zeroRatedOnly: Boolean,
    selectedRiwaya: String?
): List<ReciteurEntity> {
    val normalizedQuery = SourateViewModel.normalizeArabic(query)
    return reciters.filter { reciter ->
        val matchesZeroRated = !zeroRatedOnly || reciter.isZeroRated
        val matchesRiwaya = selectedRiwaya == null || reciter.riwaya?.trim() == selectedRiwaya
        val matchesQuery = normalizedQuery.isEmpty() ||
            SourateViewModel.normalizeArabic(reciter.nom).contains(normalizedQuery) ||
            (reciter.riwaya != null && SourateViewModel.normalizeArabic(reciter.riwaya).contains(normalizedQuery)) ||
            (reciter.description != null && SourateViewModel.normalizeArabic(reciter.description).contains(normalizedQuery))
        matchesZeroRated && matchesRiwaya && matchesQuery
    }
}

@Composable
private fun ReciterSelectionContent(
    reciters: List<ReciteurEntity>,
    selectedReciterId: Int,
    isSyncing: Boolean,
    onRefreshClick: () -> Unit,
    onReciterSelected: (ReciteurEntity) -> Unit
) {
    val nestedScrollInterop = rememberNestedScrollInteropConnection()
    val focusManager = LocalFocusManager.current
    val listState = rememberLazyListState()

    var searchQuery by remember { mutableStateOf("") }
    var zeroRatedOnly by remember { mutableStateOf(false) }
    var selectedRiwaya by remember { mutableStateOf<String?>(null) }

    val distinctRiwayas = remember(reciters) { extractDistinctRiwayas(reciters) }
    val hasZeroRated = remember(reciters) { reciters.any { it.isZeroRated } }
    val filteredReciters = remember(reciters, searchQuery, zeroRatedOnly, selectedRiwaya) {
        filterReciters(
            reciters = reciters,
            query = searchQuery,
            zeroRatedOnly = zeroRatedOnly,
            selectedRiwaya = selectedRiwaya
        )
    }

    LaunchedEffect(searchQuery, zeroRatedOnly, selectedRiwaya) {
        if (filteredReciters.isNotEmpty()) {
            listState.scrollToItem(0)
        }
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .imePadding(),
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .nestedScroll(nestedScrollInterop)
                .scrollable(
                    state = rememberScrollableState { 0f },
                    orientation = Orientation.Vertical
                )
                .padding(horizontal = 20.dp, vertical = 16.dp)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp, bottom = 12.dp),
                contentAlignment = Alignment.Center
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.outlineVariant,
                    shape = RoundedCornerShape(2.dp),
                    modifier = Modifier
                        .width(40.dp)
                        .height(4.dp)
                ) {}
            }

            Box(
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = stringResource(id = R.string.choose_reciter),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.align(Alignment.Center)
                )

                IconButton(
                    onClick = onRefreshClick,
                    enabled = !isSyncing,
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .size(36.dp)
                ) {
                    if (isSyncing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = TealAccent
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = stringResource(id = R.string.refresh_reciters),
                            tint = TealAccent,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = {
                    Text(
                        text = stringResource(id = R.string.search_reciter_hint),
                        color = TextTertiary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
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
                        IconButton(onClick = { searchQuery = "" }) {
                            Icon(
                                imageVector = Icons.Default.Clear,
                                contentDescription = stringResource(id = R.string.clear_search),
                                tint = TextSecondary
                            )
                        }
                    }
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
                shape = RoundedCornerShape(14.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = TealAccent,
                    unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.25f)
                )
            )

            if (hasZeroRated || distinctRiwayas.size > 1) {
                Spacer(modifier = Modifier.height(10.dp))

                LazyRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(horizontal = 2.dp)
                ) {
                    item(key = "filter_all") {
                        FilterChip(
                            selected = !zeroRatedOnly && selectedRiwaya == null,
                            onClick = {
                                zeroRatedOnly = false
                                selectedRiwaya = null
                            },
                            label = {
                                Text(
                                    text = stringResource(id = R.string.filter_all),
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

                    if (hasZeroRated) {
                        item(key = "filter_zero_rated") {
                            FilterChip(
                                selected = zeroRatedOnly,
                                onClick = { zeroRatedOnly = !zeroRatedOnly },
                                label = {
                                    Text(
                                        text = stringResource(id = R.string.badge_zero_rated),
                                        style = MaterialTheme.typography.labelSmall
                                    )
                                },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Default.DataSaverOn,
                                        contentDescription = null,
                                        tint = TealAccent,
                                        modifier = Modifier.size(15.dp)
                                    )
                                },
                                shape = RoundedCornerShape(12.dp),
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = TealDark,
                                    selectedLabelColor = TealAccent
                                )
                            )
                        }
                    }

                    if (distinctRiwayas.size > 1) {
                        items(distinctRiwayas, key = { "riwaya_$it" }) { riwaya ->
                            val isSelected = selectedRiwaya == riwaya
                            FilterChip(
                                selected = isSelected,
                                onClick = {
                                    selectedRiwaya = if (isSelected) null else riwaya
                                },
                                label = {
                                    Text(
                                        text = riwaya,
                                        style = MaterialTheme.typography.labelSmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                },
                                shape = RoundedCornerShape(12.dp),
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = GoldContainer,
                                    selectedLabelColor = GoldLight
                                )
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            if (filteredReciters.isEmpty() && reciters.isNotEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 180.dp)
                        .padding(vertical = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.SearchOff,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(40.dp)
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = stringResource(id = R.string.no_reciters_found),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (searchQuery.isNotEmpty() || zeroRatedOnly || selectedRiwaya != null) {
                        Spacer(modifier = Modifier.height(8.dp))
                        TextButton(
                            onClick = {
                                searchQuery = ""
                                zeroRatedOnly = false
                                selectedRiwaya = null
                            }
                        ) {
                            Text(
                                text = stringResource(id = R.string.reset_filters),
                                color = TealAccent
                            )
                        }
                    }
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 420.dp)
                ) {
                    items(filteredReciters, key = { it.id }) { reciter ->
                        val isSelected = reciter.id == selectedReciterId
                        val isZeroRated = reciter.isZeroRated

                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp)
                                .clickable { onReciterSelected(reciter) },
                            colors = CardDefaults.cardColors(
                                containerColor = if (isSelected) TealContainer else MaterialTheme.colorScheme.surfaceVariant
                            ),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(16.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Person,
                                    contentDescription = "Reciter",
                                    tint = if (isSelected) TealAccent else GoldPrimary,
                                    modifier = Modifier.size(36.dp)
                                )

                                Spacer(modifier = Modifier.width(16.dp))

                                Column(
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = reciter.nom,
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f, fill = false)
                                        )

                                        if (isZeroRated) {
                                            Spacer(modifier = Modifier.width(8.dp))
                                            Surface(
                                                color = TealDark,
                                                shape = RoundedCornerShape(4.dp)
                                            ) {
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Default.DataSaverOn,
                                                        contentDescription = null,
                                                        tint = TealAccent,
                                                        modifier = Modifier.size(12.dp)
                                                    )
                                                    Text(
                                                        text = stringResource(id = R.string.badge_zero_rated),
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = TealAccent,
                                                        fontWeight = FontWeight.Bold,
                                                        fontSize = 10.sp,
                                                        maxLines = 1
                                                    )
                                                }
                                            }
                                        }
                                    }

                                    val riwayaText = reciter.riwaya?.trim()?.takeIf { it.isNotEmpty() }
                                    val descriptionText = reciter.description?.trim()?.takeIf { it.isNotEmpty() }
                                    if (riwayaText != null || descriptionText != null) {
                                        Spacer(modifier = Modifier.height(4.dp))
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            if (riwayaText != null) {
                                                Surface(
                                                    color = GoldContainer,
                                                    shape = RoundedCornerShape(4.dp)
                                                ) {
                                                    Text(
                                                        text = riwayaText,
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = GoldLight,
                                                        fontSize = 10.sp,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                                                    )
                                                }
                                            }
                                            if (descriptionText != null) {
                                                Text(
                                                    text = descriptionText,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.weight(1f, fill = false)
                                                )
                                            }
                                        }
                                    }
                                }

                                if (isSelected) {
                                    Icon(
                                        imageVector = Icons.Default.Check,
                                        contentDescription = "Selected",
                                        tint = GoldPrimary,
                                        modifier = Modifier.size(24.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
