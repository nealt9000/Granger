package app.granger.core.library

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import app.granger.core.research.SourceKind
import app.granger.core.zim.ZimArchive

enum class PackStatus {
    OK,
    /** The file is gone (deleted, or its SD card is out). Bookmarks are kept for when it returns. */
    MISSING,
    /** The file is there but libzim can't open it. */
    CORRUPT,
}

/** An installed ZIM pack. [id] is the ZIM's UUID, or `file:<path>` for a file that never opened. */
@Entity(tableName = "packs")
data class Pack(
    @PrimaryKey val id: String,
    val filePath: String,
    val title: String,
    val description: String,
    val language: String,
    val date: String,
    val sizeBytes: Long,
    val hasFulltextIndex: Boolean,
    val status: PackStatus,
    val addedAt: Long,
    /** The ZIM's `Name` metadata, shared by every snapshot of the same content; blank if unknown. */
    @ColumnInfo(defaultValue = "") val name: String = "",
    /**
     * The ZIM's `Scraper` metadata, the tool that made it (Plan KB Decision 3); null until the pack is next read (a
     * row from before version 15), blank when the ZIM doesn't say. It tells a bundle of books ([bookSource]).
     */
    val scraper: String? = null,
    /**
     * What makes a Kiwix website a book collection (Plan KB2, version 16): the absolute path of its verified `.gbooks`
     * manifest, [BOOK_FILES] when it's a pure container of PDFs and EPUBs with no manifest (its files are listed by
     * name), or null. Kept in step with the installed manifests by [BookManifests]; a refresh keeps it for the same file.
     */
    val bookManifest: String? = null,
) {
    companion object {
        /** [bookManifest] for a pack listed by its files' names, with no manifest (Plan KB2 Task 2.2). */
        const val BOOK_FILES = "files"

        /** A pack opened from the `.zim` at [filePath] ([sizeBytes] long). Android has a `File` overload (`PackFiles.kt`). */
        fun from(archive: ZimArchive, filePath: String, sizeBytes: Long, addedAt: Long) = Pack(
            id = archive.uuid,
            filePath = filePath,
            // A Gutenberg pack is named for its subject, not "Project Gutenberg Library" (Plan GB).
            title = if (GutenbergNames.isGutenberg(archive.metadata.name)) {
                GutenbergNames.packTitle(archive.metadata.name, archive.metadata.description)
            } else {
                archive.metadata.title
            },
            description = archive.metadata.description,
            language = archive.metadata.language,
            date = archive.metadata.date,
            sizeBytes = sizeBytes,
            hasFulltextIndex = archive.hasFulltextIndex,
            status = PackStatus.OK,
            addedAt = addedAt,
            name = archive.metadata.name,
            scraper = archive.metadata.scraper,
        )

        fun unreadable(filePath: String, sizeBytes: Long, addedAt: Long) = Pack(
            id = "file:$filePath",
            filePath = filePath,
            title = filePath.substringAfterLast('/').substringBeforeLast('.'),
            description = "",
            language = "",
            date = "",
            sizeBytes = sizeBytes,
            hasFulltextIndex = false,
            status = PackStatus.CORRUPT,
            addedAt = addedAt,
        )
    }
}

@Entity(tableName = "bookmarks", primaryKeys = ["packId", "path"])
data class Bookmark(val packId: String, val path: String, val title: String, val createdAt: Long)

@Entity(tableName = "reading_positions", primaryKeys = ["packId", "path"])
data class ReadingPosition(val packId: String, val path: String, val scrollFraction: Float, val updatedAt: Long)

/** A kind of media the library files packs under. The four built-ins are seeded; [sortOrder] orders the toolbar. */
@Entity(tableName = "media_types")
data class MediaType(@PrimaryKey val id: String, val name: String, val builtIn: Boolean, val sortOrder: Int)

/**
 * A named group of packs within a [MediaType]. [defaultKey] is the filing key for collections the app made
 * (`"wikipedia"`, `"other"`, ...); null for ones the user created. [parentId] is the folder it sits in (the app-made
 * Kiwix folder, `c:kiwix`, since version 10); null at the top of its media type. Folders go one level deep.
 */
@Entity(tableName = "collections", indices = [Index(value = ["defaultKey"], unique = true)])
data class ShelfCollection(
    @PrimaryKey val id: String,
    val name: String,
    val mediaTypeId: String,
    val userCreated: Boolean,
    val defaultKey: String?,
    val parentId: String? = null,
)

/**
 * Files a pack or a book in a collection. [packKey] is `Pack.name` if not blank, else `Pack.id`; for a book it is
 * `Book.id`. [userSet] marks a manual move.
 */
@Entity(tableName = "placements")
data class Placement(@PrimaryKey val packKey: String, val collectionId: String, val userSet: Boolean)

/** An open article in the reader; [onRail] tabs show in the side rail. */
@Entity(tableName = "reading_tabs")
data class ReadingTab(
    @PrimaryKey(autoGenerate = true) val id: Long,
    val packId: String,
    val path: String,
    val title: String,
    val openedAt: Long,
    val onRail: Boolean,
    /**
     * The paths shown in this tab, oldest first and `\n`-joined, at most [MAX_BACK_STACK]; the last is the current
     * page. Back in the reader falls back on it when the WebView's own history is gone. Empty for a tab from before
     * version 9 until its first page is shown.
     */
    @ColumnInfo(defaultValue = "''") val backStack: String = "",
)

/** A rail item pinned to the top of the rail's list. [key] is the item's kind and id: `tab:12`, `search:holst`, `chat:3`, `play:<key>`. */
@Entity(tableName = "rail_pins")
data class RailPin(@PrimaryKey val key: String, val pinnedAt: Long)

/** An article that was opened, one row per article. */
@Entity(tableName = "history", primaryKeys = ["packId", "path"], indices = [Index("openedAt")])
data class HistoryEntry(val packId: String, val path: String, val title: String, val openedAt: Long)

@Entity(tableName = "recent_searches")
data class RecentSearch(@PrimaryKey val query: String, val searchedAt: Long)

/** What a book file is; the reader, the inspector and the index each pick their path by it. */
/**
 * A book's file kind. [TEXTBOOK] (Plan LB3) has no file: it's a book made of a Kiwix pack's pages (a LibreTexts
 * textbook), read in the article reader; its row's `filePath` is empty and its `sizeBytes` holds its page count.
 */
enum class BookFormat { EPUB, PDF, TEXTBOOK }

/** A [BookFormat.TEXTBOOK]'s number of pages; null for a book with a file. */
val Book.pageCount: Int? get() = if (format == BookFormat.TEXTBOOK) sizeBytes.toInt() else null

/**
 * An e-book on the shelf. [sourceRef] is the catalog id, the import's sha256, the archive.org identifier (with `#pdf`
 * for an item's PDF beside its text), or `<zimId>/<path>` for a pack document.
 */
@Entity(tableName = "books")
data class Book(
    @PrimaryKey val id: String,
    val origin: BookOrigin,
    val sourceRef: String,
    val filePath: String,
    val title: String,
    val author: String,
    val translator: String,
    val date: String,
    val language: String,
    /** `"; "`-joined. */
    val subjects: String,
    val description: String,
    val coverPath: String?,
    val sizeBytes: Long,
    val status: PackStatus,
    /** When the text was last put into the `book_text` index; null if not indexed. */
    val indexedAt: Long?,
    val addedAt: Long,
    val format: BookFormat = BookFormat.EPUB,
    /** False for a PDF found at indexing to have no text layer (a scan); nothing of it is in the index. */
    val searchable: Boolean = true,
    /**
     * A Kiwix book's section in its collection, from its pack's manifest (Plan KB2, version 16): blank for the items
     * before the first section, null for every other book.
     */
    val groupName: String? = null,
    /** Its place in its collection's own order (the manifest's `ord`); null outside a manifest. */
    val ord: Int? = null,
    /**
     * The work this file is a part of: the manifest's `work_key` for parts with no whole file, or the whole file's key
     * (`part_of`) for a part of one. Rows sharing it show as one row with parts. Null for a book on its own.
     */
    val workKey: String? = null,
    /** The work's title, for parts with no whole file; null otherwise. */
    val workTitle: String? = null,
    /** Which part this is, from 1; null when it isn't a numbered part. */
    val partNo: Int? = null,
    /**
     * A pack book the reader removed (Plan KB2 Task 4.3, version 16): its copy is gone and it's off the shelves until
     * "Show removed" or opening it brings it back; its place and marks are kept. Always false for any other book.
     */
    @ColumnInfo(defaultValue = "0") val hidden: Boolean = false,
    /**
     * Every installed pack that lists this pack book, by ZIM name, `\n`-joined (Plan KB2 Task 4.7, version 16): the book
     * is in each one's collection, though it's one row filed by its [sourceRef]'s pack. Null for any other book.
     */
    val memberOf: String? = null,
    /**
     * A pack book held without its pack (Plan BK, version 18): [Loose.SAVED] when it was read online and its file is in
     * Saved for now, [Loose.KEPT] when it was kept on its own. A pack's sync leaves such a row (and its file) alone when
     * the pack isn't installed, and removing the pack spares a kept one. Null for every other book.
     */
    val loose: String? = null,
)

/** The values of [Book.loose] (Plan BK). */
object Loose {
    const val SAVED = "saved"
    const val KEPT = "kept"
}

/** Where the reader left off in a book. [locatorJson] is opaque to the library. */
@Entity(tableName = "book_positions")
data class BookPosition(
    @PrimaryKey val bookId: String,
    val locatorJson: String,
    val totalProgression: Double,
    val chapterTitle: String,
    val updatedAt: Long,
)

enum class MarkKind { BOOKMARK, HIGHLIGHT }

/** A bookmark or highlight. [color] is "yellow", "green", "blue" or "pink"; blank for bookmarks. */
@Entity(tableName = "book_marks", indices = [Index("bookId")])
data class BookAnnotation(
    @PrimaryKey(autoGenerate = true) val id: Long,
    val bookId: String,
    val kind: MarkKind,
    val locatorJson: String,
    val text: String,
    val color: String,
    val note: String,
    val createdAt: Long,
    val updatedAt: Long,
)

/**
 * A searchable slice of a book. Its [id] is the `docid` of the matching `book_text` row. AUTOINCREMENT means ids
 * are never reused: contentless FTS4 rows can't be deleted, so a reused id would match stale text.
 */
@Entity(tableName = "book_chunks", indices = [Index("bookId")])
data class BookChunk(
    @PrimaryKey(autoGenerate = true) val id: Long,
    val bookId: String,
    val href: String,
    val ordinal: Int,
    val progression: Double,
)

/** [FAILED] is the model's failure; [SEARCH_FAILED] is the library search or its storage. */
enum class TurnOutcome { PENDING, ANSWERED, DECLINED, UNVERIFIED, FAILED, INTERRUPTED, SEARCH_FAILED }

/** A kept Research conversation. */
@Entity(tableName = "research_chats")
data class ResearchChat(
    @PrimaryKey(autoGenerate = true) val id: Long,
    val title: String,
    val createdAt: Long,
    val updatedAt: Long,
)

/**
 * One question and its answer in a chat. [keywords] is `"; "`-joined; blank when there are none. [usedLarge],
 * [askedDeeper], [guessLarge] and [guessFellBack] were for Think deeper and the large model, both since removed
 * (Plan R5 Task 8); the columns stay, so the schema is unchanged, and are written false.
 */
@Entity(tableName = "research_turns", indices = [Index("chatId")])
data class ResearchTurn(
    @PrimaryKey(autoGenerate = true) val id: Long,
    val chatId: Long,
    val question: String,
    val outcome: TurnOutcome,
    val answer: String,
    val medical: Boolean,
    val usedLarge: Boolean,
    val askedDeeper: Boolean,
    val keywords: String,
    val createdAt: Long,
    /** The model's own best guess after a decline; blank until asked. */
    @ColumnInfo(defaultValue = "''") val guess: String = "",
    @ColumnInfo(defaultValue = "0") val guessLarge: Boolean = false,
    @ColumnInfo(defaultValue = "0") val guessFellBack: Boolean = false,
)

enum class PassageRole {
    /** The numbered passages given to the model, in order. */
    SHOWN,
    /** The ranked passages after the shown ones, not given to the model. */
    CANDIDATE,
}

/** A cited or candidate passage of a turn. [ordinal] orders them within the turn, shown ones first. */
@Entity(tableName = "research_passages", primaryKeys = ["turnId", "ordinal"])
data class ResearchPassage(
    val turnId: Long,
    val ordinal: Int,
    val role: PassageRole,
    val kind: SourceKind,
    val sourceId: String,
    val sourceTitle: String,
    val packTitle: String,
    val location: String,
    val anchor: String?,
    val progression: Double,
    val heading: String,
    val text: String,
    val author: String,
    val date: String,
    val subjects: String,
    val collection: String,
)

/** What a Home feed draws (Plan H2, spec §5). Stored by name; a later kind (project 4's digest) is a new name. */
enum class FeedKind { RANDOM, ON_THIS_DAY, SEARCH }

/**
 * A Home feed: one [kind] of thing over a [scope] (`library`, `pack:<zimName>`, `family:<family>`, `collection:<id>`,
 * `music`, `audiobooks`; the app parses it), with a [query] for Search. [ordinal] is its place on Home.
 */
@Entity(tableName = "home_feeds")
data class HomeFeed(
    @PrimaryKey(autoGenerate = true) val id: Long,
    val scope: String,
    val kind: FeedKind,
    val query: String,
    val ordinal: Int,
    val addedAt: Long,
)

/** A feed's cards for one day ([day] is an ISO date), as the app's JSON; redrawn when the day changes. */
@Entity(tableName = "home_draws")
data class HomeDraw(@PrimaryKey val feedId: Long, val day: String, val cardsJson: String)
