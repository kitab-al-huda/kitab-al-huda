package com.alfred.kitabalhuda.di

import com.alfred.kitabalhuda.BuildConfig
import com.alfred.kitabalhuda.database.AppDatabase
import com.alfred.kitabalhuda.download.AndroidDownloadNetworkChecker
import com.alfred.kitabalhuda.download.AndroidDownloadServiceController
import com.alfred.kitabalhuda.download.AudioDownloadManager
import com.alfred.kitabalhuda.download.DownloadNetworkChecker
import com.alfred.kitabalhuda.download.DownloadServiceController
import com.alfred.kitabalhuda.network.FacebookApiService
import com.alfred.kitabalhuda.repository.AudioRepository
import com.alfred.kitabalhuda.repository.CatalogHttpFetcher
import com.alfred.kitabalhuda.repository.CatalogSyncRepository
import com.alfred.kitabalhuda.repository.CatalogSyncStore
import com.alfred.kitabalhuda.repository.MessengerRepository
import com.alfred.kitabalhuda.repository.OkHttpCatalogFetcher
import com.alfred.kitabalhuda.repository.PlaylistRepository
import com.alfred.kitabalhuda.repository.ReciteurRepository
import com.alfred.kitabalhuda.repository.SharedPreferencesCatalogSyncStore
import com.alfred.kitabalhuda.repository.SourateRepository
import com.alfred.kitabalhuda.ui.home.HomeViewModel
import com.alfred.kitabalhuda.ui.library.DownloadsViewModel
import com.alfred.kitabalhuda.ui.library.HistoryViewModel
import com.alfred.kitabalhuda.ui.library.LibraryViewModel
import com.alfred.kitabalhuda.ui.library.PlaylistDetailViewModel
import com.alfred.kitabalhuda.ui.player.PlayerViewModel
import com.alfred.kitabalhuda.ui.quran.SourateViewModel
import com.alfred.kitabalhuda.utils.CryptoUtils
import com.alfred.kitabalhuda.utils.DialogManager
import com.alfred.kitabalhuda.utils.PreferenceManager
import okhttp3.OkHttpClient
import java.io.File
import org.koin.android.ext.koin.androidApplication
import org.koin.android.ext.koin.androidContext
import org.koin.core.module.dsl.singleOf
import org.koin.core.module.dsl.viewModel
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.util.concurrent.TimeUnit

private const val NETWORK_TIMEOUT_SECONDS = 10L

val appModule = module {
    // Database & DAOs
    single { AppDatabase.getDatabase(androidContext()) }
    single { get<AppDatabase>().reciteurDao() }
    single { get<AppDatabase>().sourateDao() }
    single { get<AppDatabase>().audioDao() }
    single { get<AppDatabase>().hadithDao() }
    single { get<AppDatabase>().playlistDao() }
    single { get<AppDatabase>().listeningHistoryDao() }

    // Network (AES-256-CBC decrypted credentials via CryptoUtils)
    single {
        OkHttpClient.Builder()
            .connectTimeout(NETWORK_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .readTimeout(NETWORK_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .build()
    }
    single {
        val baseUrl = CryptoUtils.decrypt(BuildConfig.API_ENDPOINT_BASE, androidContext())
        Retrofit.Builder()
            .baseUrl(baseUrl)
            .client(get())
            .addConverterFactory(GsonConverterFactory.create())
            .build()
    }
    single<FacebookApiService> {
        get<Retrofit>().create(FacebookApiService::class.java)
    }

    // Repositories
    single {
        val appContext = androidContext()
        val accessToken = CryptoUtils.decrypt(BuildConfig.API_AUTH_SIGNATURE, appContext)
        MessengerRepository(
            apiService = get(),
            accessTokenProvider = { accessToken }
        )
    }
    singleOf(::SourateRepository)
    singleOf(::ReciteurRepository)
    singleOf(::AudioRepository)
    singleOf(::PlaylistRepository)
    single<CatalogSyncStore> { SharedPreferencesCatalogSyncStore(androidContext()) }
    single<CatalogHttpFetcher> { OkHttpCatalogFetcher(get()) }
    single {
        CatalogSyncRepository(
            reciteurDao = get(),
            audioDao = get(),
            syncStore = get(),
            fetcher = get()
        )
    }

    // Managers
    single { DialogManager(httpClient = get()) }
    single<DownloadNetworkChecker> { AndroidDownloadNetworkChecker(androidContext()) }
    single<DownloadServiceController> { AndroidDownloadServiceController(androidContext()) }
    single {
        val appContext = androidContext()
        AudioDownloadManager(
            downloadsRootDir = File(appContext.filesDir, "downloads"),
            audioDao = get(),
            sourateDao = get(),
            reciteurDao = get(),
            playlistDao = get(),
            messengerRepository = get(),
            baseOkHttpClient = get(),
            networkChecker = get(),
            serviceController = get(),
            wifiOnlyProvider = { PreferenceManager.isDownloadWifiOnlyEnabled(appContext) }
        )
    }

    // ViewModels
    viewModelOf(::HomeViewModel)
    viewModelOf(::SourateViewModel)
    viewModelOf(::LibraryViewModel)
    viewModelOf(::PlaylistDetailViewModel)
    viewModelOf(::HistoryViewModel)
    viewModelOf(::DownloadsViewModel)
    viewModel {
        PlayerViewModel(
            application = androidApplication(),
            audioDao = get(),
            sourateDao = get(),
            historyDao = get()
        )
    }
}
