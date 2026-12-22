package app.granger.core.books

import kotlin.math.abs

/**
 * Cleans the plain text archive.org's OCR makes from a scan (GRA-128): the page numbers and running heads printed on
 * every page go, and a word broken by a hyphen at a line's end is whole again. Fixed rules, no model, and when a rule
 * isn't sure the text stays as it was.
 *
 * That text has no page marks: two or more blank lines are a page's end (or a picture's), so only lines standing alone
 * beside such a gap are looked at. A page number is known by the numbers around it, which must go up by one for each
 * page's worth of text; a running head by its page number, or by coming back page after page.
 */
object ScanText {
    /** [removed]: the lines taken out. [joins]: each broken word and what it became ("deter- mination" to "determination"). */
    class Cleaned(val text: String, val removed: List<String>, val joins: List<Pair<String, String>>)

    fun clean(text: String): String = cleaned(text).text

    fun cleaned(text: String): Cleaned {
        val lines = text.lines()
        val furniture = furniture(lines)
        val (out, joins) = joinWords(lines, furniture)
        return Cleaned(out, furniture.sorted().map { lines[it].squeezed() }, joins)
    }

    // ---- Page numbers and running heads ----

    /** One line at a page's edge. [alone]: blank lines on both sides. [numbers]: what its page number could be. */
    private class Edge(
        val line: Int, val at: Int, val alone: Boolean, val bare: Boolean, val division: Boolean, val numbers: List<PageNumber>, var key: String,
    ) {
        var page: PageNumber? = null
    }

    /** [roman] numbers (a preface's "xiv") are counted apart from the rest. [votes]: the numbers nearby that agree. */
    private class PageNumber(val value: Int, val roman: Boolean, val at: Int) {
        var votes = 0
    }

    /** The indexes of [lines] that are page numbers and running heads. */
    private fun furniture(lines: List<String>): Set<Int> {
        val edges = edges(lines)
        val pageChars = countPages(edges, lines.sumOf { it.length + 1L })
        mergeMisreadKeys(edges)

        val seen = edges.filter { it.key.length >= MIN_KEY }.groupBy { it.key }
        val everywhere = HashMap<String, Int>()
        for (line in lines) {
            if (line.length > MAX_RAW_HEAD) continue
            val key = keyOf(line)
            if (key in seen) everywhere[key] = (everywhere[key] ?: 0) + 1
        }
        /** Comes back at pages' edges, and hardly anywhere else (a refrain or a play's speakers are mostly mid-page). */
        fun repeats(key: String): Boolean {
            val count = seen[key]?.size ?: return false
            return count >= MIN_REPEATS && count * 10 >= (everywhere[key] ?: 0) * 7
        }

        val byLine = edges.associateBy { it.line }
        // Seen with a page number, on its line or on the next one to it, a repeated line is surely a running head.
        val numberedKeys = edges.filter { edge ->
            edge.page != null || listOf(neighbour(lines, edge.line, -1), neighbour(lines, edge.line, 1))
                .any { n -> byLine[n]?.let { it.bare && it.page != null } == true }
        }.groupingBy { it.key }.eachCount()
        fun isHead(key: String): Boolean {
            if (!repeats(key)) return false
            val count = seen.getValue(key).size
            val numbered = numberedKeys[key] ?: 0
            // With no page numbers in the text at all, coming back very often is all there is to go by.
            return if (pageChars == null) count >= SURE_REPEATS else numbered >= 2 && numbered * 4 >= count
        }

        val out = HashSet<Int>()
        for (edge in edges) {
            if (edge.page == null) continue
            when {
                edge.bare -> out += edge.line
                // "CHAPTER III 45" is a head only when other pages have it too: it could be the chapter's own heading.
                edge.division || !edge.alone -> if (repeats(edge.key)) out += edge.line
                // An index's "Power, Knowledge is, 102" has a number too, so a line seen once must look like a head.
                else -> if ((seen[edge.key]?.size ?: 0) >= 2 || isCapitals(lines[edge.line]) || isMisreadHead(edge.key, seen)) out += edge.line
            }
        }
        val reach = REPEAT_PAGES * (pageChars ?: USUAL_PAGE_CHARS)
        val lastAt = HashMap<String, Int>()
        for (edge in edges) {
            if (edge.key.length < MIN_KEY) continue
            val before = lastAt.put(edge.key, edge.at)
            // The first of a run stays: it can be the chapter's or the poem's own title.
            if (before == null || edge.at - before > reach) continue
            if (!edge.division && edge.alone && isHead(edge.key)) out += edge.line
        }
        return out
    }

    private fun isCapitals(line: String): Boolean {
        val letters = line.filter { it.isLetter() }
        return letters.length >= MIN_MISREAD_KEY && letters.count { it.isUpperCase() } * 10 >= letters.length * 8
    }

    /** With its page number to vouch for it, a head may be misread further: "Hintoi'y of Circumcision, 40". */
    private fun isMisreadHead(key: String, seen: Map<String, List<Edge>>): Boolean =
        key.length >= MIN_MISREAD_KEY && seen.any { (other, edges) -> edges.size > MIN_REPEATS && nearly(key, other, 3) }

    /** The next line with text from [from] in direction [step], or -1. */
    private fun neighbour(lines: List<String>, from: Int, step: Int): Int {
        var i = from + step
        while (i in lines.indices) {
            if (lines[i].isNotBlank()) return i
            i += step
        }
        return -1
    }

    private fun edges(lines: List<String>): List<Edge> {
        val starts = IntArray(lines.size)
        var at = 0
        for (i in lines.indices) {
            starts[i] = at
            at += lines[i].length + 1
        }
        val texts = lines.indices.filter { lines[it].isNotBlank() }
        fun blanksBefore(t: Int) = if (t == 0 || t == texts.size) PAGE_GAP else texts[t] - texts[t - 1] - 1
        val found = HashSet<Int>()
        for (t in 0..texts.size) {
            if (blanksBefore(t) < PAGE_GAP) continue
            // A page's first lines, for as long as they stand alone; its very first may touch the text below it.
            for (k in t until minOf(t + HEAD_LINES, texts.size)) {
                found += texts[k]
                if (blanksBefore(k + 1) == 0 || blanksBefore(k + 1) >= PAGE_GAP) break
            }
            for (k in t - 1 downTo maxOf(t - FOOT_LINES, 0)) {
                found += texts[k]
                if (blanksBefore(k) == 0 || blanksBefore(k) >= PAGE_GAP) break
            }
        }
        return found.sorted().mapNotNull { i ->
            val line = lines[i].takeIf { it.length <= MAX_RAW_HEAD }?.squeezed()?.takeIf { it.length <= MAX_HEAD } ?: return@mapNotNull null
            val alone = lines.getOrNull(i - 1).isNullOrBlank() && lines.getOrNull(i + 1).isNullOrBlank()
            val bare = line.none { it.isLetter() } || romanOf(line.trim(*EDGE_MARKS)) != null
            Edge(i, starts[i], alone, bare, isDivision(line), numbersOf(line, bare, starts[i]), if (bare) "" else keyOf(line))
        }
    }

    /** The numbers [line] could be numbered with: its own when it's only a number, else the one it starts or ends with. */
    private fun numbersOf(line: String, bare: Boolean, at: Int): List<PageNumber> {
        val words = line.split(' ')
        fun number(word: String): PageNumber? {
            val w = word.trim(*EDGE_MARKS)
            if (w.isNotEmpty() && w.length <= 4 && w.all { it in '0'..'9' }) return w.toInt().takeIf { it > 0 }?.let { PageNumber(it, false, at) }
            return romanOf(w)?.let { PageNumber(it, true, at) }
        }
        if (bare) {
            // "2  77": the printer's sheet number and the page, or one number read as two.
            val whole = if (words.size > 1) number(words.joinToString("")) else null
            return (words.map(::number) + whole).filterNotNull()
        }
        val first = number(words.first()).takeIf { words.size > 1 && !isLabel(words[1]) }
        // "25 1" at the end: one number read as two.
        val tail = words.takeLast(2).takeIf { words.size > 2 && it.all { w -> w.isNotEmpty() && w.all { c -> c in '0'..'9' } } }?.let { number(it.joinToString("")) }
        // "SONNET 18", "January 5": the number is the name's.
        val last = number(words.last()).takeIf { words.size > 1 && !isLabel(words[words.size - 2]) }
        return listOfNotNull(first, last, tail)
    }

    /**
     * Gives each edge the page number that the numbers around it bear out, and returns how many characters a page
     * holds; null, with no edge numbered, when the text shows no run of page numbers.
     */
    private fun countPages(edges: List<Edge>, length: Long): Int? {
        val numbers = edges.flatMap { it.numbers }
        val steps = ArrayList<Int>()
        for (i in numbers.indices) {
            for (j in i + 1..minOf(i + STEP_WINDOW, numbers.lastIndex)) {
                val pages = numbers[j].value - numbers[i].value
                if (numbers[i].roman != numbers[j].roman || pages !in 1..STEP_PAGES) continue
                val chars = (numbers[j].at - numbers[i].at) / pages
                if (chars in PAGE_CHARS) steps += chars
            }
        }
        if (steps.size < MIN_STEPS) return null
        val page = steps.sorted()[steps.size / 2]
        // "Beccles, 1779." is a year unless the text is long enough to have that many pages.
        fun possible(number: PageNumber) = number.value < 1_000 || number.value.toLong() * page <= length * 2
        for (i in numbers.indices) {
            if (!possible(numbers[i])) continue
            for (j in i + 1..numbers.lastIndex) {
                if (!possible(numbers[j])) continue
                val chars = numbers[j].at - numbers[i].at
                if (chars > page * VOTE_PAGES) break
                val pages = numbers[j].value - numbers[i].value
                if (numbers[i].roman != numbers[j].roman || pages !in 1..VOTE_PAGES) continue
                if (abs(chars - pages * page) > maxOf(pages * page * 35L / 100, page * 60L / 100)) continue
                numbers[i].votes++
                numbers[j].votes++
            }
        }
        for (edge in edges) edge.page = edge.numbers.maxByOrNull { it.votes }?.takeIf { it.votes >= MIN_VOTES }
        // Two numbers on one page (a numbered poem's, and the page's) that both go up: unsure, so a number alone stays.
        val numbered = edges.filter { it.page != null }
        val unsure = numbered.filterIndexed { i, edge ->
            edge.bare && listOfNotNull(numbered.getOrNull(i - 1), numbered.getOrNull(i + 1)).any { other ->
                abs(other.at - edge.at) < page * 4 / 10 && other.page!!.value != edge.page!!.value &&
                    other.page!!.votes * 2 > edge.page!!.votes
            }
        }
        for (edge in unsure) edge.page = null
        // Where heads carry the page numbers ("Leaves of Grass 46"), a lone number out of step with them is the book's
        // own: a poem's section, a table's row.
        val anchors = numbered.filter { !it.bare && it.alone && !it.division && it.page != null }
        var next = 0
        for (edge in numbered) {
            while (next < anchors.size && anchors[next].at < edge.at) next++
            val number = edge.page ?: continue
            if (!edge.bare) continue
            val near = listOfNotNull(anchors.getOrNull(next - 1), anchors.getOrNull(next))
                .filter { it.page!!.roman == number.roman && abs(it.at - edge.at) <= page * ANCHOR_PAGES }
            val inStep = near.any { abs((edge.at - it.at).toDouble() / page - (number.value - it.page!!.value)) <= 1.2 }
            if (near.isNotEmpty() && !inStep) edge.page = null
        }
        return page
    }

    /** OCR misreads some heads ("PRIDE AND PRElJUDICE"): a rare key a letter or two off a common one is that one. */
    private fun mergeMisreadKeys(edges: List<Edge>) {
        val counts = edges.filter { it.key.length >= MIN_MISREAD_KEY && !it.division }.groupingBy { it.key }.eachCount()
        val common = counts.filterValues { it >= MIN_REPEATS + 1 }.entries.sortedWith(compareBy({ -it.value }, { it.key })).take(MAX_COMMON).map { it.key }
        val merged = HashMap<String, String>()
        for ((key, count) in counts) {
            if (count > MIN_REPEATS) continue
            common.firstOrNull { nearly(key, it) }?.let { merged[key] = it }
        }
        for (edge in edges) if (!edge.division) merged[edge.key]?.let { edge.key = it }
    }

    /** Whether [a] is [b] with at most one letter in [every] added, lost or changed. */
    private fun nearly(a: String, b: String, every: Int = 6): Boolean {
        val most = b.length / every
        if (abs(a.length - b.length) > most) return false
        var row = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val next = IntArray(b.length + 1)
            next[0] = i
            for (j in 1..b.length) {
                next[j] = minOf(next[j - 1] + 1, row[j] + 1, row[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            }
            if (next.min() > most) return false
            row = next
        }
        return row[b.length] <= most
    }

    /** What two pages' heads share: their letters, without the page number. */
    private fun keyOf(line: String): String {
        val words = line.trim().split(' ').filter { it.isNotEmpty() }
        val from = if (words.size > 1 && romanOf(words.first().trim(*EDGE_MARKS)) != null) 1 else 0
        val to = if (words.size - from > 1 && romanOf(words.last().trim(*EDGE_MARKS)) != null) words.size - 1 else words.size
        return buildString { for (k in from until to) for (c in words[k]) if (c.isLetter()) append(c.lowercaseChar()) }
    }

    /** A heading of the book's own: "CHAPTER IV", "Sonnet 18", "Act I." */
    private fun isDivision(line: String): Boolean = line.split(' ').any(::isLabel)

    private fun isLabel(word: String): Boolean = word.trim { !it.isLetter() }.lowercase() in LABELS

    /** A lowercase roman numeral up to 100, as prefaces are numbered; capitals are chapters' and poems'. */
    private fun romanOf(word: String): Int? {
        if (word.isEmpty() || word.length > 8 || word.any { it !in "ivxlc" }) return null
        var total = 0
        for (i in word.indices) {
            val value = ROMAN.getValue(word[i])
            total += if (i + 1 < word.length && ROMAN.getValue(word[i + 1]) > value) -value else value
        }
        return total.takeIf { it in 1..100 }
    }

    // ---- Words broken at a line's end ----

    /** The word broken after [line]: [left] and [right] its halves, [next] the line [right] starts. */
    private class Break(val line: Int, val next: Int, val left: String, val right: String, val rightHyphen: Boolean)

    private fun joinWords(lines: List<String>, furniture: Set<Int>): Pair<String, List<Pair<String, String>>> {
        val kept = lines.indices.filter { it !in furniture }
        val breaks = HashMap<Int, Break>()
        val texts = kept.filter { lines[it].isNotBlank() }
        for (t in 0 until texts.size - 1) {
            val between = texts[t + 1] - texts[t] - 1
            // The next line, or over a page's end; a single blank line is a paragraph's.
            val turnsPage = between >= PAGE_GAP
            if (between == 0 || turnsPage) breakAt(lines, texts[t], texts[t + 1])?.let { breaks[texts[t]] = it }
        }
        val words = countWords(lines, texts, breaks)

        val out = lines.toMutableList<String?>()
        for (i in furniture) out[i] = null
        val joins = ArrayList<Pair<String, String>>()
        for (t in texts) {
            val b = breaks[t] ?: continue
            // Gone up whole to the line above: it was one piece of a word broken twice.
            val line = out[t]?.trimEnd() ?: continue
            val hyphen = when (decide(b, words)) {
                Join.WHOLE -> ""
                Join.HYPHENATED -> "-"
                Join.LEAVE -> continue
            }
            // The rest of the word, with its comma or stop, goes up to the line it began on.
            val next = out[b.next]!!.trimStart()
            val piece = next.takeWhile { !it.isWhitespace() }
            out[t] = line.dropLast(1) + hyphen + piece
            val rest = next.drop(piece.length).trimStart()
            out[b.next] = rest.ifEmpty { null }
            // One paragraph went over the page's end, so nothing blank is left inside it.
            for (i in t + 1 until b.next) out[i] = null
            joins += (b.left + "- " + b.right) to (b.left + hyphen + b.right)
        }
        return out.filterNotNull().joinToString("\n") to joins
    }

    private fun breakAt(lines: List<String>, at: Int, next: Int): Break? {
        val line = lines[at].trimEnd()
        if (line.length < 2 || line.last() !in HYPHENS || !line[line.length - 2].isLetter()) return null
        val body = line.dropLast(1)
        val left = body.takeLastWhile { it.isLetter() || it in APOSTROPHES || it == '-' }.trimStart('-', *APOSTROPHES)
        val below = lines[next].trimStart()
        val right = below.takeWhile { it.isLetter() || it in APOSTROPHES }.trimEnd(*APOSTROPHES)
        if (left.isEmpty() || right.isEmpty() || !right.first().isLetter()) return null
        // "mother-in-/law", but not a word broken again at the next line's end.
        return Break(at, next, left, right, below.getOrNull(right.length) == '-' && below.getOrNull(right.length + 1)?.isLetter() == true)
    }

    private enum class Join { WHOLE, HYPHENATED, LEAVE }

    /** The book is its own dictionary: a word is written as the book writes it where no line breaks it. */
    private fun decide(b: Break, words: Map<String, Int>): Join {
        val left = b.left.lowercase()
        val right = b.right.lowercase()
        val last = left.substringAfterLast('-')
        val whole = words[left + right] ?: 0
        val hyphenated = words["$left-$right"] ?: 0
        // "Anglo-/Saxon", "Vor-/Teil": only as the book has it elsewhere.
        if (!b.right.first().isLowerCase()) return if (hyphenated > 0) Join.HYPHENATED else Join.LEAVE
        if (hyphenated > whole) return Join.HYPHENATED
        if (whole > 0) return Join.WHOLE
        // "two- and three-fold"
        if (right in CONJUNCTIONS) return Join.LEAVE
        if (b.rightHyphen || last.length == 1) return Join.HYPHENATED
        // "certain-/that": a dash the OCR read as a hyphen, which is nobody's compound.
        val leftSeen = words[last] ?: 0
        val rightSeen = words[right] ?: 0
        if (right in DASHED && leftSeen > 0) return Join.LEAVE
        if (last != left) {
            // "mother-in-/law", "tin-roof-/ing"
            val ending = right in SUFFIXES || (words[last + right] ?: 0) > 0 || rightSeen == 0
            return if (ending && last !in CONNECTORS) Join.WHOLE else Join.HYPHENATED
        }
        if (right in COMPOUND_ENDS) return Join.HYPHENATED
        if (left in PREFIXES || right in SUFFIXES) return Join.WHOLE
        if (left in COMPOUND_STARTS) return Join.HYPHENATED
        // Two words of the book's own side by side ("sitting-/room") are a compound; keeping its hyphen loses nothing.
        val longWords = left.length >= 4 && right.length >= 4 && leftSeen > 0 && rightSeen > 0
        val commonWords = left.length >= 3 && right.length >= 3 && leftSeen >= 2 && rightSeen >= 2
        return if (longWords || commonWords) Join.HYPHENATED else Join.WHOLE
    }

    /** How often the text has each form [decide] asks about, the broken halves themselves left out. */
    private fun countWords(lines: List<String>, texts: List<Int>, breaks: Map<Int, Break>): Map<String, Int> {
        val counts = HashMap<String, Int>()
        for (b in breaks.values) {
            val left = b.left.lowercase()
            val right = b.right.lowercase()
            val last = left.substringAfterLast('-')
            for (form in listOf(left, right, last, left + right, "$left-$right", last + right)) counts[form] = 0
        }
        if (counts.isEmpty()) return counts
        fun count(form: String) {
            counts[form]?.let { counts[form] = it + 1 }
        }
        val continued = breaks.values.mapTo(HashSet()) { it.next }
        for (t in texts) {
            val line = lines[t]
            val end = if (t in breaks) line.trimEnd().length - 1 - breaks.getValue(t).left.length else line.length
            var i = if (t in continued) line.length - line.trimStart().length + line.trimStart().takeWhile { !it.isWhitespace() }.length else 0
            while (i < end) {
                if (!line[i].isLetter()) {
                    i++
                    continue
                }
                val start = i
                while (i < end && (line[i].isLetter() || (line[i] in APOSTROPHES || line[i] == '-') && i + 1 < end && line[i + 1].isLetter())) i++
                val token = line.substring(start, i).lowercase()
                count(token)
                if ('-' in token) {
                    val parts = token.split('-')
                    // "well-known-ness" shows "well-known" too.
                    parts.forEach(::count)
                    if (parts.size > 2) for (k in 0 until parts.size - 1) count(parts[k] + "-" + parts[k + 1])
                }
            }
        }
        return counts
    }

    private fun String.squeezed(): String = trim().split(' ', '\t').filter { it.isNotEmpty() }.joinToString(" ")

    /** archive.org writes a line-end hyphen as `-` or `¬`; the others are the soft and the Unicode hyphen. */
    private val HYPHENS = setOf('-', '\u00ac', '\u00ad', '\u2010')
    private val APOSTROPHES = charArrayOf('\'', '\u2019')
    private val EDGE_MARKS = charArrayOf('.', ',', '-', '\u2014', '\u2013', '[', ']', '(', ')', '*', '\u2022', '\u00b7', '|', ':', ';', '\'')
    private val ROMAN = mapOf('i' to 1, 'v' to 5, 'x' to 10, 'l' to 50, 'c' to 100)

    /** Words a number belongs to: "Sonnet 18" is a title and "January 5" a diary's day, whatever the page. */
    private val LABELS = setOf(
        "chapter", "chap", "book", "part", "volume", "vol", "section", "sect", "sec", "letter", "canto", "act", "scene", "sonnet", "psalm",
        "hymn", "ode", "song", "stanza", "verse", "lesson", "lecture", "exercise", "example", "problem", "question", "rule", "recipe",
        "experiment", "page", "pages", "pp", "line", "lines", "article", "art", "number", "no", "nos", "plate", "pl", "fig", "figure", "table", "map", "appendix", "note", "step", "day",
        "january", "february", "march", "april", "may", "june", "july", "august", "september", "october", "november", "december",
        "jan", "feb", "mar", "apr", "jun", "jul", "aug", "sept", "sep", "oct", "nov", "dec",
        "monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday",
        "capítulo", "capitulo", "libro", "parte", "tomo", "acto", "escena", "soneto", "salmo", "lección", "chapitre", "livre", "tome", "kapitel", "buch", "teil",
    )
    private val CONJUNCTIONS = setOf("and", "or", "to", "nor", "but", "und", "oder", "bis", "et", "ou", "y", "o", "e")
    private val DASHED = setOf(
        "a", "an", "the", "that", "this", "these", "those", "which", "who", "whom", "whose", "what", "when", "where", "why", "how", "if", "because",
        "as", "at", "from", "for", "with", "is", "was", "are", "were", "has", "had", "have", "be", "been", "will", "would", "shall", "should", "not",
        "i", "you", "he", "she", "it", "we", "they", "my", "your", "his", "her", "its", "our", "their", "any", "some", "there", "then", "than", "so",
    )
    private val CONNECTORS = setOf("in", "of", "and", "or", "the", "to", "at", "on", "by", "a", "for", "de", "la")
    private val COMPOUND_STARTS = setOf("twenty", "thirty", "forty", "fifty", "sixty", "seventy", "eighty", "ninety", "self", "well", "ill", "half")
    private val COMPOUND_ENDS = setOf(
        "headed", "minded", "hearted", "looking", "shaped", "handed", "eyed", "faced", "haired", "legged", "footed", "sided", "colored", "coloured",
        "century", "like", "bred", "law", "made", "known",
    )
    private val PREFIXES = setOf(
        "a", "ab", "ad", "al", "an", "be", "com", "con", "de", "dis", "en", "ex", "for", "fore", "im", "in", "inter", "mis", "out", "over",
        "per", "pre", "pro", "re", "sub", "sur", "to", "trans", "un", "under", "up", "with",
    )
    private val SUFFIXES = setOf(
        "able", "ably", "age", "ally", "ance", "ant", "ate", "ated", "ation", "ded", "den", "dom", "ed", "en", "ence", "ent", "er", "ers", "ess", "est", "ful",
        "fully", "hood", "ing", "ings", "ion", "ions", "ish", "ity", "ive", "less", "med", "ment", "ments", "ness", "or", "ous", "ship", "sion", "some", "son",
        "ted", "ten", "ting", "tion", "tions", "tive", "ture", "ward", "wards", "ure",
    )

    private const val PAGE_GAP = 2
    private const val HEAD_LINES = 3
    private const val FOOT_LINES = 2
    private const val MAX_HEAD = 80
    /** OCR text can have several spaces between words. */
    private const val MAX_RAW_HEAD = 240
    private const val MIN_KEY = 3
    private const val MIN_MISREAD_KEY = 8
    private const val MAX_COMMON = 200
    private const val MIN_REPEATS = 3
    /** Enough to know a running head by when no page number can be read near it. */
    private const val SURE_REPEATS = 10
    private const val REPEAT_PAGES = 5
    private const val USUAL_PAGE_CHARS = 2_000
    private val PAGE_CHARS = 600..8_000
    private const val STEP_WINDOW = 6
    private const val STEP_PAGES = 4
    private const val MIN_STEPS = 5
    private const val VOTE_PAGES = 12
    private const val ANCHOR_PAGES = 4
    private const val MIN_VOTES = 3
}
