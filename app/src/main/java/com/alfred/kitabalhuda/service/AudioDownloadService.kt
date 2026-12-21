package com.alfred.kitabalhuda.service

import android.app.ForegroundServiceStartNotAllowedException
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.alfred.kitabalhuda.MainActivity
import com.alfred.kitabalhuda.R
import com.alfred.kitabalhuda.download.ActiveDownloadsSummary
import com.alfred.kitabalhuda.download.AudioDownloadManager
import com.alfred.kitabalhuda.utils.formatPercentArabic
import com.alfred.kitabalhuda.utils.toArabicIndic
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.koin.android.ext.android.inject

class AudioDownloadService : Service() {

    private val audioDownloadManager: AudioDownloadManager by inject()
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var collectorJob: Job? = null
    private var lastNotificationUpdateMs: Long = 0L
    private var lastSurahName: String = ""
    private var lastQueuedCount: Int = -1
    private var lastCompletedInBatch: Int = -1
    private var latestStartId: Int = 0

    companion object {
        private const val TAG = "AudioDownloadService"
        const val NOTIFICATION_ID = 2001
        const val CHANNEL_ID = "audio_downloads"
        const val ACTION_CANCEL_ALL = "com.alfred.kitabalhuda.action.CANCEL_ALL_DOWNLOADS"
        private const val UPDATE_THROTTLE_MS = 600L
        private const val TIMEOUT_CANCEL_WAIT_MS = 1_500L
    }

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        latestStartId = startId
        val currentSummary = audioDownloadManager.activeSummary.value
        val startedForeground = startForegroundSafely(buildNotification(currentSummary))

        if (intent?.action == ACTION_CANCEL_ALL) {
            serviceScope.launch {
                audioDownloadManager.cancelAll(preservePartFiles = false)
                ServiceCompat.stopForeground(this@AudioDownloadService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                stopSelf(latestStartId)
            }
            return START_NOT_STICKY
        }

        if (!currentSummary.isActive) {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf(startId)
            return START_NOT_STICKY
        }

        if (!startedForeground) {
            stopSelf(startId)
            return START_NOT_STICKY
        }

        observeSummary()
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        Log.w(TAG, "Data sync foreground service timed out (startId=$startId, fgsType=$fgsType); preserving .part files")
        serviceScope.launch {
            try {
                withTimeoutOrNull(TIMEOUT_CANCEL_WAIT_MS) {
                    audioDownloadManager.cancelAll(preservePartFiles = true)
                }
            } finally {
                ServiceCompat.stopForeground(this@AudioDownloadService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                stopSelf(startId)
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        collectorJob?.cancel()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun observeSummary() {
        if (collectorJob?.isActive == true) return
        collectorJob = serviceScope.launch {
            audioDownloadManager.activeSummary.collectLatest { summary ->
                if (!summary.isActive) {
                    ServiceCompat.stopForeground(
                        this@AudioDownloadService,
                        ServiceCompat.STOP_FOREGROUND_REMOVE
                    )
                    stopSelf(latestStartId)
                    return@collectLatest
                }

                val now = SystemClock.elapsedRealtime()
                val stateChanged = summary.currentSurahName != lastSurahName ||
                    summary.queuedCount != lastQueuedCount ||
                    summary.completedInBatch != lastCompletedInBatch

                if (stateChanged || now - lastNotificationUpdateMs >= UPDATE_THROTTLE_MS) {
                    lastNotificationUpdateMs = now
                    lastSurahName = summary.currentSurahName
                    lastQueuedCount = summary.queuedCount
                    lastCompletedInBatch = summary.completedInBatch
                    val nm = getSystemService(NOTIFICATION_SERVICE) as? NotificationManager
                    nm?.notify(NOTIFICATION_ID, buildNotification(summary))
                }
            }
        }
    }

    private fun startForegroundSafely(notification: Notification): Boolean {
        return try {
            val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            } else {
                0
            }
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, fgsType)
            true
        } catch (e: Exception) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                e is ForegroundServiceStartNotAllowedException
            ) {
                Log.w(TAG, "Foreground service start not allowed", e)
            } else if (e is SecurityException || e is IllegalStateException) {
                Log.w(TAG, "Unable to enter foreground for AudioDownloadService", e)
            } else {
                throw e
            }
            false
        }
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NOTIFICATION_SERVICE) as? NotificationManager ?: return
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.download_notification_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.download_notification_channel_desc)
                setShowBadge(false)
            }
            manager.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(summary: ActiveDownloadsSummary): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPendingIntent = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val cancelIntent = Intent(this, AudioDownloadService::class.java).apply {
            action = ACTION_CANCEL_ALL
        }
        val cancelPendingIntent = PendingIntent.getService(
            this,
            1,
            cancelIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val title = if (summary.currentSurahName.isNotBlank()) {
            getString(R.string.download_notification_title, summary.currentSurahName)
        } else {
            getString(R.string.download_notification_preparing)
        }

        val percentInt = (summary.currentProgress * 100f).toInt().coerceIn(0, 100)
        val contentText = if (summary.queuedCount > 0) {
            getString(
                R.string.download_notification_queue,
                percentInt.formatPercentArabic(),
                summary.queuedCount.toArabicIndic()
            )
        } else {
            percentInt.formatPercentArabic()
        }

        val indeterminate = !summary.isActive || summary.currentProgress <= 0f
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setContentText(contentText)
            .setContentIntent(contentPendingIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setProgress(100, percentInt, indeterminate)
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                getString(R.string.download_cancel_all),
                cancelPendingIntent
            )
            .build()
    }
}
