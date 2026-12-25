package com.bookledger.data.remote

import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpRequestRetry
import io.ktor.client.plugins.HttpTimeout

object HttpClientFactory {
    fun create(engine: HttpClientEngine = OkHttp.create()): HttpClient = HttpClient(engine) {
        install(HttpTimeout) {
            connectTimeoutMillis = 5_000
            socketTimeoutMillis = 8_000
            requestTimeoutMillis = 10_000
        }
        install(HttpRequestRetry) {
            maxRetries = 1
            retryOnServerErrors(maxRetries = 1)
            retryOnException(maxRetries = 1, retryOnTimeout = true)
            constantDelay(millis = 500)
        }
    }

    fun createVisionClient(engine: HttpClientEngine = OkHttp.create()): HttpClient = HttpClient(engine) {
        install(HttpTimeout) {
            connectTimeoutMillis = 8_000
            socketTimeoutMillis = 20_000
            requestTimeoutMillis = 25_000
        }
    }

    /**
     * Short connect timeout (5s) and NO automatic retry so home-server downtime
     * trips the circuit breaker and falls back immediately.
     */
    fun createHomeServerClient(engine: HttpClientEngine = OkHttp.create()): HttpClient = HttpClient(engine) {
        install(HttpTimeout) {
            connectTimeoutMillis = 5_000
            socketTimeoutMillis = 15_000
            requestTimeoutMillis = 18_000
        }
    }

    fun createHomeServerVisionClient(engine: HttpClientEngine = OkHttp.create()): HttpClient = HttpClient(engine) {
        install(HttpTimeout) {
            connectTimeoutMillis = 5_000
            socketTimeoutMillis = 45_000
            requestTimeoutMillis = 48_000
        }
    }
}
