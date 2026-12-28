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
) {
    val active: Boolean get() = progress != null

    /** Today's unit: for a plan not started, what starting today would show. null on 29 February. */
    val day: PlanDay? = PlanEngine.day(plan, progress ?: PlanEngine.start(plan, today, fromDayOne = false), today)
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
    private val plan by lazy { StudyPlan.decode(asset("plans/$PLAN.json")) }
    private val tables = HashMap<String, BibleTable>()

    private fun asset(name: String): String = context.assets.open("studyplans/$name").bufferedReader().use { it.readText() }

    private fun table(id: String): BibleTable = synchronized(tables) { tables.getOrPut(id) { BibleTable.decode(asset("bibles/$id.json")) } }

    val ui: Flow<StudyUi> by lazy {
        combine(progress, today, bookshelf.books) { p, date, books ->
            StudyUi(plan, date, p.plans[plan.id]?.takeIf { p.active == plan.id }, need(books))
        }.distinctUntilChanged().flowOn(Dispatchers.IO)
    }

    private fun installed(books: List<Book>, id: String): Book? {
        val bookId = BookIds.of(BookOrigin.GRANGER, id)
        return books.firstOrNull { it.id == bookId && it.status == PackStatus.OK && File(it.filePath).isFile }
    }

    private fun need(books: List<Book>): BibleNeed {
        val requirement = plan.requirement(Requirement.BIBLE) ?: return BibleNeed()
        val here = requirement.accepts.mapNotNull { id -> installed(books, id)?.let { id to it } }.toMap()
        val choice = BibleChoice.of(requirement, here.keys)
        val book = choice.use?.let { here[it] }
        return BibleNeed(
            useId = choice.use, useBookId = book?.id, useTitle = book?.title.orEmpty(),
            getId = choice.get, getBytes = choice.get?.let { catalogBook(it)?.sizeBytes }, suggestId = choice.suggest,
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

    /** Starts, or takes up again: progress kept from before stays done, on the schedule chosen now. */
    fun start(fromDayOne: Boolean) {
        refresh()
        change { all ->
            val fresh = PlanEngine.start(plan, today.value, fromDayOne)
            val kept = all.plans[plan.id]?.done.orEmpty()
            all.with(plan.id, fresh.copy(done = kept)).copy(active = plan.id)
        }
    }

    fun stop() = change { it.copy(active = null) }

    fun setDone(unitId: String, done: Boolean) = changeCurrent { PlanEngine.mark(it, unitId, today.value, done) }

    fun shiftToToday() = changeCurrent { PlanEngine.shiftToToday(plan, it, today.value) }

    suspend fun get(id: String): Boolean = keepBook(id)

    /** Where [reference] is in the installed Bible [need] names; null with no Bible. */
    suspend fun place(need: BibleNeed, reference: String): PassagePlace? = withContext(Dispatchers.IO) {
        val bookId = need.useBookId ?: return@withContext null
        val useId = need.useId ?: return@withContext null
        val book = bookshelf.book(bookId) ?: return@withContext null
        val ref = BibleRef.parse(reference) ?: return@withContext null
        val spot = table(useId).spot(ref)?.let { spot ->
            runCatching {
                ZipFile(book.filePath).use { zip ->
                    val names = zip.entries().asSequence().map { it.name }.filter { it.endsWith(".xhtml") }.sorted().toList()
                    BibleLocator.locate(spot, names) { name ->
                        zip.getEntry(name)?.let { e -> zip.getInputStream(e).bufferedReader().use { it.readText() } }
                    }
                }
            }.getOrNull()
        }
        PassagePlace(bookId, book.title, spot?.href, spot?.progression ?: 0.0, spot?.before.orEmpty(), spot?.highlight.orEmpty())
    }

    companion object {
        const val PREFS = "study"
        private const val KEY = "progress"
        const val PLAN = "mcheyne-1842"
    }
}
