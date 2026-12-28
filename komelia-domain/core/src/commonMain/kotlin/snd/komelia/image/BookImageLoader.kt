package snd.komelia.image

import coil3.disk.DiskCache
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.StateFlow
import okio.FileSystem
import okio.Path.Companion.toPath
import snd.komelia.api.RemoteBookApi
import snd.komelia.komga.api.KomgaBookApi
import snd.komga.client.book.KomgaBookId
import snd.komelia.http.retryOnNetworkError
import kotlin.time.Duration.Companion.minutes

private val logger = KotlinLogging.logger {}
private val PAGE_RETRY_TIMEOUT = 2.minutes

class BookImageLoader(
    private val bookClient: StateFlow<KomgaBookApi>,
    private val imageDecoder: KomeliaImageDecoder,
    private val readerImageFactory: ReaderImageFactory,
    //TODO consider non coil disk cache implementation?
    val diskCache: DiskCache?,
    /** page of a book that is downloaded to this device or null if it isn't. Used before cache and server */
    private val downloadedPageLoader: (suspend (bookId: KomgaBookId, page: Int) -> ByteArray?)? = null,
) {
    val fileSystem = diskCache?.fileSystem

    suspend fun loadReaderImage(bookId: KomgaBookId, page: Int): ReaderImageResult {
        return try {
            val source = doLoad(bookId, page)
            ReaderImageResult.Success(readerImageFactory.getImage(source, ReaderImage.PageId(bookId.value, page)))
        } catch (e: Throwable) {
            currentCoroutineContext().ensureActive()
            logger.catching(e)
            ReaderImageResult.Error(e)
        }
    }

    // TODO remove
    suspend fun loadImage(bookId: KomgaBookId, page: Int): ImageResult {
        return try {
            doLoad(bookId, page).use { source ->
                val image = when (source) {
                    is ImageSource.FilePathSource -> {
                        val fileSystem = checkNotNull(fileSystem)
                        imageDecoder.decode(fileSystem.read(source.path.toPath()) { readByteArray() })
                    }

                    is ImageSource.MemorySource -> imageDecoder.decode(source.data)
                }
                ImageResult.Success(image)
            }
        } catch (e: Throwable) {
            currentCoroutineContext().ensureActive()
            logger.catching(e)
            ImageResult.Error(e)
        }
    }

    private suspend fun doLoad(bookId: KomgaBookId, page: Int): ImageSource {
        loadDownloadedPage(bookId, page)?.let { return ImageSource.MemorySource(it) }

        val pageId = ReaderImage.PageId(bookId.value, page)
        if (diskCache == null) {
            val bytes: ByteArray = fetchPage(bookId, page)
            return ImageSource.MemorySource(bytes)
        }

        val existingSnapshot = diskCache.openSnapshot(pageId.toString())
        val fileSystem = diskCache.fileSystem
        if (existingSnapshot != null) {
            return ImageSource.FilePathSource(existingSnapshot)
        }

        val bytes = fetchPage(bookId, page)
        val newSnapshot = writeToDiskCache(
            fileSystem = fileSystem,
            cacheKey = pageId.toString(),
            bytes = bytes
        )

        return newSnapshot?.let { ImageSource.FilePathSource(it) }
            ?: ImageSource.MemorySource(bytes)
    }

    // Pages are requested while the reader is open. If the connection drops for a moment
    // (VPN reconnecting, device waking up), wait for it instead of showing an error page.
    // Offline books are read from local files: their errors are shown right away.
    private suspend fun fetchPage(bookId: KomgaBookId, page: Int): ByteArray {
        val client = bookClient.value
        if (client !is RemoteBookApi) return client.getPage(bookId, page)
        return retryOnNetworkError(timeout = PAGE_RETRY_TIMEOUT) { client.getPage(bookId, page) }
    }

    // the file can be missing or damaged, load from the server in that case
    private suspend fun loadDownloadedPage(bookId: KomgaBookId, page: Int): ByteArray? {
        return try {
            downloadedPageLoader?.invoke(bookId, page)
        } catch (e: Throwable) {
            currentCoroutineContext().ensureActive()
            logger.warn(e) { "Can't read page $page of downloaded book $bookId, loading it from the server" }
            null
        }
    }

    private fun writeToDiskCache(
        fileSystem: FileSystem,
        cacheKey: String,
        bytes: ByteArray,
    ): DiskCache.Snapshot? {
        val editor = diskCache?.openEditor(cacheKey) ?: return null
        try {
            fileSystem.write(editor.data) { this.write(bytes) }
            return editor.commitAndOpenSnapshot()
        } catch (e: Exception) {
            editor.abort()
            throw e
        }
    }
}

sealed interface ReaderImageResult {
    val image: ReaderImage?

    data class Success(override val image: ReaderImage) : ReaderImageResult
    data class Error(val throwable: Throwable) : ReaderImageResult {
        override val image: ReaderImage? = null
    }
}

sealed interface ImageResult {
    val image: KomeliaImage?

    data class Success(override val image: KomeliaImage) : ImageResult
    data class Error(val throwable: Throwable) : ImageResult {
        override val image: KomeliaImage? = null
    }
}

sealed interface ImageSource : AutoCloseable {
    class MemorySource(val data: ByteArray) : ImageSource {
        override fun close() = Unit
    }

    class FilePathSource(
        val path: String,
        private val cacheLock: DiskCache.Snapshot?
    ) : ImageSource {
        constructor(snapshot: DiskCache.Snapshot) : this(path = snapshot.data.toString(), cacheLock = snapshot)

        override fun close() {
            cacheLock?.close()
        }
    }
}