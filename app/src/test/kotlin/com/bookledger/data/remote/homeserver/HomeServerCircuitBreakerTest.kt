package com.bookledger.data.remote.homeserver

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

class HomeServerCircuitBreakerTest {

    @Test
    fun opensImmediatelyOnConnectOrDnsErrorAndTransitionsAfterCooldown() {
        var nowMs = 1_000L
        val cb = HomeServerCircuitBreaker(cooldownMs = 60_000L, clockMs = { nowMs })

        assertEquals(CircuitState.CLOSED, cb.currentState())
        assertTrue(cb.allowRequest())

        cb.recordThrowable(UnknownHostException("bookledger.tail11f7a2.ts.net"))
        assertEquals(CircuitState.OPEN, cb.currentState())
        assertFalse(cb.allowRequest())

        // Still open before cooldown expires
        nowMs += 59_999L
        assertFalse(cb.allowRequest())

        // Transitions to HALF_OPEN after 60s and allows exactly one probe
        nowMs += 1L
        assertEquals(CircuitState.HALF_OPEN, cb.currentState())
        assertTrue(cb.allowRequest())
        assertFalse(cb.allowRequest())

        // Success closes the circuit
        cb.recordSuccess()
        assertEquals(CircuitState.CLOSED, cb.currentState())
        assertTrue(cb.allowRequest())

        // Failed HALF_OPEN probe re-opens immediately
        cb.recordThrowable(ConnectException("Connection refused"))
        assertEquals(CircuitState.OPEN, cb.currentState())
        nowMs += 60_000L
        assertTrue(cb.allowRequest())
        cb.recordThrowable(SocketTimeoutException("read timed out"))
        assertEquals(CircuitState.OPEN, cb.currentState())
    }

    @Test
    fun opensAfterTwoConsecutiveTimeoutsOrGatewayErrors() {
        val cb = HomeServerCircuitBreaker(cooldownMs = 60_000L, clockMs = { 10_000L })

        cb.recordThrowable(HomeServerHttpException(502, "Bad Gateway"))
        assertEquals(CircuitState.CLOSED, cb.currentState())
        assertTrue(cb.allowRequest())

        cb.recordThrowable(HomeServerHttpException(503, "Service Unavailable"))
        assertEquals(CircuitState.OPEN, cb.currentState())
        assertFalse(cb.allowRequest())
    }

    @Test
    fun doesNotTripOn401Or400Or404AndResetClosesImmediately() {
        val cb = HomeServerCircuitBreaker(cooldownMs = 60_000L, clockMs = { 10_000L })

        cb.recordThrowable(HomeServerAuthException())
        cb.recordThrowable(HomeServerAuthException())
        cb.recordThrowable(HomeServerHttpException(400, "Bad Request"))
        cb.recordThrowable(HomeServerHttpException(404, "Not Found"))
        assertEquals(CircuitState.CLOSED, cb.currentState())

        cb.recordThrowable(ConnectException("offline"))
        assertEquals(CircuitState.OPEN, cb.currentState())

        cb.reset()
        assertEquals(CircuitState.CLOSED, cb.currentState())
        assertTrue(cb.allowRequest())
    }
}
