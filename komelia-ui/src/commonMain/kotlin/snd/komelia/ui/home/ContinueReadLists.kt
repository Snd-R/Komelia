package snd.komelia.ui.home

import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import snd.komelia.komga.api.KomgaBookApi
import snd.komelia.komga.api.KomgaReadListApi
import snd.komelia.komga.api.model.KomeliaBook
import snd.komga.client.book.KomgaReadStatus
import snd.komga.client.common.KomgaPageRequest
import snd.komga.client.common.KomgaSort
import snd.komga.client.readlist.KomgaReadListId
import snd.komga.client.search.allOfBooks
import kotlin.coroutines.cancellation.CancellationException

private val logger = KotlinLogging.logger { }

data class ReadListContinuation(
    val book: KomeliaBook,
    val readListId: KomgaReadListId,
)

// how many of the most recently read books are checked for read list membership
private const val RECENTLY_READ_BOOKS = 30

// recently read books are checked in chunks of this size, stopping once enough books are found
private const val RECENTLY_READ_CHUNK_SIZE = 5

// upper limit of read lists that are probed for their next book per load
private const val MAX_READ_LISTS = 20

// how many already read books are skipped when stepping forward from the last read book of a read list
private const val MAX_NEXT_STEPS = 5

/**
 * For each read list that contains one of the user's [RECENTLY_READ_BOOKS] most recently read (or in progress)
 * books, the book after the last one read in that list. Most recently read list first.
 *
 * The most recently read book of a list is its anchor: if it is in progress, the anchor itself is shown.
 * Otherwise the following books of the read list are checked (up to [MAX_NEXT_STEPS]) and the first one
 * that is not read and not deleted is shown. Lists without such a book (finished, or read further ahead)
 * are left out.
 *
 * Recently read books are checked in chunks, at most [MAX_READ_LISTS] read lists are probed,
 * and the search stops once [pageSize] books are found.
 * A failing request for a single book or read list only drops that entry.
 */
suspend fun getReadListContinuations(
    bookApi: KomgaBookApi,
    readListApi: KomgaReadListApi,
    pageSize: Int,
): List<ReadListContinuation> = coroutineScope {
    // no read lists at all (or offline): nothing to check
    if (readListApi.getAll(pageRequest = KomgaPageRequest(size = 1)).totalElements == 0) {
        return@coroutineScope emptyList()
    }

    val recentlyRead = bookApi.getBookList(
        conditionBuilder = allOfBooks {
            anyOf {
                readStatus { isEqualTo(KomgaReadStatus.READ) }
                readStatus { isEqualTo(KomgaReadStatus.IN_PROGRESS) }
            }
        },
        pageRequest = KomgaPageRequest(size = RECENTLY_READ_BOOKS, sort = KomgaSort.KomgaBooksSort.byReadDateDesc())
    ).content

    val probedReadLists = mutableSetOf<KomgaReadListId>()
    val result = mutableListOf<ReadListContinuation>()

    for (chunk in recentlyRead.chunked(RECENTLY_READ_CHUNK_SIZE)) {
        if (result.size >= pageSize || probedReadLists.size >= MAX_READ_LISTS) break

        // read list -> its most recently read book (the chunk is in read date order, first hit wins)
        val anchors = linkedMapOf<KomgaReadListId, KomeliaBook>()
        chunk.map { book ->
            async {
                book to catchingOrNull("read lists of book ${book.id}") { bookApi.getAllReadListsByBook(book.id) }
            }
        }.awaitAll().forEach { (book, readLists) ->
            readLists?.forEach { readList ->
                if (readList.id !in probedReadLists && readList.id !in anchors) anchors[readList.id] = book
            }
        }

        val toProbe = anchors.entries.take(MAX_READ_LISTS - probedReadLists.size).map { it.key to it.value }
        probedReadLists.addAll(toProbe.map { it.first })

        toProbe.map { (readListId, anchor) ->
            async {
                catchingOrNull("next book of read list $readListId") {
                    nextInReadList(readListApi, readListId, anchor)
                }?.let { ReadListContinuation(it, readListId) }
            }
        }.awaitAll()
            .filterNotNull()
            .forEach { continuation ->
                if (result.size < pageSize && result.none { it.book.id == continuation.book.id }) {
                    result.add(continuation)
                }
            }
    }

    result
}

private suspend fun nextInReadList(
    readListApi: KomgaReadListApi,
    readListId: KomgaReadListId,
    anchor: KomeliaBook,
): KomeliaBook? {
    if (isContinuable(anchor)) return anchor

    var current = anchor
    repeat(MAX_NEXT_STEPS) {
        val next = readListApi.getBookSiblingNext(readListId, current.id) ?: return null
        if (isContinuable(next)) return next
        current = next
    }
    return null
}

// unread or in progress, and still available on the server
private fun isContinuable(book: KomeliaBook) = !book.deleted && book.readProgress?.completed != true

private suspend fun <T> catchingOrNull(description: String, block: suspend () -> T): T? {
    return try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        logger.warn(e) { "Continue read lists: failed to load $description" }
        null
    }
}
