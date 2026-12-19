package snd.komelia.ui.home

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import snd.komelia.komga.api.KomgaBookApi
import snd.komelia.komga.api.KomgaReadListApi
import snd.komelia.komga.api.model.KomeliaBook
import snd.komga.client.book.KomgaReadStatus
import snd.komga.client.common.KomgaPageRequest
import snd.komga.client.common.KomgaSort
import snd.komga.client.library.KomgaLibraryId
import snd.komga.client.readlist.KomgaReadListId
import snd.komga.client.readlist.KomgaReadListQuery
import snd.komga.client.search.allOfBooks

data class ReadListContinuation(
    val book: KomeliaBook,
    val readListId: KomgaReadListId,
)

// how many of the most recently read books are checked for read list membership
private const val RECENTLY_READ_BOOKS = 30

/**
 * Next book to read in each read list the user has been reading recently, most recently read list first.
 *
 * Read lists are found through the user's most recently read books (no need to query every read list),
 * the next book is the first unread or in progress book in read list order.
 */
suspend fun getReadListContinuations(
    bookApi: KomgaBookApi,
    readListApi: KomgaReadListApi,
    pageSize: Int,
    libraryIds: List<KomgaLibraryId> = emptyList(),
): List<ReadListContinuation> = coroutineScope {
    val recentlyRead = bookApi.getBookList(
        conditionBuilder = allOfBooks {
            anyOf {
                readStatus { isEqualTo(KomgaReadStatus.READ) }
                readStatus { isEqualTo(KomgaReadStatus.IN_PROGRESS) }
            }
        },
        pageRequest = KomgaPageRequest(size = RECENTLY_READ_BOOKS, sort = KomgaSort.KomgaBooksSort.byReadDateDesc())
    ).content

    val readListIds = recentlyRead
        .map { book -> async { bookApi.getAllReadListsByBook(book.id) } }
        .awaitAll()
        .flatten()
        .map { it.id }
        .distinct()

    val query = KomgaReadListQuery(
        readStatus = listOf(KomgaReadStatus.IN_PROGRESS, KomgaReadStatus.UNREAD),
        libraryIds = libraryIds.ifEmpty { null },
    )
    readListIds
        .map { readListId ->
            async {
                readListApi.getBooksForReadList(readListId, query, KomgaPageRequest(size = 1))
                    .content.firstOrNull()
                    ?.let { ReadListContinuation(it, readListId) }
            }
        }
        .awaitAll()
        .filterNotNull()
        .distinctBy { it.book.id }
        .take(pageSize)
}
