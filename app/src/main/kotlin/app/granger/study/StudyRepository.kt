package app.granger.study

import androidx.core.content.edit
import android.content.Context
import android.content.SharedPreferences
import app.granger.core.catalog.BookEntry
import app.granger.core.library.Book
import app.granger.core.library.BookIds
import app.granger.core.library.BookOrigin
import app.granger.core.library.Bookshelf
import app.granger.core.library.PackStatus
import app.granger.screens.CivilDate
import java.io.File
import java.util.zip.ZipFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext

/** What the plan needs a Bible for, and which one serves. */
data class BibleNeed(
    /** The installed Bible that opens passages: its catalog id, book row and title. */
    val useId: String? = null,
    val useBookId: String? = null,
    val useTitle: String = "",
    /** With none installed: the one to get, and its size when the catalog is known. */
    val getId: String? = null,
    val getBytes: Long? = null,
    /** The plan's own Bible, when another is in use. */
    val suggestId: String? = null,
    /** false for a plan that reads no Scripture. */
    val needed: Boolean = true,
) {
    val missing: Boolean get() = needed && useBookId == null
}

/** A book the plan reads by chapter, and whether it is on the phone. */
data class BookNeed(
    /** The plan's requirement id, which passages name. */
    val id: String,
    val title: String,
    /** The installed edition: its catalog id and book row. */
    val useId: String? = null,
    val useBookId: String? = null,
    /** With none installed: the one to get, and its size when the catalog is known. */
    val getId: String? = null,
    val getBytes: Long? = null,
) {
    val missing: Boolean get() = useBookId == null
}

/** Everything the Today card, the plan page and the widget draw. */
data class StudyUi(
    val plan: StudyPlan,
    val today: CivilDate,
    /** null until the plan is started. */
    val progress: PlanProgress?,
    val bible: BibleNeed,
    /** What is kept for this plan when it isn't the one being read. */
    val kept: PlanProgress? = null,
    val books: List<BookNeed> = emptyList(),
) {
    /** What [passage] is read in is on the phone. */
    fun ready(passage: Passage): Boolean = when {
        passage.bible != null -> !bible.missing
        else -> books.any { it.id == passage.book && !it.missing }
    }

    val active: Boolean get() = progress != null

    /**
     * Today's unit: for a plan not started, what starting today would show. null on 29 February, and for a sequence
     * with every unit done.
     */
    val day: PlanDay? = PlanEngine.day(
        plan, progress ?: kept?.takeIf { plan.sequence } ?: PlanEngine.start(plan, today, fromDayOne = false), today,
    )
    val missed: List<PlanDay> = progress?.let { PlanEngine.missed(plan, it, today) }.orEmpty()
}

/** A passage's place: the book to open, and where in it (null when this copy doesn't have the words). */
data class PassagePlace(val bookId: String, val title: String, val href: String?, val progression: Double, val before: String, val highlight: String)

/** The study plans: bundled with the app, progress on this device only (GRA-209). */
class StudyRepository(
    private val context: Context,
    private val bookshelf: Bookshelf,
    private val catalogBook: (String) -> BookEntry?,
    private val keepBook: suspend (String) -> Boolean,
    private val clock: () -> CivilDate = { CivilDate.today() },
) {
    private val prefs: SharedPreferences get() = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val progress by lazy { MutableStateFlow(StudyProgress.decode(prefs.getString(KEY, null))) }
    private val today by lazy { MutableStateFlow(clock()) }
    /** Every bundled plan, in the order they are listed. */
    val plans: List<StudyPlan> by lazy { PLANS.map { StudyPlan.decode(asset("plans/$it.json")) } }

    private fun plan(id: String?): StudyPlan = plans.firstOrNull { it.id == id } ?: plans.first()
    private val tables = HashMap<String, BibleTable>()

    private val chapterTables = HashMap<String, ChapterTable>()

    private fun chapterTable(id: String): ChapterTable =
        synchronized(chapterTables) { chapterTables.getOrPut(id) { ChapterTable.decode(asset("books/$id.json")) } }

    private fun asset(name: String): String = context.assets.open("studyplans/$name").bufferedReader().use { it.readText() }

    private fun table(id: String): BibleTable = synchronized(tables) { tables.getOrPut(id) { BibleTable.decode(asset("bibles/$id.json")) } }

    /** The plan being read; with none, the first, not started. */
    val ui: Flow<StudyUi> by lazy { uiOf(null) }

    /** One plan's page, started or not. */
    fun uiFor(planId: String): Flow<StudyUi> = uiOf(planId)

    private fun uiOf(planId: String?): Flow<StudyUi> =
        combine(progress, today, bookshelf.books) { p, date, books ->
            val plan = plan(planId ?: p.active)
            val here = p.plans[plan.id]
            val active = p.active == plan.id
            StudyUi(plan, date, here.takeIf { active }, need(plan, books), kept = here.takeIf { !active }, books = bookNeeds(plan, books))
        }.distinctUntilChanged().flowOn(Dispatchers.IO)

    private fun installed(books: List<Book>, id: String): Book? {
        val bookId = BookIds.of(BookOrigin.GRANGER, id)
        return books.firstOrNull { it.id == bookId && it.status == PackStatus.OK && File(it.filePath).isFile }
    }

    private fun need(plan: StudyPlan, books: List<Book>): BibleNeed {
        val requirement = plan.requirement(Requirement.BIBLE) ?: return BibleNeed(needed = false)
        val here = requirement.accepts.mapNotNull { id -> installed(books, id)?.let { id to it } }.toMap()
        val choice = BibleChoice.of(requirement, here.keys)
        val book = choice.use?.let { here[it] }
        return BibleNeed(
            useId = choice.use, useBookId = book?.id, useTitle = book?.title.orEmpty(),
            getId = choice.get, getBytes = choice.get?.let { catalogBook(it)?.sizeBytes }, suggestId = choice.suggest,
        )
    }

    private fun bookNeeds(plan: StudyPlan, books: List<Book>): List<BookNeed> =
        plan.requirements.filter { it.kind == Requirement.BOOK }.map { requirement ->
            val here = requirement.accepts.firstNotNullOfOrNull { id -> installed(books, id)?.let { id to it } }
            val get = requirement.accepts.first().takeIf { here == null }
            BookNeed(
                requirement.id, requirement.title, useId = here?.first, useBookId = here?.second?.id,
                getId = get, getBytes = get?.let { catalogBook(it)?.sizeBytes },
            )
        }

    /** The date may have changed: called when a screen comes back and at midnight. */
    fun refresh() {
        today.value = clock()
    }

    private fun change(f: (StudyProgress) -> StudyProgress) {
        progress.update(f)
        prefs.edit { putString(KEY, progress.value.encode()) }
    }

    private fun changeCurrent(f: (PlanProgress) -> PlanProgress) = change { all -> all.current?.let { all.with(all.active!!, f(it)) } ?: all }

    /**
     * Starts [planId], or takes it up again. Progress kept from before stays done, on the schedule chosen now;
     * a sequence started from the beginning forgets it.
     */
    fun start(planId: String, fromDayOne: Boolean) {
        refresh()
        val plan = plan(planId)
        change { all ->
            val fresh = PlanEngine.start(plan, today.value, fromDayOne)
            val kept = all.plans[plan.id]?.done.orEmpty().takeUnless { plan.sequence && fromDayOne }.orEmpty()
            all.with(plan.id, fresh.copy(done = kept)).copy(active = plan.id)
        }
    }

    fun stop() = change { it.copy(active = null) }

    fun setDone(unitId: String, done: Boolean) = changeCurrent { PlanEngine.mark(it, unitId, today.value, done) }

    fun shiftToToday() = change { all ->
        all.current?.let { all.with(all.active!!, PlanEngine.shiftToToday(plan(all.active), it, today.value)) } ?: all
    }

    suspend fun get(id: String): Boolean = keepBook(id)

    /** Where [reference] is in the installed Bible [need] names; null with no Bible. */
    suspend fun place(need: BibleNeed, reference: String): PassagePlace? = withContext(Dispatchers.IO) {
        val bookId = need.useBookId ?: return@withContext null
        val useId = need.useId ?: return@withContext null
        val book = bookshelf.book(bookId) ?: return@withContext null
        val ref = BibleRef.parse(reference) ?: return@withContext null
        placeIn(book, table(useId).spot(ref))
    }

    /** Where a reading's first chapter is in its installed volume; null without the volume. */
    suspend fun place(books: List<BookNeed>, passage: Passage): PassagePlace? = withContext(Dispatchers.IO) {
        val need = books.firstOrNull { it.id == passage.book } ?: return@withContext null
        val book = need.useBookId?.let { bookshelf.book(it) } ?: return@withContext null
        val useId = need.useId ?: return@withContext null
        val ref = passage.target?.let(ChapterRef::parse) ?: return@withContext null
        placeIn(book, chapterTable(useId).spot(ref))
    }

    private fun placeIn(book: Book, expected: BibleSpot?): PassagePlace {
        val spot = expected?.let { spot ->
            runCatching {
                ZipFile(book.filePath).use { zip ->
                    val names = zip.entries().asSequence().map { it.name }.filter { it.endsWith(".xhtml") }.sorted().toList()
                    BibleLocator.locate(spot, names) { name ->
                        zip.getEntry(name)?.let { e -> zip.getInputStream(e).bufferedReader().use { it.readText() } }
                    }
                }
            }.getOrNull()
        }
        return PassagePlace(book.id, book.title, spot?.href, spot?.progression ?: 0.0, spot?.before.orEmpty(), spot?.highlight.orEmpty())
    }

    companion object {
        const val PREFS = "study"
        private const val KEY = "progress"
        const val PLAN = "mcheyne-1842"
        val PLANS = listOf(PLAN, "granger-city-of-god", "granger-socrates", "granger-friendship", "granger-meditations")
    }
}
