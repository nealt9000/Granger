package app.granger.settings

import app.granger.UiText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The knowledge languages and the Language screen's section, shared (Plan I7 Task 1). */
@OptIn(ExperimentalCoroutinesApi::class)
class LanguageSettingsModelTest {
    private class MemoryPrefs(override var languages: List<String>? = null, override var keepEnglish: Boolean = false) : KnowledgePrefs

    @BeforeTest fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @AfterTest fun tearDown() = Dispatchers.resetMain()

    @Test fun theDefaultIsTheAppLanguageWhenTheCatalogHasIt() = runTest {
        val prefs = MemoryPrefs()
        val supported = MutableStateFlow(listOf("en", "es"))
        val knowledge = KnowledgeLanguagesModel(prefs, MutableStateFlow("es-MX"), supported)
        assertEquals(listOf("es"), knowledge.languages.first())

        knowledge.set(listOf("EN", "es", "en"))
        assertEquals(listOf("en", "es"), prefs.languages)
        assertEquals(listOf("en", "es"), knowledge.languages.first())
        knowledge.set(emptyList())
        assertNull(prefs.languages)
        assertEquals(listOf("es"), KnowledgeLanguagesModel(prefs, MutableStateFlow("es"), supported).languages.first())
    }

    @Test fun choosingSpanishKeepsEnglishWhenItWasALibraryLanguage() = runTest {
        val prefs = MemoryPrefs()
        val app = MutableStateFlow("en")
        val supported = MutableStateFlow(listOf("en", "es"))
        val seen = mutableListOf<List<String>>()
        val job = launch(UnconfinedTestDispatcher(testScheduler)) { KnowledgeLanguagesModel(prefs, app, supported).languages.collect { seen += it } }
        app.value = "es"
        assertEquals(listOf(listOf("en"), listOf("es", "en")), seen)
        // Back to English: as it was.
        app.value = "en"
        assertEquals(listOf("en"), seen.last())
        assertNull(prefs.languages) // still the default, not a choice
        job.cancel()
    }

    @Test fun englishIsKeptWhenTheAppRestartsInSpanish() = runTest {
        // The iPhone's language, and Android's in the phone's own Settings, change between two runs of the app.
        val prefs = MemoryPrefs()
        val supported = MutableStateFlow(listOf("en", "es"))
        assertEquals(listOf("en"), KnowledgeLanguagesModel(prefs, MutableStateFlow("en"), supported).languages.first())
        val again = KnowledgeLanguagesModel(prefs, MutableStateFlow("es"), supported)
        assertEquals(listOf("es", "en"), again.languages.first())
        // Unticking English is a choice, and it stays unticked.
        again.set(listOf("es"))
        assertEquals(listOf("es"), KnowledgeLanguagesModel(prefs, MutableStateFlow("es"), supported).languages.first())
    }

    @Test fun aSpanishAppFromTheStartStaysSpanishOnly() = runTest {
        val prefs = MemoryPrefs()
        val supported = MutableStateFlow(emptyList<String>())
        val knowledge = KnowledgeLanguagesModel(prefs, MutableStateFlow("es"), supported)
        assertEquals(listOf("en"), knowledge.languages.first()) // only the fallback before the catalog loads
        supported.value = listOf("en", "es")
        assertEquals(listOf("es"), knowledge.languages.first())
    }

    @Test fun anUntickedEnglishIsNotBroughtBack() = runTest {
        val prefs = MemoryPrefs(listOf("es"))
        val app = MutableStateFlow("en")
        val knowledge = KnowledgeLanguagesModel(prefs, app, MutableStateFlow(listOf("en", "es")))
        assertEquals(listOf("es"), knowledge.languages.first())
        app.value = "es"
        assertEquals(listOf("es"), knowledge.languages.first())
    }

    @Test fun theSectionShowsOnlyWithMoreThanOneLanguage() {
        assertFalse(LanguageSettingsUi(listOf("en"), listOf("en")).showLibrary)
        val ui = LanguageSettingsUi(listOf("es", "en"), listOf("en", "es"))
        assertTrue(ui.showLibrary)
        val (en, es) = ui.rows
        assertEquals(LibraryLanguageRow("en", on = true, locked = false, note = null, canMakeMain = true), en)
        assertEquals(LibraryLanguageRow("es", on = true, locked = false, note = UiText.Res("settings_language_main"), canMakeMain = false), es)
        // The last one ticked stays ticked, and with one on there's no "Main language" line.
        assertEquals(LibraryLanguageRow("es", on = true, locked = true, note = null, canMakeMain = false), LanguageSettingsUi(listOf("es"), listOf("en", "es")).rows[1])
    }

    @Test fun theModelTogglesAndMakesMain() = runTest {
        val knowledge = KnowledgeLanguagesModel(MemoryPrefs(), MutableStateFlow("en"), MutableStateFlow(listOf("en", "es")))
        val model = LanguageSettingsModel(knowledge)
        val job = launch(UnconfinedTestDispatcher(testScheduler)) { model.ui.collect {} }
        assertEquals(listOf("en"), model.ui.value.chosen)

        model.toggle("en") // the last one stays
        assertEquals(listOf("en"), model.ui.value.chosen)
        model.toggle("es")
        assertEquals(listOf("en", "es"), model.ui.value.chosen)
        model.makeMain("es")
        assertEquals(listOf("es", "en"), model.ui.value.chosen)
        model.toggle("es")
        assertEquals(listOf("en"), model.ui.value.chosen)
        job.cancel()
    }
}
