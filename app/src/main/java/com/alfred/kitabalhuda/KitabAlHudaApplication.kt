package com.alfred.kitabalhuda

import android.app.Application
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import com.alfred.kitabalhuda.database.AppDatabase
import com.alfred.kitabalhuda.di.appModule
import com.alfred.kitabalhuda.download.AudioDownloadManager
import com.alfred.kitabalhuda.repository.CatalogSyncRepository
import com.alfred.kitabalhuda.utils.CsvHelper
import com.alfred.kitabalhuda.utils.DigitHelper
import com.alfred.kitabalhuda.utils.PreferenceManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.koin.android.ext.android.inject
import org.koin.android.ext.koin.androidContext
import org.koin.core.context.startKoin
import java.util.Locale

class KitabAlHudaApplication : Application() {

    private val database: AppDatabase by inject()
    private val audioDownloadManager: AudioDownloadManager by inject()
    private val catalogSyncRepository: CatalogSyncRepository by inject()
    private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()

        startKoin {
            androidContext(this@KitabAlHudaApplication)
            modules(appModule)
        }

        // Init digit style preference
        DigitHelper.useArabicIndic = PreferenceManager.isArabicIndicEnabled(this)

        // Force Arabic Locale
        val locale = Locale("ar")
        val localeList = LocaleListCompat.create(locale)
        AppCompatDelegate.setApplicationLocales(localeList)

        // Populate Database with CSV if empty, reconcile offline downloads, then run non-blocking OTA catalog sync
        applicationScope.launch {
            CsvHelper.populateDatabase(this@KitabAlHudaApplication, database)
            audioDownloadManager.reconcileDownloads()
            catalogSyncRepository.syncIfNeeded()
        }
    }
}
