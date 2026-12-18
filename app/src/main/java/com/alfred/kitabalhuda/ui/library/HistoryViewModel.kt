package com.alfred.kitabalhuda.ui.library

import androidx.lifecycle.LiveData
import androidx.lifecycle.ViewModel
import com.alfred.kitabalhuda.database.dao.ListeningHistoryDao

class HistoryViewModel(
    historyDao: ListeningHistoryDao
) : ViewModel() {

    val recentHistory: LiveData<List<ListeningHistoryDao.HistoryItem>> = historyDao.getRecentHistory(50)
}
