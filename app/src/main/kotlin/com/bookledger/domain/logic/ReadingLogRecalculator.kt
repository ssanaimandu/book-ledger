package com.bookledger.domain.logic

import com.bookledger.domain.model.EntryMode
import com.bookledger.domain.model.ReadingLog

sealed interface RecalculationResult {
    data class Success(
        val updatedCheckpoints: List<ReadingLog>,
        val newCurrentPage: Int,
        val exceedsTotalPages: Boolean
    ) : RecalculationResult

    data class InversionConflict(
        val conflictingLog: ReadingLog,
        val previousEndPage: Int,
        val attemptedEndPage: Int
    ) : RecalculationResult
}

object ReadingLogRecalculator {

    fun recalculateCheckpoints(
        checkpoints: List<ReadingLog>,
        totalPages: Int
    ): RecalculationResult {
        val sorted = checkpoints
            .filter { it.entryMode == EntryMode.CHECKPOINT }
            .sortedWith(compareBy<ReadingLog> { it.readDate }.thenBy { it.id })

        var prevEnd = 0
        val updated = ArrayList<ReadingLog>(sorted.size)
        for (log in sorted) {
            val end = requireNotNull(log.endPage) { "CHECKPOINT log must have endPage" }
            val delta = end - prevEnd
            if (delta <= 0) {
                return RecalculationResult.InversionConflict(
                    conflictingLog = log,
                    previousEndPage = prevEnd,
                    attemptedEndPage = end
                )
            }
            updated += log.copy(startPage = prevEnd, deltaPages = delta)
            prevEnd = end
        }

        val exceeds = totalPages > 0 && prevEnd > totalPages
        return RecalculationResult.Success(
            updatedCheckpoints = updated,
            newCurrentPage = prevEnd,
            exceedsTotalPages = exceeds
        )
    }

    fun isValidDeltaPages(deltaPages: Int): Boolean = deltaPages >= 1
}
