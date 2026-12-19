package com.alfred.kitabalhuda.utils

import android.content.Context
import android.util.Log
import androidx.core.content.edit
import androidx.core.content.pm.PackageInfoCompat
import androidx.fragment.app.FragmentActivity
import com.alfred.kitabalhuda.network.DialogConfig
import com.alfred.kitabalhuda.network.DialogDef
import com.alfred.kitabalhuda.ui.dialogs.RemoteDialogFragment
import com.google.gson.Gson
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URI
import java.time.LocalDate
import java.time.format.DateTimeParseException

class DialogManager(
    private val httpClient: OkHttpClient,
    private val dialogsUrl: String = DEFAULT_DIALOGS_URL,
    private val clock: () -> LocalDate = { LocalDate.now() }
) {

    private val gson = Gson()

    suspend fun showIfNeeded(activity: FragmentActivity) {
        showIfNeededInternal(
            fetchJson = { fetchDialogsJson() },
            appVersionCode = getAppVersionCode(activity),
            wasShown = { dialogId -> wasShown(activity, dialogId) },
            markAsShown = { dialogId -> markAsShown(activity, dialogId) },
            showOnMain = { dialog ->
                withContext(Dispatchers.Main) {
                    val tag = dialogTag(dialog.id)
                    if (!canShowDialog(activity, tag)) {
                        return@withContext false
                    }
                    showDialog(activity, dialog, tag)
                    true
                }
            }
        )
    }

    internal suspend fun showIfNeededInternal(
        fetchJson: suspend () -> String?,
        appVersionCode: Long,
        wasShown: (String) -> Boolean,
        markAsShown: (String) -> Unit,
        showOnMain: suspend (DialogDef) -> Boolean
    ): Boolean {
        return try {
            val json = fetchJson() ?: return false
            val config = gson.fromJson(json, DialogConfig::class.java) ?: return false
            val dialogs = runCatching { config.dialogs.toList() }.getOrNull() ?: return false

            for (dialog in dialogs) {
                val id = runCatching { dialog.id }.getOrNull().orEmpty()
                if (id.isBlank()) continue

                if (shouldShow(dialog, appVersionCode, wasShown(id))) {
                    val shown = showOnMain(dialog)
                    if (shown && dialog.conditions?.showOnce == true) {
                        markAsShown(id)
                    }
                    return shown
                }
            }
            false
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            safeLogWarn("Failed to fetch or show dialogs", e)
            false
        }
    }

    internal suspend fun fetchDialogsJson(): String? = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(dialogsUrl).build()
        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                safeLogWarn("Failed to fetch dialogs: HTTP ${response.code()}")
                return@withContext null
            }
            response.body()?.string()
        }
    }

    fun shouldShow(
        dialog: DialogDef,
        appVersionCode: Long,
        wasAlreadyShown: Boolean,
        today: LocalDate = clock()
    ): Boolean {
        val conditions = dialog.conditions ?: return true

        if (conditions.showOnce && wasAlreadyShown) return false
        if (conditions.minVersionCode != null && appVersionCode < conditions.minVersionCode) return false
        if (conditions.maxVersionCode != null && appVersionCode > conditions.maxVersionCode) return false

        if (conditions.startDate != null) {
            val start = try {
                LocalDate.parse(conditions.startDate.trim())
            } catch (_: DateTimeParseException) {
                null
            }
            if (start == null || today.isBefore(start)) return false
        }
        if (conditions.endDate != null) {
            val end = try {
                LocalDate.parse(conditions.endDate.trim())
            } catch (_: DateTimeParseException) {
                null
            }
            if (end == null || today.isAfter(end)) return false
        }

        return true
    }

    private fun canShowDialog(activity: FragmentActivity, tag: String): Boolean {
        return !activity.isFinishing &&
            !activity.isDestroyed &&
            !activity.supportFragmentManager.isStateSaved &&
            activity.supportFragmentManager.findFragmentByTag(tag) == null
    }

    private fun showDialog(activity: FragmentActivity, dialog: DialogDef, tag: String) {
        val fragment = RemoteDialogFragment.newInstance(dialog)
        fragment.show(activity.supportFragmentManager, tag)
    }

    private fun getAppVersionCode(context: Context): Long {
        return try {
            val info = context.packageManager.getPackageInfo(context.packageName, 0)
            PackageInfoCompat.getLongVersionCode(info)
        } catch (_: Exception) {
            0L
        }
    }

    private fun wasShown(context: Context, dialogId: String): Boolean {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean("shown_$dialogId", false)
    }

    private fun markAsShown(context: Context, dialogId: String) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit {
            putBoolean("shown_$dialogId", true)
        }
    }

    private fun safeLogWarn(message: String, throwable: Throwable? = null) {
        try {
            if (throwable != null) {
                Log.w(TAG, message, throwable)
            } else {
                Log.w(TAG, message)
            }
        } catch (_: RuntimeException) {
            // Unmocked android.util.Log in plain JVM unit tests
        }
    }

    companion object {
        private const val TAG = "DialogManager"
        private const val PREFS_NAME = "dialog_tracker"
        const val DEFAULT_DIALOGS_URL = "https://kitab-al-huda.github.io/data/dialogs.json"
        private const val MIN_SURAH = 1
        private const val MAX_SURAH = 114

        fun dialogTag(dialogId: String): String = "remote_dialog_$dialogId"

        fun parseReciterId(value: String?): Int? {
            val id = value?.trim()?.toIntOrNull() ?: return null
            return id.takeIf { it > 0 }
        }

        fun parsePlaySurah(value: String?): Pair<Int, Int>? {
            if (value.isNullOrBlank()) return null
            val parts = value.trim().split(":")
            if (parts.size != 2) return null
            val reciterId = parts[0].trim().toIntOrNull() ?: return null
            val surahNumber = parts[1].trim().toIntOrNull() ?: return null
            if (reciterId <= 0 || surahNumber !in MIN_SURAH..MAX_SURAH) return null
            return reciterId to surahNumber
        }

        fun isSafeHttpsUrl(value: String?): Boolean {
            if (value.isNullOrBlank()) return false
            val trimmed = value.trim()
            if (trimmed.any { it.isWhitespace() }) return false
            return try {
                val uri = URI(trimmed)
                uri.scheme?.equals("https", ignoreCase = true) == true &&
                    !uri.host.isNullOrBlank()
            } catch (_: Exception) {
                false
            }
        }
    }
}
