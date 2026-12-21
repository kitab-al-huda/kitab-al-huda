package com.alfred.kitabalhuda.repository

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.core.content.edit
import com.alfred.kitabalhuda.database.dao.AudioDao
import com.alfred.kitabalhuda.database.dao.ReciteurDao
import com.alfred.kitabalhuda.database.entity.AudioEntity
import com.alfred.kitabalhuda.database.entity.ReciteurEntity
import com.alfred.kitabalhuda.network.CatalogReciterDto
import com.alfred.kitabalhuda.network.CatalogResponse
import com.alfred.kitabalhuda.network.ZeroRatedManifestResponse
import com.google.gson.Gson
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException

object CatalogUrlBuilder {
    const val MIN_SURAH = 1
    const val MAX_SURAH = 114

    fun isValidHttpUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val trimmed = url.trim()
        val hasHttpScheme = trimmed.startsWith("https://", ignoreCase = true) ||
            trimmed.startsWith("http://", ignoreCase = true)
        if (!hasHttpScheme) return false
        val afterScheme = trimmed.substringAfter("://")
        return afterScheme.isNotBlank() &&
            !afterScheme.startsWith("/") &&
            !trimmed.any { it.isWhitespace() }
    }

    /**
     * Parses compact surah availability specifications such as "1-114" or "1,2,36,67-70".
     * Deduplicates, sorts ascending, and strictly restricts values to [1..114].
     */
    fun parseAvailableSurahs(spec: String?): List<Int> {
        if (spec.isNullOrBlank()) return emptyList()
        val result = sortedSetOf<Int>()
        for (rawToken in spec.split(",")) {
            val token = rawToken.trim()
            if (token.isEmpty()) continue
            if (token.contains("-")) {
                val parts = token.split("-")
                if (parts.size != 2) continue
                val start = parts[0].trim().toIntOrNull() ?: continue
                val end = parts[1].trim().toIntOrNull() ?: continue
                if (start > end) continue
                val clampedStart = maxOf(start, MIN_SURAH)
                val clampedEnd = minOf(end, MAX_SURAH)
                if (clampedStart <= clampedEnd) {
                    for (surah in clampedStart..clampedEnd) {
                        result.add(surah)
                    }
                }
            } else {
                val surah = token.toIntOrNull() ?: continue
                if (surah in MIN_SURAH..MAX_SURAH) {
                    result.add(surah)
                }
            }
        }
        return result.toList()
    }

    /**
     * Builds a normalized MP3 URL for a surah (e.g. ".../001.mp3" .. ".../114.mp3").
     * Locale-independent zero-padding guarantees ASCII digits even when Arabic locale is active.
     */
    fun buildSurahUrl(serverUrl: String, surahNumber: Int): String {
        require(surahNumber in MIN_SURAH..MAX_SURAH) {
            "Surah number must be in $MIN_SURAH..$MAX_SURAH, got $surahNumber"
        }
        val trimmed = serverUrl.trim()
        require(isValidHttpUrl(trimmed)) {
            "Invalid serverUrl: must use http:// or https://"
        }
        val normalizedBase = trimmed.trimEnd('/') + "/"
        val fileName = "${surahNumber.toString().padStart(3, '0')}.mp3"
        return "$normalizedBase$fileName"
    }
}

sealed class CatalogSyncResult {
    data class Updated(
        val catalogVersion: Int,
        val recitersSynced: Int,
        val audioTracksUpserted: Int
    ) : CatalogSyncResult()

    data class Skipped(val reason: SkipReason) : CatalogSyncResult()

    data object NetworkError : CatalogSyncResult()
}

enum class SkipReason {
    TTL_NOT_EXPIRED,
    ALREADY_UP_TO_DATE
}

interface CatalogSyncStore {
    fun getLastSyncTimeMs(): Long
    fun setLastSyncTimeMs(timestampMs: Long)
    fun getLocalCatalogVersion(): Int
    fun setLocalCatalogVersion(version: Int)
}

class SharedPreferencesCatalogSyncStore(
    private val sharedPreferences: SharedPreferences
) : CatalogSyncStore {

    constructor(context: Context) : this(
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    )

    override fun getLastSyncTimeMs(): Long =
        sharedPreferences.getLong(KEY_LAST_SYNC_TIME_MS, 0L)

    override fun setLastSyncTimeMs(timestampMs: Long) {
        sharedPreferences.edit { putLong(KEY_LAST_SYNC_TIME_MS, timestampMs) }
    }

    override fun getLocalCatalogVersion(): Int =
        sharedPreferences.getInt(KEY_LOCAL_CATALOG_VERSION, 0)

    override fun setLocalCatalogVersion(version: Int) {
        sharedPreferences.edit { putInt(KEY_LOCAL_CATALOG_VERSION, version) }
    }

    companion object {
        private const val PREFS_NAME = "catalog_sync_prefs"
        private const val KEY_LAST_SYNC_TIME_MS = "last_sync_time_ms"
        private const val KEY_LOCAL_CATALOG_VERSION = "local_catalog_version"
    }
}

interface CatalogHttpFetcher {
    suspend fun fetchText(url: String): String
}

class OkHttpCatalogFetcher(
    private val okHttpClient: OkHttpClient
) : CatalogHttpFetcher {

    override suspend fun fetchText(url: String): String = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(url)
            .get()
            .build()
        okHttpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("HTTP ${response.code()} while fetching catalog resource")
            }
            response.body()?.string() ?: throw IOException("Empty response body")
        }
    }
}

class CatalogSyncRepository(
    private val reciteurDao: ReciteurDao,
    private val audioDao: AudioDao,
    private val syncStore: CatalogSyncStore,
    private val fetcher: CatalogHttpFetcher,
    private val catalogUrl: String = DEFAULT_CATALOG_URL,
    private val clock: () -> Long = System::currentTimeMillis
) {

    companion object {
        private const val TAG = "CatalogSyncRepository"
        const val DEFAULT_CATALOG_URL = "https://kitab-al-huda.github.io/data/catalog.json"
        internal const val SYNC_TTL_MS = 24L * 60L * 60L * 1000L
        private const val DEFAULT_AVAILABLE_SURAHS = "1-114"
        private const val MESSENGER_SCHEME = "messenger://"

        fun create(
            reciteurDao: ReciteurDao,
            audioDao: AudioDao,
            okHttpClient: OkHttpClient,
            sharedPreferences: SharedPreferences,
            catalogUrl: String = DEFAULT_CATALOG_URL,
            clock: () -> Long = System::currentTimeMillis
        ): CatalogSyncRepository = CatalogSyncRepository(
            reciteurDao = reciteurDao,
            audioDao = audioDao,
            syncStore = SharedPreferencesCatalogSyncStore(sharedPreferences),
            fetcher = OkHttpCatalogFetcher(okHttpClient),
            catalogUrl = catalogUrl,
            clock = clock
        )
    }

    private val gson = Gson()

    suspend fun syncIfNeeded(force: Boolean = false): CatalogSyncResult {
        val now = clock()
        val lastSyncMs = syncStore.getLastSyncTimeMs()
        val elapsedMs = now - lastSyncMs
        if (!force && lastSyncMs > 0L && elapsedMs in 0L until SYNC_TTL_MS) {
            safeLogDebug("Skipping catalog sync: 24h TTL has not expired")
            return CatalogSyncResult.Skipped(SkipReason.TTL_NOT_EXPIRED)
        }

        if (!CatalogUrlBuilder.isValidHttpUrl(catalogUrl)) {
            safeLogWarn("Invalid catalog URL configured; aborting sync")
            return CatalogSyncResult.NetworkError
        }

        val catalog: CatalogResponse = try {
            val rawJson = fetcher.fetchText(catalogUrl)
            gson.fromJson(rawJson, CatalogResponse::class.java)
                ?: return CatalogSyncResult.NetworkError
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            safeLogWarn("Failed to fetch or parse catalog (${e.javaClass.simpleName})")
            return CatalogSyncResult.NetworkError
        }

        if (catalog.catalogVersion <= 0) {
            safeLogWarn("Rejected catalog with invalid catalogVersion=${catalog.catalogVersion}")
            return CatalogSyncResult.NetworkError
        }

        val reciters = try {
            catalog.reciters.toList()
        } catch (_: NullPointerException) {
            safeLogWarn("Rejected catalog with missing reciters list")
            return CatalogSyncResult.NetworkError
        }

        val localCatalogVersion = syncStore.getLocalCatalogVersion()
        if (!force && catalog.catalogVersion <= localCatalogVersion) {
            syncStore.setLastSyncTimeMs(now)
            safeLogDebug("Catalog already up to date at version=$localCatalogVersion")
            return CatalogSyncResult.Skipped(SkipReason.ALREADY_UP_TO_DATE)
        }

        var recitersSynced = 0
        var audioTracksUpserted = 0
        var allManifestsSucceeded = true

        for (dto in reciters) {
            val cleanName = runCatching { dto.nom.trim() }.getOrNull().orEmpty()
            if (dto.id <= 0 || cleanName.isEmpty()) continue

            if (dto.isZeroRated) {
                val outcome = syncZeroRatedReciter(dto, cleanName)
                if (outcome.synced) {
                    recitersSynced++
                    audioTracksUpserted += outcome.tracksUpserted
                }
                if (!outcome.manifestSucceeded) {
                    allManifestsSucceeded = false
                }
            } else {
                val tracksUpserted = syncClassicReciter(dto, cleanName)
                if (tracksUpserted > 0) {
                    recitersSynced++
                    audioTracksUpserted += tracksUpserted
                }
            }
        }

        if (allManifestsSucceeded) {
            syncStore.setLocalCatalogVersion(catalog.catalogVersion)
            syncStore.setLastSyncTimeMs(now)
        } else if (recitersSynced == 0) {
            return CatalogSyncResult.NetworkError
        }

        safeLogDebug(
            "Catalog sync completed (version=${catalog.catalogVersion}, " +
                "reciters=$recitersSynced, tracks=$audioTracksUpserted, allManifestsOk=$allManifestsSucceeded)"
        )
        return CatalogSyncResult.Updated(
            catalogVersion = catalog.catalogVersion,
            recitersSynced = recitersSynced,
            audioTracksUpserted = audioTracksUpserted
        )
    }

    private suspend fun syncClassicReciter(dto: CatalogReciterDto, cleanName: String): Int {
        val validServerUrl = dto.serverUrl?.trim()?.takeIf { CatalogUrlBuilder.isValidHttpUrl(it) }
            ?: return 0
        val surahSpec = dto.availableSurahs?.takeIf { it.isNotBlank() } ?: DEFAULT_AVAILABLE_SURAHS
        val surahNumbers = CatalogUrlBuilder.parseAvailableSurahs(surahSpec)
        if (surahNumbers.isEmpty()) return 0

        val entity = ReciteurEntity(
            id = dto.id,
            nom = cleanName,
            imageUrl = dto.imageUrl?.trim().orEmpty(),
            description = dto.description?.trim()?.takeIf { it.isNotEmpty() },
            isZeroRated = false,
            riwaya = dto.riwaya?.trim()?.takeIf { it.isNotEmpty() },
            serverUrl = validServerUrl,
            manifestVersion = 0
        )
        reciteurDao.upsert(entity)

        var upserted = 0
        for (surahNumber in surahNumbers) {
            val url = CatalogUrlBuilder.buildSurahUrl(validServerUrl, surahNumber)
            upsertAudioPreservingId(
                reciteurId = dto.id,
                sourateNumero = surahNumber,
                partNumber = 1,
                urlWeb = url,
                fbMessageId = null,
                duree = 0L
            )
            deleteStaleLocalFilesAndRows(dto.id, surahNumber, 1)
            upserted++
        }
        return upserted
    }

    private data class ZeroRatedSyncOutcome(
        val synced: Boolean,
        val tracksUpserted: Int,
        val manifestSucceeded: Boolean
    )

    private suspend fun syncZeroRatedReciter(
        dto: CatalogReciterDto,
        cleanName: String
    ): ZeroRatedSyncOutcome {
        val existing = reciteurDao.getReciteurById(dto.id)
        val localManifestVersion = existing?.manifestVersion ?: 0

        if (dto.manifestVersion <= localManifestVersion) {
            // Manifest unchanged: update reciter metadata non-destructively if already present
            if (existing != null) {
                reciteurDao.upsert(
                    ReciteurEntity(
                        id = dto.id,
                        nom = cleanName,
                        imageUrl = dto.imageUrl?.trim().orEmpty(),
                        description = dto.description?.trim()?.takeIf { it.isNotEmpty() },
                        isZeroRated = true,
                        riwaya = dto.riwaya?.trim()?.takeIf { it.isNotEmpty() },
                        serverUrl = dto.serverUrl?.trim()?.takeIf { CatalogUrlBuilder.isValidHttpUrl(it) },
                        manifestVersion = localManifestVersion
                    )
                )
                return ZeroRatedSyncOutcome(synced = true, tracksUpserted = 0, manifestSucceeded = true)
            }
            return ZeroRatedSyncOutcome(synced = false, tracksUpserted = 0, manifestSucceeded = true)
        }

        val manifestUrl = dto.zeroRatedManifestUrl?.trim()
        if (!CatalogUrlBuilder.isValidHttpUrl(manifestUrl)) {
            safeLogWarn("Invalid or missing zeroRatedManifestUrl for reciter id=${dto.id}")
            return ZeroRatedSyncOutcome(synced = false, tracksUpserted = 0, manifestSucceeded = false)
        }

        val manifest = try {
            val rawManifest = fetcher.fetchText(manifestUrl!!)
            gson.fromJson(rawManifest, ZeroRatedManifestResponse::class.java)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            safeLogWarn("Failed to fetch/parse zero-rated manifest for reciter id=${dto.id} (${e.javaClass.simpleName})")
            return ZeroRatedSyncOutcome(synced = false, tracksUpserted = 0, manifestSucceeded = false)
        } ?: return ZeroRatedSyncOutcome(synced = false, tracksUpserted = 0, manifestSucceeded = false)

        if (manifest.reciterId != dto.id) {
            safeLogWarn("Manifest reciterId=${manifest.reciterId} does not match catalog id=${dto.id}")
            return ZeroRatedSyncOutcome(synced = false, tracksUpserted = 0, manifestSucceeded = false)
        }

        val rawTracks = try {
            manifest.tracks.toList()
        } catch (_: NullPointerException) {
            return ZeroRatedSyncOutcome(synced = false, tracksUpserted = 0, manifestSucceeded = false)
        }

        val validTracks = rawTracks.filter { track ->
            val msgId = runCatching { track.m.trim() }.getOrNull().orEmpty()
            track.s in CatalogUrlBuilder.MIN_SURAH..CatalogUrlBuilder.MAX_SURAH &&
                track.p >= 1 &&
                msgId.isNotEmpty()
        }

        if (validTracks.isEmpty()) {
            safeLogWarn("Zero-rated manifest for reciter id=${dto.id} contained no valid tracks")
            return ZeroRatedSyncOutcome(synced = false, tracksUpserted = 0, manifestSucceeded = false)
        }

        // Upsert reciter first preserving localManifestVersion until all tracks succeed
        reciteurDao.upsert(
            ReciteurEntity(
                id = dto.id,
                nom = cleanName,
                imageUrl = dto.imageUrl?.trim().orEmpty(),
                description = dto.description?.trim()?.takeIf { it.isNotEmpty() },
                isZeroRated = true,
                riwaya = dto.riwaya?.trim()?.takeIf { it.isNotEmpty() },
                serverUrl = dto.serverUrl?.trim()?.takeIf { CatalogUrlBuilder.isValidHttpUrl(it) },
                manifestVersion = localManifestVersion
            )
        )

        var tracksUpserted = 0
        val maxPartBySurah = mutableMapOf<Int, Int>()
        for (track in validTracks) {
            val msgId = track.m.trim()
            upsertAudioPreservingId(
                reciteurId = dto.id,
                sourateNumero = track.s,
                partNumber = track.p,
                urlWeb = "$MESSENGER_SCHEME$msgId",
                fbMessageId = msgId,
                duree = track.d.coerceAtLeast(0L)
            )
            val prevMax = maxPartBySurah[track.s] ?: 0
            if (track.p > prevMax) {
                maxPartBySurah[track.s] = track.p
            }
            tracksUpserted++
        }

        for ((surahNumber, maxPart) in maxPartBySurah) {
            deleteStaleLocalFilesAndRows(dto.id, surahNumber, maxPart)
        }

        val updatedManifestVersion = maxOf(dto.manifestVersion, manifest.manifestVersion)
        reciteurDao.updateManifestVersion(dto.id, updatedManifestVersion)

        return ZeroRatedSyncOutcome(
            synced = true,
            tracksUpserted = tracksUpserted,
            manifestSucceeded = true
        )
    }

    private suspend fun upsertAudioPreservingId(
        reciteurId: Int,
        sourateNumero: Int,
        partNumber: Int,
        urlWeb: String,
        fbMessageId: String?,
        duree: Long
    ) {
        val existing = audioDao.getAudioByKey(reciteurId, sourateNumero, partNumber)
        if (existing != null) {
            val sourceChanged = existing.urlWeb != urlWeb || existing.fbMessageId != fbMessageId
            if (sourceChanged && existing.pathLocal != null) {
                deleteLocalFileQuietly(existing.pathLocal)
                audioDao.updateLocalPath(existing.id, null)
            }
            if (sourceChanged || existing.duree != duree) {
                audioDao.updateAudioByKey(
                    reciteurId = reciteurId,
                    sourateNumero = sourateNumero,
                    partNumber = partNumber,
                    urlWeb = urlWeb,
                    fbMessageId = fbMessageId,
                    duree = duree
                )
            }
        } else {
            audioDao.insertAudio(
                AudioEntity(
                    reciteurId = reciteurId,
                    sourateNumero = sourateNumero,
                    duree = duree,
                    urlWeb = urlWeb,
                    pathLocal = null,
                    fbMessageId = fbMessageId,
                    partNumber = partNumber
                )
            )
        }
    }

    private suspend fun deleteStaleLocalFilesAndRows(
        reciteurId: Int,
        sourateNumero: Int,
        maxPartNumber: Int
    ) {
        val staleParts = audioDao.getStalePartsForSurah(reciteurId, sourateNumero, maxPartNumber)
        for (stale in staleParts) {
            deleteLocalFileQuietly(stale.pathLocal)
        }
        audioDao.deleteStalePartsForSurah(reciteurId, sourateNumero, maxPartNumber)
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

    private fun safeLogDebug(message: String) {
        try {
            Log.d(TAG, message)
        } catch (_: RuntimeException) {
            // Unmocked android.util.Log in plain JVM unit tests
        }
    }

    private fun safeLogWarn(message: String) {
        try {
            Log.w(TAG, message)
        } catch (_: RuntimeException) {
            // Unmocked android.util.Log in plain JVM unit tests
        }
    }
}
