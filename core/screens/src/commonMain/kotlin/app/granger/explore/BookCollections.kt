package app.granger.explore

import app.granger.browse.installedEntry
import app.granger.core.catalog.Catalog
import app.granger.core.downloads.DownloadRecord
import app.granger.core.library.BookOrigin
import app.granger.core.library.Filing
import app.granger.core.library.Book
import app.granger.core.library.Pack
import app.granger.core.library.isBookPack

/**
 * The book collections that can join subjects, by the catalog's own `subjects` (KB2): installed book packs, and Granger
 * books (Classics and book sets). For [collectionsBySubject].
 */
fun collectionMembers(packs: List<Pack>, books: List<Book>, catalog: Catalog?, records: List<DownloadRecord>): List<CollectionMember> {
    val bookSubjects = HashMap<String, List<String>>()
    catalog?.books?.forEach { bookSubjects[it.id] = it.subjects }
    catalog?.bookSets?.forEach { set -> set.books.forEach { bookSubjects[it.id] = it.subjects.ifEmpty { set.subjects } } }
    return packs.filter { it.isBookPack }.mapNotNull { pack ->
        installedEntry(pack, catalog, records)?.subjects?.takeIf { it.isNotEmpty() }?.let {
            val key = Filing.defaultKey(pack)
            CollectionMember("c:$key", Filing.defaultName(key, pack), it, pack = true, language = pack.language)
        }
    } + books.filter { it.origin == BookOrigin.GRANGER }.mapNotNull { book ->
        bookSubjects[book.sourceRef]?.takeIf { it.isNotEmpty() }?.let {
            val key = Filing.defaultKey(book)
            CollectionMember("c:$key", Filing.defaultName(key, book, packs), it, language = book.language)
        }
    }
}
