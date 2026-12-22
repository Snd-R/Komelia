package snd.komelia.ui.home

import snd.komelia.homefilters.BooksHomeScreenFilter
import snd.komelia.homefilters.HomeScreenFilter
import snd.komelia.homefilters.SeriesHomeScreenFilter
import snd.komelia.komga.api.model.KomeliaBook
import snd.komelia.komga.api.model.KomeliaSeries
import snd.komga.client.book.KomgaBookId
import snd.komga.client.readlist.KomgaReadListId

sealed interface HomeFilterData {
    val filter: HomeScreenFilter
}

data class SeriesFilterData(
    val series: List<KomeliaSeries>,
    override val filter: SeriesHomeScreenFilter,
) : HomeFilterData

data class BookFilterData(
    val books: List<KomeliaBook>,
    override val filter: BooksHomeScreenFilter,
    /** read list to use as reading context when a book of this filter is opened */
    val readListContext: Map<KomgaBookId, KomgaReadListId> = emptyMap(),
) : HomeFilterData
