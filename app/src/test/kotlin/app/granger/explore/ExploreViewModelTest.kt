package app.granger.explore

import app.granger.core.library.open
import android.database.sqlite.SQLiteDatabase
import app.granger.MainDispatcherRule
import app.granger.core.library.QidIndex
import app.granger.core.library.QidIndexes
import app.granger.core.library.TimeIndex
import app.granger.core.library.TimeIndexes
import app.granger.pack
import com.google.common.truth.Truth.assertThat
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ExploreViewModelTest {
    @get:Rule val tmp = TemporaryFolder()
    @get:Rule val main = MainDispatcherRule(UnconfinedTestDispatcher())

    // Technology: Airplane (broad: kinds, a person, four figures) and Kite; Science: Atom, with no broad topic.
    private fun gqid(): File = File(tmp.root, "top.gqid").also { f ->
        SQLiteDatabase.openOrCreateDatabase(f, null).use { db ->
            db.execSQL("CREATE TABLE meta(key TEXT PRIMARY KEY, value TEXT NOT NULL)")
            db.execSQL("CREATE TABLE articles(path TEXT PRIMARY KEY, qid INTEGER NOT NULL, rank INTEGER NOT NULL, other TEXT) WITHOUT ROWID")
            db.execSQL("CREATE TABLE links(qid INTEGER NOT NULL, prop TEXT NOT NULL, value TEXT NOT NULL)")
            db.execSQL("CREATE TABLE coords(qid INTEGER PRIMARY KEY, lat REAL NOT NULL, lon REAL NOT NULL)")
            db.execSQL("CREATE TABLE subjects(qid INTEGER NOT NULL, ord INTEGER NOT NULL, subject TEXT NOT NULL, PRIMARY KEY(qid, ord)) WITHOUT ROWID")
            db.execSQL("INSERT INTO meta VALUES ('kind', 'gqid'), ('schemaVersion', '1'), ('sourceSha256', 'x')")
            db.execSQL("INSERT INTO articles VALUES ('Airplane', 197, 86, NULL), ('Kite', 42861, 60, NULL), ('Jet_aircraft', 1005, 40, NULL), ('Amelia_Earhart', 3355, 70, NULL), ('Atom', 9121, 90, NULL)")
            db.execSQL("INSERT INTO subjects VALUES (197, 0, 'technology'), (42861, 0, 'technology'), (1005, 0, 'technology'), (3355, 0, 'technology'), (9121, 0, 'science')")
            db.execSQL("CREATE TABLE facets(facet INTEGER NOT NULL, qid INTEGER NOT NULL, PRIMARY KEY(facet, qid)) WITHOUT ROWID")
            db.execSQL("INSERT INTO facets VALUES (1, 197)")
            db.execSQL("INSERT INTO meta VALUES ('facets', ?)", arrayOf("""{"technology":[{"id":"weapons","en":"Weapons","es":"Armas","code":0},{"id":"transport","en":"Cars, planes & ships","es":"Autos","code":1}]}"""))
            db.execSQL("CREATE TABLE topics(qid INTEGER PRIMARY KEY, under INTEGER NOT NULL, inlinks INTEGER NOT NULL)")
            db.execSQL("CREATE TABLE topic_parts(topic INTEGER NOT NULL, part INTEGER NOT NULL, ord INTEGER NOT NULL, item INTEGER, grp INTEGER, text TEXT, note TEXT, PRIMARY KEY(topic, part, ord)) WITHOUT ROWID")
            db.execSQL("INSERT INTO topics VALUES (197, 72, 86)")
            db.execSQL("INSERT INTO topic_parts VALUES (197, 2, 0, 1005, -1, NULL, NULL), (197, 6, 0, 3355, NULL, NULL, NULL), (197, 3, 0, NULL, NULL, 'History', 'History')")
            for (i in 0..3) db.execSQL("INSERT INTO topic_parts VALUES (197, 5, $i, NULL, 0, 'Figure $i', 'img/$i.jpg')")
        }
    }

    private val qids by lazy { QidIndexes(listOf(QidIndex.open(gqid(), "top")!!)) }

    private val seen = SeenStore.Memory(now = { 7L })

    private fun model(day: Long) = ExploreViewModel(
        ExploreSources(
            qids = { qids }, times = { TimeIndexes(emptyList()) },
            picture = { _, _ -> null }, packs = flowOf(listOf(pack("top", "Best of Wikipedia") to null)), isWikipedia = { true },
            look = { _, path -> ArticleLook("/look/$path.jpg", "$path opens. And goes on.") },
            // The second figure isn't in the pack: the next stands in.
            figure = { _, image -> image.takeIf { it != "img/2.jpg" }?.let { "/fig/$it" } },
            seen = seen,
        ),
        today = { day },
    )

    private fun ExploreViewModel.until(test: (ExploreUi) -> Boolean): ExploreUi {
        val end = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < end) {
            ui.value?.takeIf(test)?.let { return it }
            Thread.sleep(10)
        }
        error("never: ${ui.value}")
    }

    @Test fun todaysSpreadIsABroadTopicOfTheDaysSubjectWithTwoFiguresItsRoomAndWhatItsPageHolds() {
        // Technology is the larger door, so day 0 is its day; its one broad topic with enough figures is Airplane.
        val vm = model(day = 0)
        val f = vm.until { it.featured?.kinds == 72 }.featured!!
        assertThat(f.subject).isEqualTo(Subject.TECHNOLOGY)
        assertThat(f.article.path).isEqualTo("Airplane")
        assertThat(f.article.picture).isEqualTo("/look/Airplane.jpg")
        assertThat(f.sentence).isEqualTo("Airplane opens.")
        // Figures a third and two thirds through (1 and 2); 2 is missing, so the next in order (0) stands in.
        assertThat(f.figures).containsExactly(SpreadFigure("/fig/img/1.jpg", "Figure 1"), SpreadFigure("/fig/img/0.jpg", "Figure 0")).inOrder()
        assertThat(f.room?.id).isEqualTo("transport")
        assertThat(f.people).isEqualTo(1)
        assertThat(f.chapters).isEqualTo(0)
        assertThat(vm.ui.value!!.rooms).isEqualTo(2)
        assertThat(vm.ui.value!!.skipped).isEqualTo(0)

        // Another: the next day's spread. Science has no broad topic, so its best known stands alone.
        vm.another()
        val next = vm.until { it.skipped == 1 && it.featured?.article?.picture != null }
        assertThat(next.featured!!.subject).isEqualTo(Subject.SCIENCE)
        assertThat(next.featured!!.article.path).isEqualTo("Atom")
        assertThat(next.featured!!.figures).isEmpty()
        assertThat(next.featured!!.kinds).isEqualTo(0)
        // Rooms seen follow the store as it changes: a room that is there counts, another doesn't; an era opened is kept.
        assertThat(next.roomsSeen).isEqualTo(0)
        seen.mark(SeenKind.ROOM, "technology.transport")
        seen.mark(SeenKind.ROOM, "technology.gone")
        assertThat(vm.until { it.roomsSeen == 1 }.rooms).isEqualTo(2)
        vm.sawEra(Era.MIDDLE_AGES)
        assertThat(seen.state.value.first).containsEntry("era:middle_ages", 7L)
        seen.setOn(false)
        assertThat(vm.until { it.roomsSeen == null }.seen).isNull()
        // The doors keep their pictures.
        assertThat(next.doors.map { it.subject }).containsExactly(Subject.TECHNOLOGY, Subject.SCIENCE).inOrder()
    }

    /** An index of one pack: (path, item, rank, subject), a facet-less .gqid. */
    private fun small(name: String, vararg articles: List<Any>): QidIndex = QidIndex.open(File(tmp.root, "$name.gqid").also { f ->
        SQLiteDatabase.openOrCreateDatabase(f, null).use { db ->
            db.execSQL("CREATE TABLE meta(key TEXT PRIMARY KEY, value TEXT NOT NULL)")
            db.execSQL("CREATE TABLE articles(path TEXT PRIMARY KEY, qid INTEGER NOT NULL, rank INTEGER NOT NULL, other TEXT) WITHOUT ROWID")
            db.execSQL("CREATE TABLE links(qid INTEGER NOT NULL, prop TEXT NOT NULL, value TEXT NOT NULL)")
            db.execSQL("CREATE TABLE coords(qid INTEGER PRIMARY KEY, lat REAL NOT NULL, lon REAL NOT NULL)")
            db.execSQL("CREATE TABLE subjects(qid INTEGER NOT NULL, ord INTEGER NOT NULL, subject TEXT NOT NULL, PRIMARY KEY(qid, ord)) WITHOUT ROWID")
            db.execSQL("INSERT INTO meta VALUES ('kind', 'gqid'), ('schemaVersion', '1'), ('sourceSha256', 'x')")
            for ((path, qid, rank, subject) in articles) {
                db.execSQL("INSERT INTO articles VALUES (?, ?, ?, NULL)", arrayOf(path, qid, rank))
                db.execSQL("INSERT INTO subjects VALUES (?, 0, ?)", arrayOf(qid, subject))
            }
        }
    }, name)!!

    private fun time(name: String, vararg marks: List<Any>): TimeIndex = TimeIndex.open(File(tmp.root, "$name.gtime").also { f ->
        SQLiteDatabase.openOrCreateDatabase(f, null).use { db ->
            db.execSQL("CREATE TABLE meta(key TEXT PRIMARY KEY, value TEXT NOT NULL)")
            db.execSQL(
                "CREATE TABLE marks(qid INTEGER NOT NULL, path TEXT NOT NULL, title TEXT NOT NULL, kind INTEGER NOT NULL, y0 INTEGER NOT NULL, " +
                    "md0 INTEGER NOT NULL, y1 INTEGER, md1 INTEGER, prec INTEGER NOT NULL, lanes INTEGER NOT NULL, rank INTEGER NOT NULL, lat REAL, lon REAL)",
            )
            db.execSQL("INSERT INTO meta VALUES ('format', '1'), ('lanes', 'wars')")
            for ((path, qid, year, rank) in marks) db.execSQL("INSERT INTO marks VALUES (?, ?, ?, 0, ?, 0, NULL, NULL, 9, 0, ?, NULL, NULL)", arrayOf(qid, path, path, year, rank))
        }
    }, name)!!

    /** GRA-066: Explore keeps to the library's languages, as Search does, counts and all. */
    @Test fun aLanguageNotTickedShowsNoTitlesAndCountsNothingUntilItIsTicked() {
        // Atom is in both; Botijo and Lazarillo are only in the Spanish pack.
        val qids = QidIndexes(listOf(
            small("es", listOf("Átomo", 9121L, 95, "science"), listOf("Botijo", 7L, 90, "science"), listOf("Lazarillo", 8L, 80, "literature")),
            small("en", listOf("Atom", 9121L, 90, "science"), listOf("Kite", 42861L, 60, "science")),
        ))
        val times = TimeIndexes(listOf(time("es", listOf("Lazarillo", 8L, 1554, 80), listOf("Botijo", 7L, 1100, 90)), time("en", listOf("Kite", 42861L, 1100, 60))))
        val packs = flowOf(listOf(
            pack("en", "Wikipedia").copy(language = "eng") to null, pack("es", "Wikipedia en español").copy(language = "spa") to null,
        ))
        val languages = MutableStateFlow<Set<String>?>(setOf("en"))
        val sources = ExploreSources(
            qids = { qids }, times = { times }, picture = { _, _ -> null }, packs = packs, isWikipedia = { true },
            languages = languages, languageOf = { mapOf("en" to "eng", "es" to "spa")[it] },
        )
        val vm = ExploreViewModel(sources, today = { 0 }, language = { "en" })

        val en = vm.until { true }
        assertThat(en.articles).isEqualTo(2)
        assertThat(en.sources).containsExactly("Wikipedia")
        assertThat(en.doors.map { it.subject to it.count }).containsExactly(Subject.SCIENCE to 2)
        // The shared topic stays, by its English article.
        assertThat(en.doors.single().examples.map { it.path }).containsExactly("Atom", "Kite").inOrder()
        assertThat(en.featured!!.candidates.map { it.packId }.toSet()).containsExactly("en")
        assertThat(en.eras.map { it.era to it.count }).containsExactly(Era.MIDDLE_AGES to 1)
        assertThat(en.eras.single().examples.map { it.path }).containsExactly("Kite")
        // The counts are made once: the same indexes until something changes.
        runBlocking { assertThat(sources.qids()).isSameInstanceAs(sources.qids()) }

        languages.value = setOf("en", "es")
        val both = vm.until { it.articles == 4 && it.sources.size == 2 }
        assertThat(both.doors.map { it.subject to it.count }).containsExactly(Subject.SCIENCE to 3, Subject.LITERATURE to 1)
        assertThat(both.doors.flatMap { d -> d.examples.map { it.path } }).containsAtLeast("Botijo", "Lazarillo")
        assertThat(both.eras.sumOf { it.count }).isEqualTo(3)

        languages.value = setOf("en")
        assertThat(vm.until { it.articles == 2 && it.sources.size == 1 }.doors.map { it.subject }).containsExactly(Subject.SCIENCE)
    }

    @Test fun collectionsOfOtherLanguagesAreLeftOut() {
        val members = listOf(
            CollectionMember("c:classics", "Classics", listOf("literature"), language = "en"),
            CollectionMember("c:clasicos", "Clásicos", listOf("literature"), language = "es"),
            CollectionMember("c:libros", "Libros", listOf("literature"), pack = true, language = "spa"),
        )
        assertThat(collectionsBySubject(members, setOf("en")).getValue("literature").map { it.title }).containsExactly("Classics")
        assertThat(collectionsBySubject(members, setOf("en", "es")).getValue("literature")).hasSize(3)
        assertThat(collectionsBySubject(members).getValue("literature")).hasSize(3)
    }
}
