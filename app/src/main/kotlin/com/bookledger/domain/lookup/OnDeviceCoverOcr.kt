package com.bookledger.domain.lookup

interface OnDeviceCoverOcr {
    suspend fun extractTextBlocks(jpegBytes: ByteArray): List<String>
}
