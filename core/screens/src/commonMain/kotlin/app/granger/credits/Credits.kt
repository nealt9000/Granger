package app.granger.credits

import app.granger.core.catalog.BookEntry
import app.granger.core.catalog.Catalog
import app.granger.core.catalog.ModelEntry
import app.granger.core.catalog.PackEntry
import app.granger.core.catalog.VoiceEntry
import app.granger.core.downloads.DownloadRecord
import app.granger.core.downloads.DownloadState
import app.granger.core.downloads.ItemKind
import app.granger.core.library.Book
import app.granger.core.library.BookOrigin
import app.granger.core.library.Pack
import app.granger.core.library.PackStatus
import app.granger.core.library.onShelf
import app.granger.library.catalogEntryOf

/**
 * What's installed on this phone, with where each item came from and on what terms (GRA-206): Settings → About →
 * Sources and licences on Android and iPhone, and later the buyer card (STORE-016). Every word comes from the catalog
 * or the download record; nothing is filled in by guesswork. A null [CreditItem.source] or a blank
 * [CreditItem.licence] means it isn't known, and the screen says so.
 */
enum class CreditSection { PACKS, BOOKS, MODELS, VOICES }

data class CreditItem(
    val id: String,
    val title: String,
    /** Who provides the file: a name ("Kiwix", "Granger Classics"), never a sentence; null when not known. */
    val source: String?,
    /** Who to credit: an author, "© OpenStreetMap contributors", a voice's attribution; blank when the data names none. */
    val credit: String,
    /** The licence as the catalog states it; blank when nothing states one. */
    val licence: String,
    /** The text of [licence] on the web; null when it names no single licence with a page of its own. */
    val licenceUrl: String?,
)

data class CreditGroup(val section: CreditSection, val items: List<CreditItem>)

/** The installed packs, books, models and voices, one group each in that order; an empty group is left out. */
fun installedCredits(
    catalog: Catalog?,
    records: List<DownloadRecord>,
    packs: List<Pack>,
    books: List<Book>,
): List<CreditGroup> {
    val installed = records.filter { it.state == DownloadState.INSTALLED }
    fun groupOf(section: CreditSection, items: List<CreditItem>) =
        CreditGroup(section, items.distinctBy { it.id }.sortedBy { it.title.lowercase() })
    return listOf(
        groupOf(CreditSection.PACKS, packs.filter { it.status != PackStatus.MISSING }.map { packCredit(it, catalog, installed) }),
        // A Kiwix pack's own books (and a PDF's pages) are covered by the pack; the reader's own imports aren't ours to credit.
        groupOf(
            CreditSection.BOOKS,
            books.filter { it.onShelf && it.status == PackStatus.OK && (it.origin == BookOrigin.GRANGER || it.origin == BookOrigin.ARCHIVE_ORG) }
                .map { bookCredit(it, catalog) },
        ),
        groupOf(CreditSection.MODELS, installed.filter { it.kind == ItemKind.MODEL }.map { modelCredit(it, catalog) }),
        groupOf(CreditSection.VOICES, installed.filter { it.kind == ItemKind.VOICE }.map { voiceCredit(it, catalog) }),
    ).filter { it.items.isNotEmpty() }
}

private const val OSM_CREDIT = "© OpenStreetMap contributors"

private fun packCredit(pack: Pack, catalog: Catalog?, installed: List<DownloadRecord>): CreditItem {
    // By its ZIM or name, else by the download that saved this file (an older snapshot of a renamed pack).
    val entry: PackEntry? = catalogEntryOf(pack, catalog)
        ?: installed.firstOrNull { it.kind == ItemKind.PACK && it.filePath == pack.filePath }?.let { catalog?.item(it.itemId) as? PackEntry }
    val licence = entry?.license.orEmpty()
    return CreditItem(
        id = pack.id,
        title = entry?.title ?: pack.title,
        source = entry?.let { it.provider.ifBlank { sourceName(it.urls.firstOrNull()) } },
        credit = if (pack.name.startsWith("maps_")) OSM_CREDIT else "",
        licence = licence,
        licenceUrl = licenceUrl(licence),
    )
}

private fun bookCredit(book: Book, catalog: Catalog?): CreditItem {
    val entry = if (book.origin == BookOrigin.GRANGER) catalog?.item(book.sourceRef) as? BookEntry else null
    val set = entry?.bookSet?.takeIf { it.isNotEmpty() }?.let { catalog?.bookSet(it) }
    val licence = entry?.license?.ifBlank { set?.license }.orEmpty()
    return CreditItem(
        id = book.id,
        title = book.title,
        source = when {
            // An archive.org item's own licence tag is the uploader's word, so none is repeated here.
            book.origin == BookOrigin.ARCHIVE_ORG -> "Internet Archive"
            set != null -> set.provider.ifBlank { null }
            entry?.collection == "granger-classics" -> "Granger Classics"
            entry?.collection == "clasicos-granger" -> "Clásicos Granger"
            else -> null
        },
        credit = listOf(book.author, book.translator).filter { it.isNotBlank() }.joinToString("; "),
        licence = licence,
        licenceUrl = licenceUrl(licence),
    )
}

private fun modelCredit(record: DownloadRecord, catalog: Catalog?): CreditItem {
    val entry = catalog?.item(record.itemId) as? ModelEntry
    val licence = entry?.license.orEmpty()
    return CreditItem(
        id = record.itemId,
        title = entry?.title ?: record.title,
        source = sourceName(entry?.url ?: record.urls.firstOrNull()),
        credit = "",
        licence = licence,
        licenceUrl = licenceUrl(licence),
    )
}

private fun voiceCredit(record: DownloadRecord, catalog: Catalog?): CreditItem {
    val entry = catalog?.item(record.itemId) as? VoiceEntry
    val licence = entry?.license.orEmpty()
    return CreditItem(
        id = record.itemId,
        title = entry?.title ?: record.title,
        source = sourceName(entry?.url ?: record.urls.firstOrNull()),
        credit = entry?.attribution.orEmpty(),
        licence = licence,
        licenceUrl = licenceUrl(licence),
    )
}

/** The host a file is downloaded from, by the name people know it by; null for no web address. */
internal fun sourceName(url: String?): String? {
    val host = url?.substringAfter("://", "")?.substringBefore('/')?.removePrefix("www.").orEmpty()
    return when (host) {
        "" -> null
        "download.kiwix.org" -> "Kiwix"
        "huggingface.co" -> "Hugging Face (" + url!!.substringAfter("huggingface.co/").substringBefore('/') + ")"
        "github.com" -> "GitHub (" + url!!.substringAfter("github.com/").split('/').take(2).joinToString("/") + ")"
        else -> host
    }
}

private val CC = Regex("""^CC (BY(?:-NC)?(?:-SA|-ND)?) (\d\.\d)( UK)?""")

/**
 * The page of the licence a catalog string names, or null. A string that names several ("Mixed…", "per project", one
 * licence for old files and another for new) gets none, as does a licence with no version and plain public domain,
 * which is not a licence.
 */
fun licenceUrl(licence: String): String? {
    if (licence.startsWith("Mixed") || "mixed" in licence || "per project" in licence) return null
    if (Regex("""\bCC BY""").findAll(licence).count() > 1) return null
    CC.find(licence)?.let { m ->
        val (kind, version, uk) = m.destructured
        return "https://creativecommons.org/licenses/${kind.lowercase()}/$version/" + if (uk.isEmpty()) "" else "uk/"
    }
    return when {
        licence.startsWith("CC0 1.0") -> "https://creativecommons.org/publicdomain/zero/1.0/"
        licence == "ODbL 1.0" -> "https://opendatacommons.org/licenses/odbl/1-0/"
        licence == "GFDL 1.2" -> "https://www.gnu.org/licenses/old-licenses/fdl-1.2.html"
        licence == "GFDL 1.3" || licence == "GFDL 1.3 or later" -> "https://www.gnu.org/licenses/fdl-1.3.html"
        licence == "Apache-2.0" -> "https://www.apache.org/licenses/LICENSE-2.0"
        licence == "MIT" -> "https://opensource.org/license/mit"
        licence == "OGL v3.0" -> "https://www.nationalarchives.gov.uk/doc/open-government-licence/version/3/"
        licence.startsWith("Unlicense") || licence == "Public domain (Unlicense)" -> "https://unlicense.org/"
        licence.startsWith("PSF License v2") -> "https://docs.python.org/3/license.html"
        licence.endsWith("Project Gutenberg License") -> "https://www.gutenberg.org/policy/license.html"
        else -> null
    }
}
