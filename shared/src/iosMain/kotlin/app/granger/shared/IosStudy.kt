package app.granger.shared

import app.granger.core.books.EpubResources
import app.granger.core.books.zipNames
import app.granger.core.library.Book
import app.granger.core.library.BookIds
import app.granger.core.library.BookOrigin
import app.granger.core.library.PackStatus
import app.granger.screens.CivilDate
import app.granger.screens.ioDispatcher
import app.granger.study.BibleChoice
import app.granger.study.BibleLocator
import app.granger.study.BibleRef
import app.granger.study.BibleSpot
import app.granger.study.BibleTable
import app.granger.study.ChapterRef
import app.granger.study.ChapterTable
import app.granger.study.Passage
import app.granger.study.PlanDay
import app.granger.study.PlanEngine
import app.granger.study.PlanProgress
import app.granger.study.Requirement
import app.granger.study.StudyPlan
import app.granger.study.StudyProgress
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.readString
import platform.Foundation.NSUserDefaults

// GRA-209, GRA-219, GRA-232 on the iPhone: Android's StudyRepository over the same plan files and engine.

/** Which Bible opens the passages, and what to offer when none is installed. */
data class BibleNeed(
    val useId: String? = null,
    val useBookId: String? = null,
    val useTitle: String = "",
    val getId: String? = null,
    val getBytes: Long? = null,
    val suggestId: String? = null,
    /** False for a plan that reads no Scripture. */
    val needed: Boolean = true,
) {
    val missing: Boolean get() = needed && useBookId == null
}

/** A book the plan reads by chapter, and whether it is on the phone. */
data class BookNeed(
    /** The plan's requirement id, which passages name. */
    val id: String,
    val title: String,
    val useId: String? = null,
    val useBookId: String? = null,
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
    val kept: PlanProgress?,
    val books: List<BookNeed>,
) {
    fun ready(passage: Passage): Boolean =
        if (passage.bible != null) !bible.missing else books.any { it.id == passage.book && !it.missing }

    val active: Boolean get() = progress != null

    /** Today's unit; null on 29 February, and for a sequence with every unit done. */
    val day: PlanDay? = PlanEngine.day(
        plan, progress ?: kept?.takeIf { plan.sequence } ?: PlanEngine.start(plan, today, fromDayOne = false), today,
    )
    val missed: List<PlanDay> = progress?.let { PlanEngine.missed(plan, it, today) }.orEmpty()

    /** The latest unit marked done, which Undo takes back. */
    val lastDone: app.granger.study.PlanUnit? = progress?.let { PlanEngine.lastDone(plan, it) }

    /** Units marked done, by id. */
    val doneIds: Set<String> = (progress ?: kept)?.done?.keys.orEmpty()
}

/** A passage's place: the book to open, and where in it ([href] null when this copy doesn't have the words). */
data class PassagePlace(val bookId: String, val href: String?, val progression: Double, val before: String, val highlight: String)

/** One day of the widget's saved copy. */
data class StudyShotDay(val epochDay: Long, val number: Int, val done: Boolean, val passages: List<String>)

/** What the widget draws, worked out ahead so it turns over at midnight without reading the plan. */
data class StudyShot(
    val title: String,
    val total: Int,
    val needsBible: Boolean,
    val needsBooks: Boolean,
    val sequence: Boolean,
    val finished: Boolean,
    val days: List<StudyShotDay>,
)

/**
 * The study plans: [folder] holds the files bundled with the app (app/src/main/assets/studyplans), progress stays in
 * this phone's defaults.
 */
class IosStudy(
    private val folder: String,
    private val books: Flow<List<Book>>,
    private val book: suspend (String) -> Book?,
    private val catalogSize: (String) -> Long?,
    private val keepBook: suspend (String) -> Boolean,
) {
    constructor(library: IosLibrary, folder: String) : this(
        folder, library.bookshelf.books, { library.bookshelf.book(it) }, { library.catalogBook(it)?.sizeBytes },
        { library.keepBook(it) },
    )

    private val defaults = NSUserDefaults.standardUserDefaults
    private val progress = MutableStateFlow(StudyProgress.decode(defaults.stringForKey(KEY)))

    /** The date, and a count that moves when the screens should work it all out again. */
    private val today = MutableStateFlow(CivilDate.today() to 0)

    /** Every bundled plan, in the order they are listed. */
    val plans: List<StudyPlan> = PLANS.map { StudyPlan.decode(read("plans/$it.json")) }

    private fun plan(id: String?): StudyPlan = plans.firstOrNull { it.id == id } ?: plans.first()

    private fun read(name: String): String = SystemFileSystem.source(Path("$folder/$name")).buffered().use { it.readString() }

    /** One plan's page, started or not; with null, the plan being read (with none, the first, not started). */
    fun ui(planId: String?): Flow<StudyUi> = combine(progress, today, books) { p, (date, _), here ->
        val plan = plan(planId ?: p.active)
        val kept = p.plans[plan.id]
        val active = p.active == plan.id
        StudyUi(plan, date, kept.takeIf { active }, need(plan, here), kept.takeIf { !active }, bookNeeds(plan, here))
    }.distinctUntilChanged().flowOn(ioDispatcher)

    /** The id of the plan being read, or null. */
    val activeId: String? get() = progress.value.active

    private fun installed(books: List<Book>, id: String): Book? {
        val bookId = BookIds.of(BookOrigin.GRANGER, id)
        return books.firstOrNull { it.id == bookId && it.status == PackStatus.OK && SystemFileSystem.exists(Path(it.filePath)) }
    }

    private fun need(plan: StudyPlan, books: List<Book>): BibleNeed {
        val requirement = plan.requirement(Requirement.BIBLE) ?: return BibleNeed(needed = false)
        val here = requirement.accepts.mapNotNull { id -> installed(books, id)?.let { id to it } }.toMap()
        val choice = BibleChoice.of(requirement, here.keys)
        val book = choice.use?.let { here[it] }
        return BibleNeed(
            useId = choice.use, useBookId = book?.id, useTitle = book?.title.orEmpty(),
            getId = choice.get, getBytes = choice.get?.let(catalogSize), suggestId = choice.suggest,
        )
    }

    private fun bookNeeds(plan: StudyPlan, books: List<Book>): List<BookNeed> =
        plan.requirements.filter { it.kind == Requirement.BOOK }.map { requirement ->
            val here = requirement.accepts.firstNotNullOfOrNull { id -> installed(books, id)?.let { id to it } }
            val get = requirement.accepts.first().takeIf { here == null }
            BookNeed(requirement.id, requirement.title, here?.first, here?.second?.id, get, get?.let(catalogSize))
        }

    /** The date (or the catalog) may have changed: a screen came back, or midnight passed. */
    fun refresh() {
        today.update { CivilDate.today() to it.second + 1 }
    }

    private fun change(f: (StudyProgress) -> StudyProgress) {
        progress.update(f)
        defaults.setObject(progress.value.encode(), forKey = KEY)
    }

    private fun changeCurrent(f: (PlanProgress) -> PlanProgress) =
        change { all -> all.current?.let { all.with(all.active!!, f(it)) } ?: all }

    /**
     * Starts [planId], or takes it up again. Progress kept from before stays done, on the schedule chosen now;
     * a sequence started from the beginning forgets it.
     */
    fun start(planId: String, fromDayOne: Boolean) {
        refresh()
        val plan = plan(planId)
        change { all ->
            val fresh = PlanEngine.start(plan, today.value.first, fromDayOne)
            val kept = all.plans[plan.id]?.done.orEmpty().takeUnless { plan.sequence && fromDayOne }.orEmpty()
            all.with(plan.id, fresh.copy(done = kept)).copy(active = plan.id)
        }
    }

    fun stop() = change { it.copy(active = null) }

    fun setDone(unitId: String, done: Boolean) = changeCurrent { PlanEngine.mark(it, unitId, today.value.first, done) }

    fun shiftToToday() = change { all ->
        all.current?.let { all.with(all.active!!, PlanEngine.shiftToToday(plan(all.active), it, today.value.first)) } ?: all
    }

    /** Puts [id] in the download queue; false when the catalog doesn't have it. */
    suspend fun get(id: String): Boolean = keepBook(id)

    /** Where [passage] is in the installed Bible or volume; null without it. */
    suspend fun place(ui: StudyUi, passage: Passage): PassagePlace? = withContext(ioDispatcher) {
        val reference = passage.bible
        if (reference != null) {
            val bookId = ui.bible.useBookId ?: return@withContext null
            val useId = ui.bible.useId ?: return@withContext null
            val ref = BibleRef.parse(reference) ?: return@withContext null
            placeIn(bookId, BibleTable.decode(read("bibles/$useId.json")).spot(ref))
        } else {
            val need = ui.books.firstOrNull { it.id == passage.book } ?: return@withContext null
            val bookId = need.useBookId ?: return@withContext null
            val useId = need.useId ?: return@withContext null
            val ref = passage.target?.let { ChapterRef.parse(it) } ?: return@withContext null
            placeIn(bookId, ChapterTable.decode(read("books/$useId.json")).spot(ref))
        }
    }

    private suspend fun placeIn(bookId: String, found: BibleSpot?): PassagePlace? {
        val path = book(bookId)?.filePath ?: return null
        val spot = found?.let {
            val names = zipNames(path).filter { it.endsWith(".xhtml") }.sorted()
            BibleLocator.locate(it, names) { name -> EpubResources.read(path, name)?.decodeToString() }
        }
        return PassagePlace(bookId, spot?.href, spot?.progression ?: 0.0, spot?.before.orEmpty(), spot?.highlight.orEmpty())
    }

    /** The widget's saved copy of [ui] (the plan being read); null with no plan started. */
    fun shot(ui: StudyUi): StudyShot? {
        val progress = ui.progress ?: return null
        val count = if (ui.plan.sequence) 1 else DAYS
        val days = (0 until count).mapNotNull { PlanEngine.day(ui.plan, progress, ui.today.plusDays(it.toLong())) }
            .map { day -> StudyShotDay(day.date.epochDay, day.index + 1, day.done, day.unit.passages.map { words(it) }) }
        return StudyShot(
            ui.plan.title, ui.plan.units.size, ui.bible.missing, ui.books.any { it.missing }, ui.plan.sequence,
            finished = ui.plan.sequence && days.isEmpty(), days = days,
        )
    }

    /** What a passage's row says: its own label, the reference in words, or the chapters. */
    fun words(passage: Passage): String = passage.label.ifEmpty { null }
        ?: passage.bible?.let { BibleRef.parse(it)?.label() ?: it }
        ?: passage.target?.let { ChapterRef.parse(it)?.label() ?: it }.orEmpty()

    private companion object {
        val PLANS = listOf("mcheyne-1842", "granger-city-of-god", "granger-socrates", "granger-friendship", "granger-meditations")
        const val KEY = "study.progress"
        const val DAYS = 60
    }
}
