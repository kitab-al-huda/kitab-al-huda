package com.alfred.kitabalhuda.utils

import android.content.Context
import android.util.Log
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import java.io.InputStreamReader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class Hadith(
    val Book: String,
    val Chapter_Number: Int,
    val Chapter_Title_Arabic: String,
    val Chapter_Title_English: String,
    val Arabic_Text: String,
    val English_Text: String,
    val Grade: String,
    val Reference: String
)

object HadithManager {

    private val DIACRITICS_REGEX = Regex("[\\u0610-\\u061A\\u064B-\\u065F\\u0670\\u06D6-\\u06ED]")

    // Markers typical of isnad-only cross-reference entries in Sahih Muslim
    private val ISNAD_ONLY_MARKERS = listOf(
        "بهذا الإسناد",
        "بهذا الاسناد",
        "بإسناده",
        "باسناده",
        "نحوه",
        "مثله",
        "بمثله",
        "مثل ذلك"
    )

    internal fun isCompleteHadith(text: String): Boolean {
        val trimmed = text.trim()
        if (trimmed.length < 80) return false
        val normalized = DIACRITICS_REGEX.replace(trimmed, "")
        return ISNAD_ONLY_MARKERS.none { normalized.contains(it) }
    }

    suspend fun getRandomHadith(context: Context): Hadith? = withContext(Dispatchers.IO) {
        try {
            context.assets.open("json/sahih_muslim.json").use { inputStream ->
                InputStreamReader(inputStream).use { reader ->
                    val type = object : TypeToken<List<Hadith>>() {}.type
                    val hadiths: List<Hadith> = Gson().fromJson(reader, type)
                    if (hadiths.isEmpty()) return@withContext null
                    val completeHadiths = hadiths.filter { isCompleteHadith(it.Arabic_Text) }
                    (if (completeHadiths.isNotEmpty()) completeHadiths else hadiths).random()
                }
            }
        } catch (e: Exception) {
            Log.e("HadithManager", "Failed to load hadith", e)
            null
        }
    }
}

