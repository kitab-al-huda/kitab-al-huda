package com.alfred.kitabalhuda.network

import com.google.gson.annotations.SerializedName

data class CatalogResponse(
    @SerializedName("catalogVersion") val catalogVersion: Int = 0,
    @SerializedName("updatedAt") val updatedAt: String? = null,
    @SerializedName("reciters") val reciters: List<CatalogReciterDto> = emptyList()
)

data class CatalogReciterDto(
    @SerializedName("id") val id: Int,
    @SerializedName("nom") val nom: String,
    @SerializedName("imageUrl") val imageUrl: String? = null,
    @SerializedName("description") val description: String? = null,
    @SerializedName("riwaya") val riwaya: String? = null,
    @SerializedName("isZeroRated") val isZeroRated: Boolean = false,
    @SerializedName("manifestVersion") val manifestVersion: Int = 0,
    @SerializedName("zeroRatedManifestUrl") val zeroRatedManifestUrl: String? = null,
    @SerializedName("serverUrl") val serverUrl: String? = null,
    @SerializedName("availableSurahs") val availableSurahs: String? = null
)

data class ZeroRatedManifestResponse(
    @SerializedName("reciterId") val reciterId: Int,
    @SerializedName("manifestVersion") val manifestVersion: Int,
    @SerializedName("tracks") val tracks: List<ZeroRatedTrackDto> = emptyList()
)

data class ZeroRatedTrackDto(
    @SerializedName("s") val s: Int,
    @SerializedName("p") val p: Int = 1,
    @SerializedName("d") val d: Long = 0L,
    @SerializedName("m") val m: String
)
