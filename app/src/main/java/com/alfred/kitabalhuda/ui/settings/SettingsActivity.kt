package com.alfred.kitabalhuda.ui.settings

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import com.alfred.kitabalhuda.R
import com.alfred.kitabalhuda.download.AudioDownloadManager
import com.alfred.kitabalhuda.repository.CatalogSyncRepository
import com.alfred.kitabalhuda.repository.CatalogSyncResult
import com.alfred.kitabalhuda.ui.theme.KitabAlHudaTheme
import kotlinx.coroutines.launch
import org.koin.android.ext.android.inject

class SettingsActivity : ComponentActivity() {

    private val catalogSyncRepository: CatalogSyncRepository by inject()
    private val audioDownloadManager: AudioDownloadManager by inject()
    private var isSyncingCatalog by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            KitabAlHudaTheme {
                val totalDownloadedBytes by audioDownloadManager.totalDownloadedBytes.collectAsState(initial = 0L)

                SettingsScreen(
                    onBackClick = { finish() },
                    onNavigateToAbout = {
                        startActivity(Intent(this, AboutActivity::class.java))
                    },
                    onNavigateToPrivacy = {
                        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://kitab-al-huda.github.io/privacy.html"))
                        startActivity(intent)
                    },
                    isSyncingCatalog = isSyncingCatalog,
                    onSyncCatalogClick = {
                        if (!isSyncingCatalog) {
                            isSyncingCatalog = true
                            val appContext = applicationContext
                            lifecycleScope.launch {
                                val messageRes = try {
                                    when (catalogSyncRepository.syncIfNeeded(force = true)) {
                                        is CatalogSyncResult.Updated -> R.string.catalog_sync_success
                                        is CatalogSyncResult.Skipped -> R.string.catalog_sync_up_to_date
                                        is CatalogSyncResult.NetworkError -> R.string.catalog_sync_failed
                                    }
                                } finally {
                                    isSyncingCatalog = false
                                }
                                Toast.makeText(appContext, messageRes, Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                    totalDownloadedBytes = totalDownloadedBytes,
                    onClearDownloadsClick = {
                        val appContext = applicationContext
                        lifecycleScope.launch {
                            audioDownloadManager.deleteAllDownloads()
                            Toast.makeText(appContext, R.string.download_deleted_toast, Toast.LENGTH_SHORT).show()
                        }
                    }
                )
            }
        }
    }
}
