package com.bookledger.domain.logic

import com.bookledger.domain.model.SessionStatus
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SessionStateRulesTest {

    @Test
    fun `computeActiveBookId returns bookId only for WISH and READING`() {
        assertEquals(42L, SessionStateRules.computeActiveBookId(SessionStatus.WISH, 42L))
        assertEquals(42L, SessionStateRules.computeActiveBookId(SessionStatus.READING, 42L))
        assertNull(SessionStateRules.computeActiveBookId(SessionStatus.DONE, 42L))
        assertNull(SessionStateRules.computeActiveBookId(SessionStatus.DROPPED, 42L))
    }

    @Test
    fun `allows valid transitions`() {
        assertTrue(SessionStateRules.canTransition(SessionStatus.WISH, SessionStatus.READING, hasOtherActiveSession = false))
        assertTrue(SessionStateRules.canTransition(SessionStatus.WISH, SessionStatus.DONE, hasOtherActiveSession = false))
        assertTrue(SessionStateRules.canTransition(SessionStatus.READING, SessionStatus.DONE, hasOtherActiveSession = false))
        assertTrue(SessionStateRules.canTransition(SessionStatus.READING, SessionStatus.DROPPED, hasOtherActiveSession = false))
        assertTrue(SessionStateRules.canTransition(SessionStatus.DROPPED, SessionStatus.READING, hasOtherActiveSession = false))
        assertTrue(SessionStateRules.canTransition(SessionStatus.DONE, SessionStatus.READING, hasOtherActiveSession = false))
        assertTrue(SessionStateRules.canTransition(SessionStatus.READING, SessionStatus.WISH, hasOtherActiveSession = false))
    }

    @Test
    fun `blocks reverting DONE or DROPPED to READING when another active session exists`() {
        assertFalse(SessionStateRules.canTransition(SessionStatus.DONE, SessionStatus.READING, hasOtherActiveSession = true))
        assertFalse(SessionStateRules.canTransition(SessionStatus.DROPPED, SessionStatus.READING, hasOtherActiveSession = true))
    }

    @Test
    fun `blocks invalid direct transitions`() {
        assertFalse(SessionStateRules.canTransition(SessionStatus.WISH, SessionStatus.DROPPED, hasOtherActiveSession = false))
        assertFalse(SessionStateRules.canTransition(SessionStatus.DONE, SessionStatus.DROPPED, hasOtherActiveSession = false))
        assertFalse(SessionStateRules.canTransition(SessionStatus.DONE, SessionStatus.WISH, hasOtherActiveSession = false))
        assertFalse(SessionStateRules.canTransition(SessionStatus.DROPPED, SessionStatus.DONE, hasOtherActiveSession = false))
        assertFalse(SessionStateRules.canTransition(SessionStatus.DROPPED, SessionStatus.WISH, hasOtherActiveSession = false))
    }
}
