package com.alfred.kitabalhuda.download

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.annotation.StringRes
import androidx.core.content.ContextCompat
import com.alfred.kitabalhuda.R

@StringRes
fun DownloadErrorType.toMessageRes(): Int? = when (this) {
    DownloadErrorType.NO_INTERNET -> R.string.download_error_no_internet
    DownloadErrorType.WIFI_ONLY_BLOCKED -> R.string.download_error_wifi_only
    DownloadErrorType.AUTH_EXPIRED -> R.string.download_error_auth_expired
    DownloadErrorType.NOT_FOUND -> R.string.download_error_not_found
    DownloadErrorType.STORAGE_FULL -> R.string.download_error_storage_full
    DownloadErrorType.SERVER_ERROR -> R.string.download_error_server
    DownloadErrorType.CANCELLED -> null
}

object DownloadNotificationPermissionHelper {
    private const val PREFS_NAME = "kitab_download_ui"
    private const val KEY_NOTIF_PROMPTED = "notif_permission_prompted"

    fun shouldRequestPermission(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return false
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) return false
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return !prefs.getBoolean(KEY_NOTIF_PROMPTED, false)
    }

    fun markPrompted(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_NOTIF_PROMPTED, true)
            .apply()
    }
}
