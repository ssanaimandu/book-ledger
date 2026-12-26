package com.bookledger.domain.lookup

data class ExtractedBookQuery(
    val title: String,
    val author: String? = null,
    val publisher: String? = null
)
