package snd.komelia.ui.reader.image.common

import kotlinx.coroutines.Deferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import snd.komelia.http.isNetworkError
import snd.komelia.image.ReaderImageResult

/**
 * Whether a cached page load can be reused.
 * Cancelled loads and loads that failed because the server was unreachable are loaded again,
 * so pages that failed while offline load once the connection is back.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun <T> Deferred<T>.isReusable(imageResult: (T) -> ReaderImageResult?): Boolean {
    if (isCancelled) return false
    if (!isCompleted) return true
    if (getCompletionExceptionOrNull() != null) return false
    val result = imageResult(getCompleted())
    return !(result is ReaderImageResult.Error && result.throwable.isNetworkError())
}
