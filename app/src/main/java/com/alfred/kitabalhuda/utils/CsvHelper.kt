package com.alfred.kitabalhuda.utils

import android.content.Context
import android.util.Log
import com.alfred.kitabalhuda.database.AppDatabase
import com.alfred.kitabalhuda.database.entity.AudioEntity
import com.alfred.kitabalhuda.database.entity.ReciteurEntity
import com.alfred.kitabalhuda.database.entity.SourateEntity
import com.alfred.kitabalhuda.repository.CatalogUrlBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader

object CsvHelper {

    private data class BundledReciter(
        val entity: ReciteurEntity,
        val availableSurahs: String?
    )

    suspend fun populateDatabase(context: Context, database: AppDatabase) {
        withContext(Dispatchers.IO) {
            try {
                // Check if already populated to prevent duplicate seeding on restart
                if (database.sourateDao().getAllSouratesDirect().isNotEmpty()) {
                    return@withContext
                }

                // Load Reciteurs (bundled offline metadata)
                val bundledReciters = loadReciteurs(context)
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
                val zeroRatedFiles = context.assets.list("csv/zero_rated")
                    ?.filter { it.endsWith(".csv") }
                    ?.sorted()
                    ?.takeIf { it.isNotEmpty() }
                    ?: listOf("audios_afasy.csv", "audios_maher.csv", "audios_minshawi.csv")
                for (fileName in zeroRatedFiles) {
                    val zeroRatedAudios = loadZeroRatedAudios(context, "csv/zero_rated/$fileName")
                    if (zeroRatedAudios.isNotEmpty()) {
                        database.audioDao().insertAll(zeroRatedAudios)
                    }
                }

            } catch (e: Exception) {
                Log.e("CsvHelper", "Failed to populate database", e)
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
