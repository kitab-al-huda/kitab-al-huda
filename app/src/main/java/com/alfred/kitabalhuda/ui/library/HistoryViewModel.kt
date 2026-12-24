package com.alfred.kitabalhuda.ui.library

import androidx.lifecycle.LiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.map
import com.alfred.kitabalhuda.database.dao.ListeningHistoryDao

class HistoryViewModel(
    historyDao: ListeningHistoryDao
) : ViewModel() {

    val recentHistory: LiveData<List<ListeningHistoryDao.HistoryItem>> =
        historyDao.getRecentHistory(100).map { items ->
            // Deduplicate consecutive/repeated (surah, reciter) entries while keeping newest first
            items.distinctBy { it.sourate.numero to it.reciteur.id }.take(50)
        }
}
