package com.bookledger.data.remote.homeserver

import io.ktor.client.plugins.HttpRequestTimeoutException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

enum class CircuitState {
    CLOSED,
    OPEN,
    HALF_OPEN
}

class HomeServerAuthException(
    message: String = "홈서버 API 토큰이 올바르지 않습니다. (401)"
) : IllegalStateException(message)

class HomeServerHttpException(
    val statusCode: Int,
    message: String
) : IllegalStateException(message)

class HomeServerGoogleAuthException(
    val statusCode: Int,
    val code: String?,
    val email: String?,
    val googleName: String?,
    message: String
) : IllegalStateException(message)

class HomeServerCircuitBreaker(
    private val cooldownMs: Long = DEFAULT_COOLDOWN_MS,
    private val clockMs: () -> Long = System::currentTimeMillis
) {
    private val lock = Any()
    private var state: CircuitState = CircuitState.CLOSED
    private var consecutiveFailures: Int = 0
    private var openedAtMs: Long = 0L

    fun currentState(): CircuitState = synchronized(lock) {
        if (state == CircuitState.OPEN && (clockMs() - openedAtMs) >= cooldownMs) {
            CircuitState.HALF_OPEN
        } else {
            state
        }
    }

    fun allowRequest(): Boolean = synchronized(lock) {
        when (state) {
            CircuitState.CLOSED -> true
            CircuitState.HALF_OPEN -> false
            CircuitState.OPEN -> {
                if ((clockMs() - openedAtMs) >= cooldownMs) {
                    state = CircuitState.HALF_OPEN
                    true
                } else {
                    false
                }
            }
        }
    }

    fun recordSuccess() = synchronized(lock) {
        state = CircuitState.CLOSED
        consecutiveFailures = 0
        openedAtMs = 0L
    }

    fun recordFailure(immediateOpen: Boolean) = synchronized(lock) {
        consecutiveFailures++
        if (state == CircuitState.HALF_OPEN || immediateOpen || consecutiveFailures >= 2) {
            state = CircuitState.OPEN
            openedAtMs = clockMs()
        }
    }

    fun recordThrowable(error: Throwable) {
        when {
            error is HomeServerAuthException -> return // Never trip on 401 token error
            error is HomeServerHttpException -> {
                if (error.statusCode in SERVER_GATEWAY_ERROR_CODES) {
                    recordFailure(immediateOpen = false)
                }
                // 400/404/409/422 etc. do not trip circuit
            }
            isImmediateConnectError(error) -> recordFailure(immediateOpen = true)
            isTimeoutError(error) -> recordFailure(immediateOpen = false)
            else -> {
                val cause = error.cause
                if (cause != null && cause !== error) {
                    recordThrowable(cause)
                }
            }
        }
    }

    fun reset() = synchronized(lock) {
        state = CircuitState.CLOSED
        consecutiveFailures = 0
        openedAtMs = 0L
    }

    companion object {
        const val DEFAULT_COOLDOWN_MS = 60_000L
        private val SERVER_GATEWAY_ERROR_CODES = setOf(502, 503, 504)

        fun isImmediateConnectError(error: Throwable): Boolean =
            error is UnknownHostException ||
                error is ConnectException ||
                error is NoRouteToHostException

        fun isTimeoutError(error: Throwable): Boolean =
            error is SocketTimeoutException ||
                error is HttpRequestTimeoutException
    }
}
