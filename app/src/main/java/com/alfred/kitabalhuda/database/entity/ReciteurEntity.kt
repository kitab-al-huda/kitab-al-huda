package com.alfred.kitabalhuda.database.entity

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.google.gson.annotations.SerializedName

@Entity(tableName = "reciteurs")
data class ReciteurEntity(
    @PrimaryKey
    @SerializedName("id")
    val id: Int,

    @SerializedName("nom")
    val nom: String,

    @SerializedName("imageUrl")
    val imageUrl: String,

    @SerializedName("description")
    val description: String?,

    @SerializedName("isZeroRated")
    val isZeroRated: Boolean = false,

    @SerializedName("riwaya")
    val riwaya: String? = null,

    @SerializedName("serverUrl")
    val serverUrl: String? = null,

    @SerializedName("manifestVersion")
    val manifestVersion: Int = 0
)
