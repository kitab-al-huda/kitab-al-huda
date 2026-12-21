package com.alfred.kitabalhuda.utils

import android.content.Context
import android.util.Log
import com.alfred.kitabalhuda.database.AppDatabase
import com.alfred.kitabalhuda.database.dao.AudioDao
import com.alfred.kitabalhuda.database.dao.ReciteurDao
import com.alfred.kitabalhuda.database.entity.AudioEntity
import com.alfred.kitabalhuda.database.entity.ReciteurEntity
import com.alfred.kitabalhuda.database.entity.SourateEntity
import com.alfred.kitabalhuda.repository.CatalogUrlBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader

object CsvHelper {

    private data class BundledReciter(
        val entity: ReciteurEntity,
        val availableSurahs: String?
    )

    suspend fun populateDatabase(context: Context, database: AppDatabase) {
        withContext(Dispatchers.IO) {
            try {
                val bundledReciters = loadReciteurs(context)

                // If already populated, non-destructively sync any newer bundled zero-rated reciters
                // (e.g., after an offline APK update adding a new zero-rated reciter or newer manifest)
                if (database.sourateDao().getAllSouratesDirect().isNotEmpty()) {
                    syncBundledZeroRatedReciters(
                        reciteurDao = database.reciteurDao(),
                        audioDao = database.audioDao(),
                        bundledReciters = bundledReciters.map { it.entity },
                        loadZeroRatedAudios = { loadAllBundledZeroRatedAudios(context) }
                    )
                    return@withContext
                }

                // Load Reciteurs (bundled offline metadata)
                database.reciteurDao().insertAll(bundledReciters.map { it.entity })

                // Load Sourates (114 surahs)
                val sourates = loadSourates(context)
                database.sourateDao().insertAll(sourates)

                // Generate Classic Audios locally from serverUrl + availableSurahs
                val classicAudios = generateClassicAudios(bundledReciters)
                if (classicAudios.isNotEmpty()) {
                    database.audioDao().insertAll(classicAudios)
                }

                // Load all bundled Zero-Rated Audios (Messenger BDD — 100% offline first launch)
                val zeroRatedAudios = loadAllBundledZeroRatedAudios(context)
                if (zeroRatedAudios.isNotEmpty()) {
                    database.audioDao().insertAll(zeroRatedAudios)
                }

            } catch (e: Exception) {
                Log.e("CsvHelper", "Failed to populate database", e)
            }
        }
    }

    private fun loadAllBundledZeroRatedAudios(context: Context): List<AudioEntity> {
        val zeroRatedFiles = context.assets.list("csv/zero_rated")
            ?.filter { it.endsWith(".csv") }
            ?.sorted()
            ?.takeIf { it.isNotEmpty() }
            ?: listOf("audios_afasy.csv", "audios_maher.csv", "audios_minshawi.csv")
        val allAudios = mutableListOf<AudioEntity>()
        for (fileName in zeroRatedFiles) {
            allAudios.addAll(loadZeroRatedAudios(context, "csv/zero_rated/$fileName"))
        }
        return allAudios
    }

    /**
     * Non-destructively upgrades bundled zero-rated reciters on existing installations
     * (e.g., offline APK update) when a reciter is missing, newly promoted to zero-rated,
     * or has a newer bundled manifestVersion. Never downgrades a newer OTA manifest and
     * updates audio rows in-place to preserve playlist/history foreign keys.
     */
    internal suspend fun syncBundledZeroRatedReciters(
        reciteurDao: ReciteurDao,
        audioDao: AudioDao,
        bundledReciters: List<ReciteurEntity>,
        loadZeroRatedAudios: () -> List<AudioEntity>
    ): Int {
        val zeroRatedToUpgrade = bundledReciters.filter { bundled ->
            if (!bundled.isZeroRated) return@filter false
            val existing = reciteurDao.getReciteurById(bundled.id)
            existing == null || !existing.isZeroRated || existing.manifestVersion < bundled.manifestVersion
        }
        if (zeroRatedToUpgrade.isEmpty()) return 0

        val audiosByReciter = loadZeroRatedAudios().groupBy { it.reciteurId }
        var upgradedCount = 0

        for (bundled in zeroRatedToUpgrade) {
            val tracks = audiosByReciter[bundled.id].orEmpty()
            if (tracks.isEmpty()) continue

            reciteurDao.upsert(bundled)

            val maxPartBySurah = mutableMapOf<Int, Int>()
            for (track in tracks) {
                val existingAudio = audioDao.getAudioByKey(
                    reciteurId = track.reciteurId,
                    sourateNumero = track.sourateNumero,
                    partNumber = track.partNumber
                )
                if (existingAudio != null) {
                    val sourceChanged = existingAudio.urlWeb != track.urlWeb ||
                        existingAudio.fbMessageId != track.fbMessageId
                    if (sourceChanged && existingAudio.pathLocal != null) {
                        deleteLocalFileQuietly(existingAudio.pathLocal)
                        audioDao.updateLocalPath(existingAudio.id, null)
                    }
                    audioDao.updateAudioByKey(
                        reciteurId = track.reciteurId,
                        sourateNumero = track.sourateNumero,
                        partNumber = track.partNumber,
                        urlWeb = track.urlWeb,
                        fbMessageId = track.fbMessageId,
                        duree = track.duree
                    )
                } else {
                    audioDao.insertAudio(track)
                }
                val currentMax = maxPartBySurah[track.sourateNumero] ?: 0
                if (track.partNumber > currentMax) {
                    maxPartBySurah[track.sourateNumero] = track.partNumber
                }
            }
            for ((surahNo, maxPart) in maxPartBySurah) {
                val staleParts = audioDao.getStalePartsForSurah(bundled.id, surahNo, maxPart)
                for (stale in staleParts) {
                    deleteLocalFileQuietly(stale.pathLocal)
                }
                audioDao.deleteStalePartsForSurah(bundled.id, surahNo, maxPart)
            }
            upgradedCount++
        }
        return upgradedCount
    }

    private fun deleteLocalFileQuietly(pathLocal: String?) {
        if (pathLocal.isNullOrBlank()) return
        runCatching {
            val file = File(pathLocal)
            if (file.exists()) {
                file.delete()
            }
        }
    }

    private fun loadReciteurs(context: Context): List<BundledReciter> {
        val list = mutableListOf<BundledReciter>()
        context.assets.open("csv/reciteurs.csv").use { inputStream ->
            BufferedReader(InputStreamReader(inputStream)).use { reader ->
                reader.readLine() // Skip header
                var line = reader.readLine()
                while (line != null) {
                    val tokens = line.split(",")
                    if (tokens.size >= 3) {
                        try {
                            val id = tokens[0].trim().toInt()
                            val nom = tokens[1].trim()
                            val imageUrl = tokens[2].trim()
                            val description = tokens.getOrNull(3)?.trim()?.takeIf { it.isNotEmpty() }
                            val isZeroRated = tokens.getOrNull(4)?.trim()
                                ?.takeIf { it.isNotEmpty() }
                                ?.equals("true", ignoreCase = true)
                                ?: (id == 1 || id == 6)
                            val riwaya = tokens.getOrNull(5)?.trim()?.takeIf { it.isNotEmpty() }
                            val serverUrl = tokens.getOrNull(6)?.trim()?.takeIf { it.isNotEmpty() }
                            val availableSurahs = tokens.getOrNull(7)?.trim()?.takeIf { it.isNotEmpty() }
                            val manifestVersion = tokens.getOrNull(8)?.trim()?.toIntOrNull()
                                ?: if (isZeroRated) 1 else 0

                            list.add(
                                BundledReciter(
                                    entity = ReciteurEntity(
                                        id = id,
                                        nom = nom,
                                        imageUrl = imageUrl,
                                        description = description,
                                        isZeroRated = isZeroRated,
                                        riwaya = riwaya,
                                        serverUrl = serverUrl,
                                        manifestVersion = manifestVersion
                                    ),
                                    availableSurahs = availableSurahs
                                )
                            )
                        } catch (_: Exception) {
                            // Ignore malformed line
                        }
                    }
                    line = reader.readLine()
                }
            }
        }
        return list
    }

    private fun generateClassicAudios(bundledReciters: List<BundledReciter>): List<AudioEntity> {
        val list = mutableListOf<AudioEntity>()
        for (bundled in bundledReciters) {
            val reciter = bundled.entity
            val serverUrl = reciter.serverUrl
            if (reciter.isZeroRated || !CatalogUrlBuilder.isValidHttpUrl(serverUrl)) {
                continue
            }
            val surahNumbers = CatalogUrlBuilder.parseAvailableSurahs(bundled.availableSurahs ?: "1-114")
            for (surahNumero in surahNumbers) {
                list.add(
                    AudioEntity(
                        reciteurId = reciter.id,
                        sourateNumero = surahNumero,
                        duree = 0L,
                        urlWeb = CatalogUrlBuilder.buildSurahUrl(serverUrl!!, surahNumero),
                        pathLocal = null,
                        fbMessageId = null,
                        partNumber = 1
                    )
                )
            }
        }
        return list
    }

    private fun loadSourates(context: Context): List<SourateEntity> {
        val list = mutableListOf<SourateEntity>()
        context.assets.open("csv/sourates.csv").use { inputStream ->
            BufferedReader(InputStreamReader(inputStream)).use { reader ->
                reader.readLine() // Skip header
                var line = reader.readLine()
                while (line != null) {
                    val tokens = line.split(",")
                    if (tokens.size >= 5) {
                        try {
                            val numero = tokens[0].trim().toInt()
                            val nomArabe = tokens[1].trim()
                            val nomPhonetique = tokens[2].trim()
                            val nombreVersets = tokens[3].trim().toInt()
                            val lieuRevelation = tokens[4].trim()
                            list.add(SourateEntity(numero, nomArabe, nomPhonetique, nombreVersets, lieuRevelation))
                        } catch (_: Exception) {
                        }
                    }
                    line = reader.readLine()
                }
            }
        }
        return list
    }

    private fun loadZeroRatedAudios(context: Context, assetPath: String): List<AudioEntity> {
        val list = mutableListOf<AudioEntity>()
        context.assets.open(assetPath).use { inputStream ->
            BufferedReader(InputStreamReader(inputStream)).use { reader ->
                reader.readLine() // Skip header
                var line = reader.readLine()
                while (line != null) {
                    val tokens = line.split(",")
                    if (tokens.size >= 7) {
                        try {
                            val reciteurId = tokens[0].trim().toInt()
                            val sourateNumero = tokens[1].trim().toInt()
                            val duree = tokens[2].trim().toLong()
                            val urlWeb = tokens[3].trim()
                            val pathLocal = if (tokens[4].trim().isNotEmpty()) tokens[4].trim() else null
                            val fbMessageId = if (tokens[5].trim().isNotEmpty()) tokens[5].trim() else null
                            val partNumber = tokens[6].trim().toInt()
                            list.add(
                                AudioEntity(
                                    reciteurId = reciteurId,
                                    sourateNumero = sourateNumero,
                                    duree = duree,
                                    urlWeb = urlWeb,
                                    pathLocal = pathLocal,
                                    fbMessageId = fbMessageId,
                                    partNumber = partNumber
                                )
                            )
                        } catch (_: Exception) {
                        }
                    }
                    line = reader.readLine()
                }
            }
        }
        return list
    }
}
