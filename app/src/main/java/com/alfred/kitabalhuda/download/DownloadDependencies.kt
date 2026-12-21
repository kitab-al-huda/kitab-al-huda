package com.alfred.kitabalhuda.download

import android.app.ForegroundServiceStartNotAllowedException
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import com.alfred.kitabalhuda.service.AudioDownloadService

interface DownloadNetworkChecker {
    fun isConnected(): Boolean
    fun isWifiConnected(): Boolean
}

class AndroidDownloadNetworkChecker(
    private val context: Context
) : DownloadNetworkChecker {

    private fun activeCapabilities(): NetworkCapabilities? {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return null
        val network = cm.activeNetwork ?: return null
        return cm.getNetworkCapabilities(network)
    }

    /**
     * Checks NET_CAPABILITY_INTERNET only (never NET_CAPABILITY_VALIDATED) so zero-rated
     * social-only mobile SIM plans without general web validation still work.
     */
    override fun isConnected(): Boolean {
        val caps = activeCapabilities() ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    override fun isWifiConnected(): Boolean {
        val caps = activeCapabilities() ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
    }
}

interface DownloadServiceController {
    fun startService()
    fun stopService()
}

class AndroidDownloadServiceController(
    private val context: Context
) : DownloadServiceController {

    companion object {
        private const val TAG = "DownloadServiceCtrl"
    }

    override fun startService() {
        val intent = Intent(context, AudioDownloadService::class.java)
        try {
            ContextCompat.startForegroundService(context, intent)
        } catch (e: Exception) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                e is ForegroundServiceStartNotAllowedException
            ) {
                Log.w(TAG, "Foreground service start not allowed while in background", e)
            } else if (e is SecurityException || e is IllegalStateException) {
                Log.w(TAG, "Unable to start AudioDownloadService", e)
            } else {
                throw e
            }
        }
    }

    override fun stopService() {
        runCatching {
            context.stopService(Intent(context, AudioDownloadService::class.java))
        }.onFailure { e ->
            Log.w(TAG, "Failed to stop AudioDownloadService", e)
        }
    }
}
