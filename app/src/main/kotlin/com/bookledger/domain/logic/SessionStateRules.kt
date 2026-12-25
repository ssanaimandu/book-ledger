package com.bookledger.domain.logic

import com.bookledger.domain.model.SessionStatus

object SessionStateRules {

    fun computeActiveBookId(status: SessionStatus, bookId: Long): Long? =
        if (status == SessionStatus.WISH || status == SessionStatus.READING) bookId else null

    fun canTransition(
        from: SessionStatus,
        to: SessionStatus,
        hasOtherActiveSession: Boolean
    ): Boolean {
        if (from == to) return false
        return when (from) {
            SessionStatus.WISH -> to == SessionStatus.READING || to == SessionStatus.DONE
            SessionStatus.READING -> to == SessionStatus.DONE || to == SessionStatus.DROPPED || to == SessionStatus.WISH
            SessionStatus.DROPPED -> to == SessionStatus.READING && !hasOtherActiveSession
            SessionStatus.DONE -> to == SessionStatus.READING && !hasOtherActiveSession
        }
    }
}
