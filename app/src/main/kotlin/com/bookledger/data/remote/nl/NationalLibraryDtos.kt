package com.bookledger.data.remote.nl

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class NationalLibraryResponse(
    @SerialName("RESULT") val result: String? = null,
    @SerialName("ERR_CODE") val errCode: String? = null,
    @SerialName("ERR_MESSAGE") val errMessage: String? = null,
    @SerialName("TOTAL_COUNT") val totalCount: String? = null,
    @SerialName("PAGE_NO") val pageNo: String? = null,
    val docs: List<NationalLibraryDocDto> = emptyList()
)

@Serializable
data class NationalLibraryDocDto(
    @SerialName("TITLE") val title: String = "",
    @SerialName("AUTHOR") val author: String = "",
    @SerialName("PUBLISHER") val publisher: String? = null,
    @SerialName("PUBLISH_PREDATE") val publishPredate: String? = null,
    @SerialName("PUBLISH_DATE") val publishDate: String? = null,
    @SerialName("EA_ISBN") val eaIsbn: String? = null,
    @SerialName("PAGE") val page: String? = null,
    @SerialName("SUBJECT") val subject: String? = null
)
