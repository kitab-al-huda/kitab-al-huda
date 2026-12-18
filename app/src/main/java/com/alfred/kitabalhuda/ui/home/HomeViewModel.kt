package com.alfred.kitabalhuda.ui.home

import androidx.lifecycle.LiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.asLiveData
import com.alfred.kitabalhuda.database.dao.ListeningHistoryDao
import com.alfred.kitabalhuda.repository.ReciteurRepository

class HomeViewModel(
    private val repository: ReciteurRepository,
    listeningHistoryDao: ListeningHistoryDao
) : ViewModel() {

    // Convert Flow to LiveData for the UI
    val reciteurs = repository.getAllReciteurs().asLiveData()

    val recentHistory: LiveData<List<ListeningHistoryDao.HistoryItem>> =
        listeningHistoryDao.getRecentHistory(1)
}