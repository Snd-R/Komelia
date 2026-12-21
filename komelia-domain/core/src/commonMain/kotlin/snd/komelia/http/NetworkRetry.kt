package snd.komelia.http

import io.github.oshai.kotlinlogging.KotlinLogging
import io.ktor.client.HttpClientConfig
import io.ktor.client.plugins.HttpRequestRetry
import io.ktor.http.HttpMethod
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.io.IOException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

private val logger = KotlinLogging.logger { }

/**
 * True when the request failed because the server could not be reached:
 * no route, DNS failure, refused or reset connection, connect/socket/request timeout.
 * HTTP error responses (4xx/5xx) are not network errors.
 */
fun Throwable.isNetworkError(): Boolean {
    if (this is CancellationException) return false
    return generateSequence(this) { it.cause }.take(8).any { it is IOException }
}

/**
 * Retries idempotent requests (GET/HEAD) that failed with a network error or got a 502/503/504
 * from a reverse proxy while the server restarts. Each retry opens a new connection, so a request
 * started before a VPN or network came up succeeds on the next attempt.
 */
fun HttpClientConfig<*>.installNetworkRetry(maxRetries: Int = 3) {
    install(HttpRequestRetry) {
        retryOnExceptionIf(maxRetries) { request, cause ->
            request.method.isIdempotent() && cause.isNetworkError()
        }
        retryIf(maxRetries) { request, response ->
            request.method.isIdempotent() && response.status.value in 502..504
        }
        exponentialDelay(base = 2.0, baseDelayMs = 1_000, maxDelayMs = 8_000)
    }
}

private fun HttpMethod.isIdempotent() = this == HttpMethod.Get || this == HttpMethod.Head

/**
 * Runs [block] and repeats it while it fails with a network error,
 * waiting [initialDelay], doubled after each failure up to [maxDelay].
 * Gives up and rethrows the last error once [timeout] has passed.
 * Any other error is thrown right away.
 */
suspend fun <T> retryOnNetworkError(
    timeout: Duration = Duration.INFINITE,
    initialDelay: Duration = 2.seconds,
    maxDelay: Duration = 30.seconds,
    onRetry: (attempt: Int, error: Throwable) -> Unit = { attempt, error ->
        logger.warn { "Network error, retry $attempt: ${error::class.simpleName} ${error.message}" }
    },
    block: suspend () -> T,
): T {
    val start = TimeSource.Monotonic.markNow()
    var nextDelay = initialDelay
    var attempt = 0
    while (true) {
        try {
            return block()
        } catch (e: Throwable) {
            if (!e.isNetworkError() || start.elapsedNow() + nextDelay > timeout) throw e
            attempt++
            onRetry(attempt, e)
            delay(nextDelay)
            nextDelay = minOf(nextDelay * 2, maxDelay)
        }
    }
}
