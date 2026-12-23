package app.granger.ebook

import app.granger.core.speech.ReadAddress
import app.granger.core.speech.ReadChapter
import app.granger.core.speech.ReadSource
import app.granger.core.speech.ReadSourceKey
import app.granger.core.speech.Sentence
import app.granger.core.speech.Sentences
import app.granger.core.speech.Utterance
import app.granger.core.speech.UtteranceKind
import app.granger.core.speech.Utterances
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Link
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.util.Url
import org.readium.r2.shared.util.getOrElse
import org.readium.r2.shared.util.use
import org.readium.r2.shared.publication.services.content.Content
import org.readium.r2.shared.publication.services.content.content

/**
 * A book as the voice reads it: Readium's content iterator walks the text elements from a locator, each element
 * (a paragraph, a heading, a quote) is split into sentences, and every sentence gets a locator of its own (the
 * element's, with the sentence as its text context) that the navigator can decorate and jump to. Footnotes are
 * skipped. Elements are pulled as the voice needs them, so a long book costs nothing up front.
 *
 * Addresses are `book:<id>@<element locator json>:<sentence>`; the element locator is the stable part, the sentence
 * index picks within it.
 */
@OptIn(ExperimentalReadiumApi::class)
class BookReadSource(
    private val publication: Publication,
    val bookId: String,
    override val title: String,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : ReadSource {
    override val key: String = ReadSourceKey.book(bookId)

    /** Plan G24: the book's language from its metadata (`dc:language`); null for none or several, and the voice guesses. */
    override suspend fun language(): String? =
        app.granger.core.catalog.Languages.codes(publication.metadata.languages.joinToString(",")).singleOrNull()

    private val lock = Mutex()
    private var iterator: Content.Iterator? = null
    private var startedAt: String? = null                // the element locator json the iterator was opened at (null: the start)
    private val buffer = ArrayList<Utterance>()
    private var paragraphs = 0
    private var exhausted = false

    // Every sentence locator made so far, by address; kept across reopenings so the reader can decorate any sentence it is told about.
    private val locators = ConcurrentHashMap<ReadAddress, Locator>()

    /**
     * The sentence's own locator, for the navigator: the element's locator with the sentence as its text. An address
     * this source hasn't read yet (the player restored it after process death) is read now from its element.
     */
    suspend fun locatorOf(utterance: Utterance): Locator? {
        locators[utterance.address]?.let { return it }
        val a = utterance.address as? ReadAddress.Book ?: return null
        val element = parse(a.locatorJson) ?: return null
        firstElementAt(element)
        return locators[utterance.address]
    }

    /** Chapter titles from the table of contents by resource path (the first entry for a file wins), for locators that carry none. */
    private val tocTitles: Map<String, String> by lazy {
        val out = LinkedHashMap<String, String>()
        fun walk(links: List<Link>) {
            for (link in links) {
                val t = link.title?.trim().orEmpty()
                if (t.isNotEmpty()) out.putIfAbsent(link.href.toString().substringBefore('#'), t)
                walk(link.children)
            }
        }
        walk(publication.tableOfContents)
        out
    }

    /** A contents entry as a chapter: its title and nesting, its link, and the file it points into ([order] in the reading order, -1 when not in it). */
    private class TocEntry(val title: String, val depth: Int, val href: Url, val fragment: String?, val order: Int)

    /** Where a sentence is in the book, in reading order: its file, its element's progression in the file, the sentence. */
    private data class Place(val order: Int, val progression: Double, val sentence: Int) : Comparable<Place> {
        override fun compareTo(other: Place): Int =
            compareValuesBy(this, other, Place::order, Place::progression, Place::sentence)
    }

    private val orderOf: Map<String, Int> by lazy {
        publication.readingOrder.withIndex().associate { (i, link) -> link.href.toString().substringBefore('#') to i }
    }

    private val toc: List<TocEntry> by lazy {
        val out = ArrayList<TocEntry>()
        fun walk(links: List<Link>, depth: Int) {
            for (link in links) {
                val href = link.href.toString()
                val url = Url(href.substringBefore('#'))
                if (url != null) {
                    out += TocEntry(link.title?.trim().orEmpty(), depth, url, href.substringAfter('#', "").ifEmpty { null }, orderOf[url.toString()] ?: -1)
                }
                walk(link.children, depth + 1)
            }
        }
        walk(publication.tableOfContents, 0)
        out
    }

    // Each entry's first sentence once found; the entries that point at anchors are found a file at a time ([placeAnchors]).
    private val starts = ConcurrentHashMap<Int, ReadAddress.Book>()
    private val placing = Mutex()
    private val placedFiles = HashSet<Int>()             // files by order in the reading order, under [placing]

    override suspend fun chapters(): List<ReadChapter> = toc.map { ReadChapter(it.title, it.depth) }

    /** The entry's first sentence: its file's, or for an entry with an anchor (`c001.xhtml#ch3`), the anchored element's. */
    override suspend fun chapterStart(index: Int): ReadAddress.Book? {
        starts[index]?.let { return it }
        val entry = toc.getOrNull(index) ?: return null
        val link = publication.linkWithHref(entry.href) ?: return null
        val locator = publication.locatorFromLink(link) ?: return null
        if (entry.fragment != null && entry.order >= 0) {
            placeAnchors(entry.order, link, locator)
            starts[index]?.let { return it }
        }
        val at = if (entry.fragment == null) locator else {
            // Readium's content iterator starts at a CSS selector's element; an attribute selector takes any id.
            locator.copy(locations = locator.locations.copy(otherLocations = locator.locations.otherLocations + ("cssSelector" to "[id=\"${entry.fragment}\"]")))
        }
        val found = runCatching { addressAt(at) }.getOrNull() ?: if (entry.fragment != null) addressAt(locator) else null
        return found?.also { starts[index] = it }
    }

    /**
     * Finds the start of every entry anchored in file [order] at once, with two reads of it: its elements as Readium's
     * iterator gives them, and its markup for where the anchors are ([AnchorStarts]). An entry it can't place (nothing
     * readable is left in its file) is left to [chapterStart].
     */
    private suspend fun placeAnchors(order: Int, link: Link, top: Locator) = placing.withLock {
        if (order in placedFiles) return@withLock
        withContext(io) {
            val entries = toc.withIndex().filter { (_, e) -> e.order == order && e.fragment != null }
            val iterator = publication.content(top)?.iterator() ?: return@withContext
            val elements = ArrayList<Content.TextElement>()
            while (iterator.hasNext()) {
                val element = iterator.next()
                if (!element.locator.href.isEquivalent(top.href)) break
                if (isReadable(element)) elements += element as Content.TextElement
            }
            val html = publication.get(link)?.use { it.read().getOrElse { null } }?.decodeToString() ?: return@withContext
            val found = AnchorStarts.of(html, entries.mapNotNull { it.value.fragment }, elements.map { selectorOf(it.locator) })
            for ((i, entry) in entries) {
                val element = found[entry.fragment]?.let(elements::get) ?: continue
                toUtterances(element, paragraph = 0)?.let { starts[i] = it.first().address as ReadAddress.Book }
            }
        }
        placedFiles += order
    }

    /**
     * The entry [at] is in: the last one (in reading order) that starts at or before it. An entry for a whole file
     * starts at the file's top; one with an anchor where the anchored element is, so a book in one file with
     * anchored chapters still has chapters. Of entries starting at the same place, the last (the deepest) wins.
     */
    override suspend fun chapterAt(at: ReadAddress): Int? {
        val here = placeOf(at) ?: return null
        val byFile = toc.indices.filter { toc[it].order in 0..here.order }.groupBy { toc[it].order }
        for (order in byFile.keys.sortedDescending()) {
            var best: Int? = null
            var bestPlace: Place? = null
            for (i in byFile.getValue(order)) {
                val p = entryPlace(i) ?: continue
                if (p <= here && (bestPlace == null || p >= bestPlace)) { best = i; bestPlace = p }
            }
            if (best != null) return best
        }
        return null
    }

    override suspend fun compare(a: ReadAddress, b: ReadAddress): Int? {
        val pa = placeOf(a) ?: return null
        val pb = placeOf(b) ?: return null
        return pa.compareTo(pb)
    }

    private suspend fun entryPlace(index: Int): Place? {
        val entry = toc[index]
        if (entry.order < 0) return null
        if (entry.fragment == null) return Place(entry.order, 0.0, 0)
        val start = chapterStart(index) ?: return null
        return placeOf(start)
    }

    private fun placeOf(at: ReadAddress): Place? {
        val a = at as? ReadAddress.Book ?: return null
        val locator = parse(a.locatorJson) ?: return null
        val order = orderOf[locator.href.toString().substringBefore('#')] ?: return null
        return Place(order, locator.locations.progression ?: 0.0, a.sentence)
    }

    override suspend fun sectionTitle(at: ReadAddress): String? {
        val a = at as? ReadAddress.Book ?: return null
        val locator = parse(a.locatorJson) ?: return null
        val own = locator.title?.takeIf { it.isNotBlank() && it != title }
        return own ?: tocTitles[locator.href.toString().substringBefore('#')]?.takeIf { it != title }
    }

    override suspend fun utterances(from: ReadAddress?, limit: Int): List<Utterance> = lock.withLock {
        val a = from as? ReadAddress.Book
        var start = if (a == null) 0 else buffer.indexOfFirst { it.address == a }
        if (iterator == null || start < 0 || (a == null && startedAt != null)) {
            // Not in what we have: reopen the iterator at the address (or the start) and read from there.
            val locator = a?.let { parse(it.locatorJson) ?: return@withLock emptyList() }
            reset(locator, a?.locatorJson)
            start = 0
            if (a != null) {
                // The iterator usually opens on the element itself; when it opens earlier, read on until the
                // sentence turns up (bounded), rather than restart the voice from wherever the iterator began.
                fill(limit + a.sentence + 1)
                while (buffer.none { it.address == a } && !exhausted && buffer.size < REOPEN_SCAN) fill(buffer.size + limit)
                start = buffer.indexOfFirst { it.address == a }.takeIf { it >= 0 }
                    ?: buffer.indexOfFirst { (it.address as ReadAddress.Book).locatorJson == a.locatorJson }.takeIf { it >= 0 }
                    ?: 0
            }
        }
        fill(start + limit)
        return buffer.subList(start, minOf(buffer.size, start + limit)).toList()
    }

    override suspend fun locate(address: ReadAddress): ReadAddress? {
        val a = address as? ReadAddress.Book ?: return null
        return if (parse(a.locatorJson) != null) a else null
    }

    /**
     * The first sentence at or after [locator] (a visible element, a chapter start, a selection), or null when nothing
     * readable follows. A selection with highlighted text picks the sentence that text starts in. Uses an iterator of
     * its own, so the voice's place in the book is left alone.
     */
    suspend fun addressAt(locator: Locator?): ReadAddress.Book? {
        val highlight = locator?.text?.highlight?.trim()?.takeIf { it.isNotEmpty() }
        val elements = elementsAt(locator, if (highlight == null) 1 else SELECTION_SCAN)
        val first = elements.firstOrNull()?.first()?.address as? ReadAddress.Book ?: return null
        if (highlight == null) return first
        val needle = highlight.take(30)
        for (element in elements) {
            val at = element.joinToString(" ") { it.text }.indexOf(needle)
            if (at >= 0) return (element.lastOrNull { it.start <= at } ?: element.first()).address as ReadAddress.Book
        }
        return first
    }

    /**
     * [at], or when it falls in the book's front matter, the first sentence after it. Listen from the start of a
     * Classics book read the contents list (in Pride and Prejudice, 61 chapter numerals; the Pixel 7 walkthrough,
     * 2026-11-02). Front matter is the files before the first contents entry (the cover) and the entries titled as
     * front matter ([FRONT_MATTER]: the Classics builder's "Front matter", a contents list, a list of illustrations).
     * A book whose every entry is front matter, or with no contents, is left at [at].
     */
    suspend fun pastFrontMatter(at: ReadAddress.Book): ReadAddress.Book {
        val here = placeOf(at) ?: return at
        val placed = toc.withIndex().filter { it.value.order >= 0 }
        if (placed.isEmpty()) return at
        val firstOrder = placed.minOf { it.value.order }
        val entry = chapterAt(at)
        val front = here.order < firstOrder || (entry != null && isFrontMatter(toc[entry].title))
        if (!front) return at
        val next = placed.firstOrNull { (i, e) -> e.order >= here.order && i != entry && !isFrontMatter(e.title) && (entryPlace(i)?.let { it > here } ?: false) }
            ?: return at
        return chapterStart(next.index) ?: at
    }

    /** The start of the book past its front matter ([pastFrontMatter]): where Listen starts a book from nowhere in it. */
    suspend fun firstAfterFrontMatter(): ReadAddress.Book? {
        val first = addressAt(null) ?: return null
        return pastFrontMatter(first)
    }

    /**
     * The first sentence of the chapter a contents entry's [href] points into (Plan V2, `ReadAloud.start`); null when
     * the book has no such resource.
     */
    suspend fun addressAtHref(href: String): ReadAddress.Book? {
        val url = Url(href) ?: return null
        val link = publication.linkWithHref(url) ?: return null
        val locator = publication.locatorFromLink(link) ?: return null
        return addressAt(locator)
    }

    /**
     * The sentence holding [visibleText] (the first words on the page, [FirstVisibleText]) in [resource]'s chapter,
     * or null when no element there contains them. The chapter is read from its start: Readium's iterator only
     * positions itself by an element selector, and the page's own element is what can't be trusted.
     */
    suspend fun addressAtText(resource: Locator, visibleText: String): ReadAddress.Book? = withContext(io) {
        val needle = Sentences.fold(visibleText).take(NEEDLE)
        if (needle.length < NEEDLE_MIN) return@withContext null
        val start = resource.copy(locations = Locator.Locations(), text = Locator.Text())
        val it = publication.content(start)?.iterator() ?: return@withContext null
        // The chapter's readable elements, each with its folded text, then the words matched whole first and
        // shortened a word at a time: the page's first words can run on into the next paragraph.
        val elements = ArrayList<Pair<String, List<Utterance>>>()
        while (elements.size < RESOURCE_SCAN && it.hasNext()) {
            val element = it.next()
            if (!element.locator.href.isEquivalent(resource.href)) break
            val made = toUtterances(element, paragraph = 0) ?: continue
            elements += Sentences.fold((element as Content.TextElement).text) to made
        }
        for (candidate in needles(needle)) {
            for ((body, made) in elements) {
                val at = body.indexOf(candidate)
                if (at >= 0) return@withContext (made.lastOrNull { it.start <= at } ?: made.first()).address as ReadAddress.Book
            }
        }
        null
    }

    /** [needle], then [needle] cut back a word at a time while at least [NEEDLE_MIN] characters remain. */
    private fun needles(needle: String): List<String> {
        val out = mutableListOf(needle)
        var cut = needle
        while (true) {
            val space = cut.lastIndexOf(' ')
            if (space < NEEDLE_MIN) break
            cut = cut.substring(0, space)
            out += cut
        }
        return out
    }

    /** The utterances of the first readable element from [locator]; null when nothing readable follows. */
    private suspend fun firstElementAt(locator: Locator?): List<Utterance>? = elementsAt(locator, 1).firstOrNull()

    /** Up to [max] readable elements from [locator], each as its utterances, through a throwaway iterator. */
    private suspend fun elementsAt(locator: Locator?, max: Int): List<List<Utterance>> = withContext(io) {
        val it = publication.content(locator)?.iterator() ?: return@withContext emptyList()
        val out = ArrayList<List<Utterance>>()
        while (out.size < max && it.hasNext()) {
            toUtterances(it.next(), paragraph = out.size)?.let { made -> out += made }
        }
        out
    }

    private suspend fun reset(locator: Locator?, json: String?) {
        iterator = withContext(io) { publication.content(locator)?.iterator() }
        startedAt = json
        buffer.clear(); paragraphs = 0
        exhausted = iterator == null
    }

    /** Pulls elements until the buffer holds [count] utterances or the book ends. */
    private suspend fun fill(count: Int) {
        val it = iterator ?: return
        while (buffer.size < count && !exhausted) {
            val element = withContext(io) { if (it.hasNext()) it.next() else null }
            if (element == null) { exhausted = true; return }
            val made = toUtterances(element, paragraphs) ?: continue
            buffer += made
            paragraphs++
        }
    }

    /** Whether the voice reads [element]: text with words in it, and not a footnote. */
    private fun isReadable(element: Content.Element): Boolean {
        val text = element as? Content.TextElement ?: return false
        if (text.role is Content.TextElement.Role.Footnote || isFootnote(text.locator)) return false
        return text.text.orEmpty().any { c -> c.isLetterOrDigit() }
    }

    /** A text element as sentences with their locators, or null for one the voice skips (footnotes, empty, non-text). */
    private fun toUtterances(element: Content.Element, paragraph: Int): List<Utterance>? {
        if (!isReadable(element)) return null
        val text = element as Content.TextElement
        val role = text.role
        val body = Sentences.fold(text.text)
        val elementJson = text.locator.toJSON().toString()
        val heading = role is Content.TextElement.Role.Heading || isHeading(text.locator)
        val sentences = if (heading) listOf(Sentence(body, 0, body.length)) else Sentences.sentences(body)
        return sentences.mapIndexed { i, s ->
            val address = ReadAddress.Book(bookId, elementJson, i)
            val last = i == sentences.lastIndex
            val pause = when { heading -> Utterances.HEADING_PAUSE_MS; last -> Utterances.PARAGRAPH_PAUSE_MS; else -> Utterances.SENTENCE_PAUSE_MS }
            locators[address] = text.locator.copy(
                text = Locator.Text(before = body.substring(0, s.start).takeLast(CONTEXT), highlight = s.text, after = body.substring(s.end).take(CONTEXT)),
            )
            Utterance(address, if (heading) UtteranceKind.HEADING else UtteranceKind.SENTENCE, s.text, paragraph, pause, s.start, s.end)
        }
    }

    /** Readium flags `epub:type="footnote"` on the element itself; a paragraph inside an `<aside>` is a footnote's body too. */
    private fun isFootnote(locator: Locator): Boolean {
        val selector = selectorOf(locator) ?: return false
        return selector.contains("aside") || selector.contains("footnote") || selector.contains("endnote")
    }

    /** `h1`–`h6` by the element's own tag, for a parser that leaves the role as body. */
    private fun isHeading(locator: Locator): Boolean {
        val last = selectorOf(locator)?.substringAfterLast('>')?.trim()?.substringBefore(':')?.substringBefore('.')?.substringBefore('[') ?: return false
        return last.matches(Regex("h[1-6]"))
    }

    private fun selectorOf(locator: Locator): String? = locator.locations.otherLocations["cssSelector"] as? String

    private fun parse(json: String): Locator? = runCatching { Locator.fromJSON(JSONObject(json)) }.getOrNull()

    companion object {
        /** Contents titles that name front matter, not reading ([pastFrontMatter]); compared folded, without end stops. */
        private val FRONT_MATTER = setOf(
            "front matter", "cover", "title page", "contents", "table of contents", "list of illustrations", "illustrations",
        )

        fun isFrontMatter(title: String): Boolean = title.trim().trimEnd('.', ':').lowercase() in FRONT_MATTER

        private const val CONTEXT = 60
        /** How many elements after a selection's locator are searched for its text (a selection's locator can point at its page, not its paragraph). */
        private const val SELECTION_SCAN = 8
        /** How many utterances past a reopened iterator's start are searched for the asked-for sentence. */
        private const val REOPEN_SCAN = 600
        /** How many elements of a chapter are searched for the page's first words, and how many of those words count. */
        private const val RESOURCE_SCAN = 3_000
        private const val NEEDLE = 40
        private const val NEEDLE_MIN = 12
    }
}
