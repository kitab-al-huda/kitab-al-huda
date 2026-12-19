package com.alfred.kitabalhuda.ui.dialogs

import android.content.Intent
import android.os.Bundle
import androidx.core.net.toUri
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import androidx.navigation.fragment.NavHostFragment
import com.alfred.kitabalhuda.R
import com.alfred.kitabalhuda.network.DialogButton
import com.alfred.kitabalhuda.network.DialogDef
import com.alfred.kitabalhuda.repository.CatalogSyncRepository
import com.alfred.kitabalhuda.repository.CatalogSyncResult
import com.alfred.kitabalhuda.repository.ReciteurRepository
import com.alfred.kitabalhuda.ui.player.PlayerViewModel
import com.alfred.kitabalhuda.ui.theme.BackgroundDark
import com.alfred.kitabalhuda.ui.theme.GoldContainer
import com.alfred.kitabalhuda.ui.theme.GoldPrimary
import com.alfred.kitabalhuda.ui.theme.KitabAlHudaTheme
import com.alfred.kitabalhuda.ui.theme.TealAccent
import com.alfred.kitabalhuda.ui.theme.TealContainer
import com.alfred.kitabalhuda.utils.DialogManager
import com.alfred.kitabalhuda.utils.ReciterPreferences
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import com.google.gson.Gson
import com.google.gson.JsonSyntaxException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.android.ext.android.inject
import org.koin.androidx.viewmodel.ext.android.activityViewModel

class RemoteDialogFragment : BottomSheetDialogFragment() {

    private val playerViewModel: PlayerViewModel by activityViewModel()
    private val reciteurRepository: ReciteurRepository by inject()
    private val catalogSyncRepository: CatalogSyncRepository by inject()

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        val json = arguments?.getString(ARG_DIALOG_JSON)
        val dialogDef = if (json != null) {
            try {
                gson.fromJson(json, DialogDef::class.java)
            } catch (e: JsonSyntaxException) {
                Log.w(TAG, "Malformed dialog JSON in arguments", e)
                null
            }
        } else {
            null
        }

        if (dialogDef == null) {
            Log.w(TAG, "Missing or invalid dialog payload; dismissing")
            dismissAllowingStateLoss()
            return View(requireContext())
        }

        val allButtons = runCatching { dialogDef.buttons.toList() }.getOrDefault(emptyList())
        if (allButtons.size > MAX_BUTTONS) {
            Log.w(TAG, "Dialog '${dialogDef.id}' has ${allButtons.size} buttons, showing only $MAX_BUTTONS")
        }
        val displayedButtons = allButtons.take(MAX_BUTTONS)

        return ComposeView(requireContext()).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                KitabAlHudaTheme {
                    RemoteDialogContent(
                        dialog = dialogDef,
                        buttons = displayedButtons,
                        onAction = { type, value ->
                            handleAction(type, value)
                        }
                    )
                }
            }
        }
    }

    override fun getTheme(): Int = R.style.Theme_KitabAlHuda_BottomSheet

    private fun handleAction(type: String, value: String?) {
        when (type) {
            "open_url" -> {
                val url = value?.trim()
                if (url != null && DialogManager.isSafeHttpsUrl(url)) {
                    try {
                        startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
                    } catch (e: Exception) {
                        Log.w(TAG, "Unable to open URL: $url", e)
                    }
                } else {
                    Log.w(TAG, "Blocked non-https URL: $value")
                }
                dismiss()
            }

            "dismiss" -> {
                dismiss()
            }

            "open_reciter" -> {
                val reciterId = DialogManager.parseReciterId(value)
                val hostActivity = activity
                if (reciterId != null && hostActivity != null) {
                    val repo = reciteurRepository
                    hostActivity.lifecycleScope.launch {
                        val reciterName = try {
                            withContext(Dispatchers.IO) {
                                repo.getReciteurById(reciterId)?.nom.orEmpty()
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Log.w(TAG, "Failed to look up reciter id=$reciterId", e)
                            ""
                        }
                        ReciterPreferences.setSelectedReciter(hostActivity, reciterId, reciterName)
                        navigateToQuranTab(hostActivity)
                    }
                } else {
                    Log.w(TAG, "Invalid open_reciter value: $value")
                }
                dismiss()
            }

            "play_surah" -> {
                val parsed = DialogManager.parsePlaySurah(value)
                val hostActivity = activity
                if (parsed != null && hostActivity != null) {
                    val (reciterId, surahNumber) = parsed
                    val playerVm = playerViewModel
                    val repo = reciteurRepository
                    hostActivity.lifecycleScope.launch {
                        val reciterName = try {
                            withContext(Dispatchers.IO) {
                                repo.getReciteurById(reciterId)?.nom.orEmpty()
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Log.w(TAG, "Failed to look up reciter id=$reciterId", e)
                            ""
                        }
                        playerVm.playSurahWithReciter(surahNumber, reciterId, reciterName)
                    }
                } else {
                    Log.w(TAG, "Invalid play_surah value: $value")
                }
                dismiss()
            }

            "share_app" -> {
                val shareText = value?.trim()?.takeIf { it.isNotEmpty() }
                    ?: getString(R.string.share_app_text)
                val sendIntent = Intent(Intent.ACTION_SEND).apply {
                    this.type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, shareText)
                }
                try {
                    startActivity(
                        Intent.createChooser(sendIntent, getString(R.string.share_app_chooser_title))
                    )
                } catch (e: Exception) {
                    Log.w(TAG, "Unable to open share chooser", e)
                }
                dismiss()
            }

            "sync_catalog" -> {
                val hostActivity = activity
                if (hostActivity != null) {
                    val appContext = hostActivity.applicationContext
                    val syncRepo = catalogSyncRepository
                    Toast.makeText(appContext, R.string.catalog_sync_started, Toast.LENGTH_SHORT).show()
                    hostActivity.lifecycleScope.launch {
                        val result = try {
                            syncRepo.syncIfNeeded(force = true)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Log.w(TAG, "Catalog sync failed from remote dialog", e)
                            CatalogSyncResult.NetworkError
                        }
                        val feedbackRes = when (result) {
                            is CatalogSyncResult.Updated -> R.string.catalog_sync_success
                            is CatalogSyncResult.Skipped -> R.string.catalog_sync_up_to_date
                            CatalogSyncResult.NetworkError -> R.string.catalog_sync_failed
                        }
                        Toast.makeText(appContext, feedbackRes, Toast.LENGTH_SHORT).show()
                    }
                }
                dismiss()
            }

            else -> {
                Log.w(TAG, "Unknown action type: $type")
                dismiss()
            }
        }
    }

    private fun navigateToQuranTab(activity: FragmentActivity) {
        if (activity.isFinishing || activity.isDestroyed) return
        try {
            val navHostFragment = activity.supportFragmentManager
                .findFragmentById(R.id.nav_host_fragment_activity_main) as? NavHostFragment
            val navController = navHostFragment?.navController
            if (navController != null) {
                if (navController.currentDestination?.id == R.id.navigation_quran) {
                    navController.popBackStack()
                }
                navController.navigate(R.id.navigation_quran)
            } else {
                activity.findViewById<BottomNavigationView>(R.id.nav_view)
                    ?.selectedItemId = R.id.navigation_quran
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to navigate to Quran tab", e)
        }
    }

    companion object {
        private const val MAX_BUTTONS = 3
        private const val ARG_DIALOG_JSON = "dialog_json"
        private const val TAG = "RemoteDialogFragment"

        private val gson = Gson()

        fun newInstance(dialog: DialogDef): RemoteDialogFragment {
            val fragment = RemoteDialogFragment()
            val args = Bundle()
            args.putString(ARG_DIALOG_JSON, gson.toJson(dialog))
            fragment.arguments = args
            return fragment
        }
    }
}

private data class DialogIconStyle(
    val icon: ImageVector,
    val containerColor: Color,
    val iconTint: Color
)

private fun resolveDialogIconStyle(iconName: String?): DialogIconStyle? {
    return when (iconName?.trim()?.lowercase()) {
        "update" -> DialogIconStyle(Icons.Default.SystemUpdate, TealContainer, TealAccent)
        "reciter" -> DialogIconStyle(Icons.Default.RecordVoiceOver, GoldContainer, GoldPrimary)
        "campaign" -> DialogIconStyle(Icons.Default.Campaign, GoldContainer, GoldPrimary)
        "share" -> DialogIconStyle(Icons.Default.Share, TealContainer, TealAccent)
        "play" -> DialogIconStyle(Icons.Default.PlayCircle, TealContainer, TealAccent)
        "sparkles" -> DialogIconStyle(Icons.Default.AutoAwesome, GoldContainer, GoldPrimary)
        else -> null
    }
}

@Composable
private fun RemoteDialogContent(
    dialog: DialogDef,
    buttons: List<DialogButton>,
    onAction: (type: String, value: String?) -> Unit
) {
    val iconStyle = resolveDialogIconStyle(dialog.icon)

    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 20.dp)
        ) {
            // Top drag handle bar
            Box(
                modifier = Modifier
                    .width(40.dp)
                    .height(4.dp)
                    .align(Alignment.CenterHorizontally),
                contentAlignment = Alignment.Center
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.outlineVariant,
                    shape = RoundedCornerShape(2.dp),
                    modifier = Modifier.fillMaxSize()
                ) {}
            }

            Spacer(modifier = Modifier.height(20.dp))

            if (iconStyle != null) {
                Surface(
                    modifier = Modifier
                        .size(56.dp)
                        .align(Alignment.CenterHorizontally),
                    shape = CircleShape,
                    color = iconStyle.containerColor,
                    border = BorderStroke(1.dp, iconStyle.iconTint.copy(alpha = 0.35f))
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = iconStyle.icon,
                            contentDescription = null,
                            tint = iconStyle.iconTint,
                            modifier = Modifier.size(28.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.height(16.dp))
            }

            Text(
                text = dialog.title,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(modifier = Modifier.height(12.dp))

            Text(
                text = dialog.message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                lineHeight = 24.sp,
                modifier = Modifier.fillMaxWidth()
            )

            if (buttons.isNotEmpty()) {
                Spacer(modifier = Modifier.height(24.dp))

                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    buttons.forEach { btnDef ->
                        RemoteDialogActionButton(
                            button = btnDef,
                            onClick = {
                                val action = runCatching { btnDef.action }.getOrNull()
                                onAction(action?.type.orEmpty(), action?.value)
                            }
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
        }
    }
}

@Composable
private fun RemoteDialogActionButton(
    button: DialogButton,
    onClick: () -> Unit
) {
    when (button.style.trim().lowercase()) {
        "outlined" -> {
            OutlinedButton(
                onClick = onClick,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp),
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, GoldPrimary),
                colors = ButtonDefaults.outlinedButtonColors(
                    contentColor = GoldPrimary
                )
            ) {
                Text(
                    text = button.text,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }

        "text" -> {
            TextButton(
                onClick = onClick,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 44.dp),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.textButtonColors(
                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                )
            ) {
                Text(
                    text = button.text,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }

        else -> {
            Button(
                onClick = onClick,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = TealAccent,
                    contentColor = BackgroundDark
                )
            ) {
                Text(
                    text = button.text,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}
