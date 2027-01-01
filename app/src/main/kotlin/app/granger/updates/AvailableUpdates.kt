package app.granger.updates

import app.granger.core.catalog.CatalogSource
import app.granger.core.downloads.Downloads
import app.granger.core.library.Bookshelf
import app.granger.core.library.Library
import app.granger.sources.PackUpdate
import app.granger.sources.PackUpdates
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn

/** What's on the phone and out of date, as it changes: Home's card, the Updates screen and the daily check. */
class AvailableUpdates(
    private val catalog: CatalogSource,
    downloads: Downloads,
    library: Library,
    bookshelf: Bookshelf,
    /** The app's folder on each mounted volume, internal first. Blocking. */
    private val roots: () -> List<String>,
    private val preferredRoot: () -> String?,
    io: CoroutineDispatcher = Dispatchers.IO,
) {
    val flow: Flow<List<PackUpdate>> = combine(catalog.state, downloads.records, library.packs, bookshelf.books) { c, records, packs, books ->
        PackUpdates.of(c.catalog, records, packs, books, roots(), preferredRoot())
    }.distinctUntilChanged().flowOn(io)

    /** The list now, from the cached catalog; loads it first on a cold start. */
    suspend fun now(): List<PackUpdate> {
        catalog.load()
        return flow.first()
    }
}
