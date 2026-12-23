package app.granger.readiness

import app.granger.core.library.Book
import app.granger.core.library.isPackBook
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem

/**
 * What the packs' books take beside their packs: a book is copied out of its pack the first time it's opened, and a
 * book kept without its pack is a file of its own. [Book.sizeBytes] can't say, as it's the listed size until then.
 */
object CopiedBooks {
    /**
     * The bytes on the disk of each pack book with a file there, by book id. Each folder is listed once and only the
     * files in it are measured: a pack lists thousands of books and few are ever opened. Reads the disk.
     */
    fun bytes(books: List<Book>): Map<String, Long> {
        val out = HashMap<String, Long>()
        for ((folder, inFolder) in books.filter { it.origin.isPackBook && it.filePath.isNotEmpty() }.groupBy { Path(it.filePath).parent }) {
            if (folder == null) continue
            val names = runCatching { SystemFileSystem.list(folder).mapTo(HashSet()) { it.name } }.getOrNull() ?: continue
            for (book in inFolder) {
                val name = Path(book.filePath).name
                // A PDF read as an ebook (`x.pdf.epub`) keeps its original pages beside it (`x.pdf`).
                val files = listOfNotNull(name, name.removeSuffix(".epub").takeIf { it != name && it.endsWith(".pdf", ignoreCase = true) })
                val size = files.filter { it in names }.sumOf { sizeOf(Path(folder, it)) }
                if (size > 0) out[book.id] = size
            }
        }
        return out
    }

    private fun sizeOf(file: Path): Long =
        runCatching { SystemFileSystem.metadataOrNull(file) }.getOrNull()?.takeIf { it.isRegularFile }?.size ?: 0L
}
