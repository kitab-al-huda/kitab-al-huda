package com.alfred.kitabalhuda

import android.app.Application
import android.content.Context
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import com.alfred.kitabalhuda.database.AppDatabase
import com.alfred.kitabalhuda.di.ViewModelFactory
import com.alfred.kitabalhuda.utils.PreferenceManager
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import com.alfred.kitabalhuda.utils.CsvHelper
import com.alfred.kitabalhuda.utils.DigitHelper

class KitabAlHudaApplication : Application() {

    // internal lateinit var viewModelFactory: ViewModelFactory
    
    // Base de données
    val database by lazy {
        AppDatabase.getDatabase(this)
    }

    override fun onCreate() {
        super.onCreate()
        
        // Init digit style preference
        DigitHelper.useArabicIndic = PreferenceManager.isArabicIndicEnabled(this)

        // Force Arabic Locale
        val locale = Locale("ar")
        val localeList = LocaleListCompat.create(locale)
        AppCompatDelegate.setApplicationLocales(localeList)

        // Populate Database with CSV if empty
        CoroutineScope(Dispatchers.IO).launch {
             CsvHelper.populateDatabase(this@KitabAlHudaApplication, database)
        }
    }
}