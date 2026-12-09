package app.granger.reader

import app.granger.core.research.ArticleText
import app.granger.core.speech.Block
import app.granger.core.speech.BlockKind
import app.granger.core.speech.ReadAddress
import app.granger.core.speech.ReadChapter
import app.granger.core.speech.ReadSource
import app.granger.core.speech.ReadSourceKey
import app.granger.core.speech.Utterance
import app.granger.core.speech.UtteranceKind
import app.granger.core.speech.Utterances
import app.granger.core.zim.ZimArchive
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** A section in a wiki page's Contents: its title, and the block ([BlockRef]'s id and prefix) its heading is in. */
data class ArticleSection(val title: String, val blockId: String, val prefix: String)

/**
 * An article as the voice reads it: the ZIM entry's HTML through [ArticleText]'s rules, split into sentences once and
 * kept. It never touches the WebView, so the player can reopen it after process death and the reader can start the
 * voice at any block the page names. Shared since Plan I5 Task 8: the iPhone reads its articles (online and in packs)
 * through the same source.
 */
class ArticleReadSource(
    private val archive: ZimArchive,
    val packId: String,
    val path: String,
    override val title: String,
    private val io: CoroutineDispatcher = app.granger.screens.ioDispatcher,
    /** Plan G24: the pack's language when the caller has it from the catalog; else the ZIM's own ([languageOf]). */
    private val packLanguage: String? = null,
) : ReadSource {
    override val key: String = ReadSourceKey.article(packId, path)

    /**
     * Plan G24: the pack's language (the catalog's when given, else the ZIM's `Language`, "spa" → "es"; an online
     * Wikipedia's is its wiki's). A pack in several languages says nothing, and the voice guesses from the text.
     */
    override suspend fun language(): String? = languageOf(packLanguage ?: runCatching { archive.metadata.language }.getOrNull())
    private val lock = Mutex()
    private var loaded: List<Utterance>? = null
    private var sections: List<Section> = emptyList()

    /** A section the Chapters sheet lists: its title and the index of its first utterance. */
    private class Section(val title: String, val start: Int)

    /**
     * Plan LB3 design 7: the following pages of a textbook, appended as the voice reaches the end of what it has, so
     * Listen carries on into the next page as a book reads on into its next chapter. Their addresses name their pages.
     */
    private val continued = ArrayList<Utterance>()
    private var lastPage: String = path
    private var ended = false

    /** This page's utterances and the following pages' read so far. */
    private suspend fun all(): List<Utterance> {
        val own = own()
        return lock.withLock { if (continued.isEmpty()) own else own + continued }
    }

    /** Appends the next page of the textbook; false at the end of the book, or for a page in none. */
    private suspend fun extend(): Boolean {
        val pages = app.granger.core.library.TextbookPages.shared ?: return false
        if (ended || !app.granger.core.library.TextbookPaths.isTextbookPath(path)) return false
        val from = lock.withLock { lastPage }
        val next = withContext(io) { pages.nextPage(packId, from) }
        if (next == null) {
            ended = true
            return false
        }
        val item = withContext(io) { pages.item(packId, next) }
        val blocks = item?.let { blocksOf(decode(it.bytes, it.mimeType)).second }.orEmpty()
        val list = Utterances.fromBlocks(blocks) { blockId, n -> ReadAddress.Article(packId, next, blockId, n) }
        lock.withLock {
            continued += list
            lastPage = next
        }
        return true
    }

    private fun blocksOf(html: String): Pair<List<app.granger.core.research.ArticleBlock>, List<Block>> {
        val article = ArticleText.blocks(html)
        return article to article.map {
            Block(
                it.id,
                when {
                    it.isHeading -> BlockKind.HEADING
                    it.isCode -> BlockKind.CODE
                    it.isListItem -> BlockKind.LIST_ITEM
                    else -> BlockKind.PARAGRAPH
                },
                it.text,
            )
        }
    }

    /** This page's utterances, read once. */
    private suspend fun own(): List<Utterance> = lock.withLock {
        loaded ?: withContext(io) {
            // A textbook's page (Plan LB3) is read as the reader shows it, not as the pack's stub at that path.
            val item = app.granger.core.library.TextbookPages.shared?.item(packId, path) ?: archive.read(path)
            val html = item?.let { decode(it.bytes, it.mimeType) }.orEmpty()
            val (article, blocks) = blocksOf(html)
            val list = Utterances.fromBlocks(blocks) { blockId, n -> ReadAddress.Article(packId, path, blockId, n) }
            sections = sectionsOf(list, article.filter { it.isHeading }.associate { it.id to (it.tag[1] - '0') })
            list
        }.also { loaded = it }
    }

    /**
     * An article's chapters are its top-level sections: the headings of the highest level under the title (on
     * Wikipedia the h2s; their h3s stay inside them). What comes before the first one (the lead) is a section of its
     * own under the article's title. An article without such headings has no sections: it is read as one.
     */
    private fun sectionsOf(list: List<Utterance>, levels: Map<String, Int>): List<Section> {
        val headings = list.withIndex().filter { (_, u) -> u.kind == UtteranceKind.HEADING && u.text != title }
            .mapNotNull { (i, u) -> levels[(u.address as ReadAddress.Article).blockId]?.let { Triple(i, u, it) } }
        val top = headings.minOfOrNull { it.third } ?: return emptyList()
        val out = headings.filter { it.third == top }.map { (i, u, _) -> Section(u.text, i) }
        return if (out.first().start > 0) listOf(Section(title, 0)) + out else out
    }

    override suspend fun sectionTitle(at: ReadAddress): String? {
        val list = all()
        val i = indexOf(list, at) ?: return null
        val heading = list.subList(0, i + 1).lastOrNull { it.kind == UtteranceKind.HEADING } ?: return null
        return heading.text.takeIf { it != title }
    }

    override suspend fun utterances(from: ReadAddress?, limit: Int): List<Utterance> {
        var list = all()
        val start = if (from == null) 0 else indexOf(list, from) ?: return emptyList()
        // A textbook's page runs on into its next pages (a few at a time: some are a heading and a line).
        var more = 0
        while (start + limit > list.size && more < MAX_PAGES_AHEAD && extend()) {
            list = all()
            more++
        }
        return list.subList(start, minOf(list.size, start + limit))
    }

    override suspend fun locate(address: ReadAddress): ReadAddress? {
        val list = all()
        return indexOf(list, address)?.let { list[it].address }
    }

    /**
     * The reader's Contents (Plan U3c Decision 4): the same sections the voice lists as chapters, each with the block
     * its heading is in (the heading's own id where it has one, else `g<n>`), so the page can jump to it.
     */
    suspend fun contents(): List<ArticleSection> {
        val list = all()
        return sections.map { s ->
            val u = list[s.start]
            ArticleSection(s.title, (u.address as ReadAddress.Article).blockId, u.text.take(40))
        }
    }

    override suspend fun chapters(): List<ReadChapter> { all(); return sections.map { ReadChapter(it.title) } }

    override suspend fun chapterStart(index: Int): ReadAddress? {
        val list = all()
        return sections.getOrNull(index)?.let { list[it.start].address }
    }

    override suspend fun chapterAt(at: ReadAddress): Int? {
        val i = indexOf(all(), at) ?: return null
        return sections.indexOfLast { it.start <= i }.takeIf { it >= 0 }
    }

    override suspend fun compare(a: ReadAddress, b: ReadAddress): Int? {
        val list = all()
        val i = indexOf(list, a) ?: return null
        val j = indexOf(list, b) ?: return null
        return i.compareTo(j)
    }

    /** The first utterance of the whole article, or null for an article with no readable text. */
    suspend fun firstAddress(): ReadAddress.Article? = own().firstOrNull()?.address as? ReadAddress.Article

    /**
     * The sentence at [offset] (a folded character offset) into block [blockId], or the block's first sentence; a
     * block the article doesn't have gives null.
     */
    suspend fun addressAt(blockId: String, offset: Int? = null): ReadAddress.Article? {
        val inBlock = own().filter { (it.address as ReadAddress.Article).blockId == blockId }
        if (inBlock.isEmpty()) return null
        val picked = if (offset == null) inBlock.first() else inBlock.lastOrNull { it.start <= offset } ?: inBlock.first()
        return picked.address as ReadAddress.Article
    }

    /** The utterance at [address], or the first of its block when the sentence index is out of range; null when the block is gone. */
    private fun indexOf(list: List<Utterance>, address: ReadAddress): Int? {
        val a = address as? ReadAddress.Article ?: return null
        val exact = list.indexOfFirst { it.address == a }
        if (exact >= 0) return exact
        return list.indexOfFirst { (it.address as ReadAddress.Article).let { b -> b.blockId == a.blockId && b.path == a.path } }.takeIf { it >= 0 }
    }

    companion object {
        /** How many following pages one call for more utterances may read ahead (Plan LB3). */
        private const val MAX_PAGES_AHEAD = 3

        /** A page's bytes as text, in the charset its MIME type names (UTF-8 when it names none or one the phone lacks). */
        fun decode(bytes: ByteArray, mimeType: String): String = decodeHtml(bytes, mimeType)
    }
}

/** [bytes] in the charset [mimeType] names, else UTF-8: Android's `Charset.forName`, the iPhone's UTF-8 or Latin-1. */
internal expect fun decodeHtml(bytes: ByteArray, mimeType: String): String

/** One language from a pack's code ("spa", "en", "eng,spa"): its primary subtag, or null for none or several (Plan G24). */
internal fun languageOf(code: String?): String? =
    app.granger.core.catalog.Languages.codes(code.orEmpty()).singleOrNull()
