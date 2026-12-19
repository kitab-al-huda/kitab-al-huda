package com.alfred.kitabalhuda.network

import com.google.gson.annotations.SerializedName

data class DialogConfig(
    @SerializedName("dialogs") val dialogs: List<DialogDef>
)

data class DialogDef(
    @SerializedName("id") val id: String,
    @SerializedName("title") val title: String,
    @SerializedName("message") val message: String,
    @SerializedName("imageUrl") val imageUrl: String? = null,
    @SerializedName("buttons") val buttons: List<DialogButton> = emptyList(),
    @SerializedName("conditions") val conditions: DialogConditions? = null,
    @SerializedName("icon") val icon: String? = null
)

data class DialogButton(
    @SerializedName("text") val text: String,
    @SerializedName("style") val style: String,
    @SerializedName("action") val action: DialogAction
)

data class DialogAction(
    @SerializedName("type") val type: String,
    @SerializedName("value") val value: String? = null
)

data class DialogConditions(
    @SerializedName("minVersionCode") val minVersionCode: Int? = null,
    @SerializedName("maxVersionCode") val maxVersionCode: Int? = null,
    @SerializedName("startDate") val startDate: String? = null,
    @SerializedName("endDate") val endDate: String? = null,
    @SerializedName("showOnce") val showOnce: Boolean = false
)
