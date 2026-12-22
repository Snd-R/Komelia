package snd.komelia.http

import io.github.oshai.kotlinlogging.KotlinLogging
import io.ktor.client.HttpClientConfig
import io.ktor.client.network.sockets.ConnectTimeoutException
import io.ktor.client.network.sockets.SocketTimeoutException
import io.ktor.client.plugins.HttpRequestRetry
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.http.HttpMethod
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.io.IOException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

private val logger = KotlinLogging.logger { }

/**
 * True when the request failed because the server could not be reached:
 * no route, DNS failure, refused or reset connection, connect/socket/request timeout.
 * HTTP error responses (4xx/5xx) are not network errors, and neither are errors that will not go away
 * on their own, such as TLS certificate errors, a blocked cleartext connection or local file errors.
 */
fun Throwable.isNetworkError(): Boolean {
    if (this is CancellationException) return false
    val chain = generateSequence(this) { it.cause }.take(8).toList()
    if (chain.any { it.isPermanentIoError() }) return false
    return chain.any {
        it is ConnectTimeoutException ||
                it is SocketTimeoutException ||
                it is HttpRequestTimeoutException ||
                it is NetworkRetryTimeoutException ||
                it.isConnectivityError()
    }
}

/** Platform check for a single exception (not its causes) that means the server could not be reached. */
internal expect fun Throwable.isConnectivityError(): Boolean

/** Platform check for a single exception (not its causes) that retrying cannot fix. */
internal expect fun Throwable.isPermanentIoError(): Boolean

/**
 * Read and request timeouts mean the server was reached but is slow to answer.
 * Repeating such a request only adds load, so the HTTP client does not retry them.
 * Connect timeouts are not read timeouts.
 */
private fun Throwable.isReadTimeout(): Boolean {
    for (e in generateSequence(this) { it.cause }.take(8)) {
        if (e is ConnectTimeoutException) return false
        if (e is SocketTimeoutException || e is HttpRequestTimeoutException) return true
    }
    return false
}

/** Thrown by [retryOnNetworkError] when its timeout ends an attempt that was still running. */
class NetworkRetryTimeoutException(message: String, cause: Throwable?) : IOException(message, cause)

/**
 * Retries idempotent requests (GET/HEAD) that failed with a network error or got a 502/503/504
 * from a reverse proxy while the server restarts. Each retry opens a new connection, so a request
 * started before a VPN or network came up succeeds on the next attempt.
 * Read timeouts are not retried: the server was reached and repeating a slow request only adds load.
 */
fun HttpClientConfig<*>.installNetworkRetry(maxRetries: Int = 2) {
    install(HttpRequestRetry) {
        retryOnExceptionIf(maxRetries) { request, cause ->
            request.method.isIdempotent() && cause.isNetworkError() && !cause.isReadTimeout()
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
 * Gives up once [timeout] has passed: an attempt still running at that point is cancelled,
 * and the last network error (or a [NetworkRetryTimeoutException]) is thrown.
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
    var lastError: Throwable? = null
    while (true) {
        try {
            if (timeout.isInfinite()) return block()
            val remaining = timeout - start.elapsedNow()
            val result = withTimeoutOrNull(remaining) { Attempt(block()) }
            if (result != null) return result.value
            throw lastError ?: NetworkRetryTimeoutException("No response within $timeout", null)
        } catch (e: Throwable) {
            if (e === lastError || e is NetworkRetryTimeoutException) throw e
            if (!e.isNetworkError() || start.elapsedNow() + nextDelay > timeout) throw e
            lastError = e
            attempt++
            onRetry(attempt, e)
            delay(nextDelay)
            nextDelay = minOf(nextDelay * 2, maxDelay)
        }
    }
}

private class Attempt<T>(val value: T)
