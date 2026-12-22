package app.granger.offers

import android.view.View
import android.view.ViewGroup
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebView
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.granger.FakeCatalogSource
import app.granger.FakeDownloads
import app.granger.core.catalog.Catalog
import app.granger.core.catalog.Onboarding
import app.granger.core.catalog.PackEntry
import app.granger.core.library.HistoryEntry
import app.granger.core.library.Pack
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

/** Plan GX: the map (G21), WikiMed (G22) and Wiktionary (G19) offers on Android, each once, with its size. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h800dp")
class KeepOfferDialogTest {
    @get:Rule val compose = createComposeRule()

    private fun pack(id: String, title: String, domain: String, size: Long, zim: String = id, flavour: String = "", subjectOf: String = "", language: String = "en", featured: Boolean = true) = PackEntry(
        id = id, title = title, category = "Other", language = language, sizeBytes = size, sha256 = "0".repeat(64),
        urls = listOf("https://download.kiwix.org/zim/x/$id.zim"), snapshotDate = "2026-11-01", license = "CC-BY-SA", hasFulltextIndex = true,
        zimUuid = "u-$id", zimName = zim, domain = domain, flavour = flavour, featured = featured, family = if (domain == "maps") "maps" else "wikipedia", subjectOf = subjectOf,
    )

    private val peru = pack("maps_en_peru", "Peru", "maps", 543_000_000)
    private val wikimed = pack("wikipedia_en_medicine_nopic", "WikiMed (no pictures)", "medicine", 1_047_708_415, "wikipedia_en_medicine", "nopic", "wikipedia_en")
    private val wikt = pack("wiktionary_en_all_nopic", "Wiktionary", "reference", 9_156_000_000, "wiktionary_en_all", "nopic")
    private val catalog = Catalog(formatVersion = 1, generatedAt = "2026-11-01T00:00:00Z", packs = listOf(peru, wikimed, wikt), onboarding = Onboarding())

    private class Prefs : KeepOfferPrefs {
        val done = HashSet<KeepOfferKind>()
        override fun answered(kind: KeepOfferKind) = kind in done
        override fun setAnswered(kind: KeepOfferKind) { done += kind }
    }

    private val prefs = Prefs()
    private val downloads = FakeDownloads()
    private val offers = KeepOffers(
        prefs, FakeCatalogSource(catalog), MutableStateFlow(emptyList<Pack>()), downloads, { listOf("en") }, { "PE" },
        MutableStateFlow(emptyList<HistoryEntry>()), root = { "/storage/granger" }, wifiOnly = { false },
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
    )

    @Test fun theMapOfferSaysTheCountryAndSizeAndKeepQueuesIt() {
        compose.setContent { KeepOfferDialog(offers) }
        offers.shelfOpened("maps")
        compose.onNodeWithText("Keep the map of Peru?").assertIsDisplayed()
        compose.onNodeWithText("Asked once. Get more has it whenever you want it.").assertIsDisplayed()
        compose.onNodeWithText("Keep · 543 MB").performClick()
        compose.waitForIdle()
        assertThat(downloads.enqueued.map { it.first }).containsExactly(peru.id)
        assertThat(prefs.done).containsExactly(KeepOfferKind.MAP)
        compose.onNodeWithTag(KeepOfferTags.DIALOG).assertDoesNotExist()
    }

    @Test fun wikiMedNotNowIsTheAnswerToo() {
        compose.setContent { KeepOfferDialog(offers) }
        offers.shelfOpened("medicine")
        compose.onNodeWithText("Keep WikiMed?").assertIsDisplayed()
        compose.onNodeWithText("Not now").performClick()
        compose.waitForIdle()
        assertThat(downloads.enqueued).isEmpty()
        assertThat(prefs.done).containsExactly(KeepOfferKind.MEDICINE)
        offers.shelfOpened("medicine")
        compose.onNodeWithTag(KeepOfferTags.DIALOG).assertDoesNotExist()
    }

    @Test fun theOnlineDefineSheetOffersWiktionaryOnce() {
        val shown = MutableStateFlow(0)
        compose.setContent {
            val n = shown.collectAsState().value
            OnlineDefineDialog(OnlineDefinition("casa$n", "https://en.m.wiktionary.org/wiki/casa#Spanish"), offers) {}
        }
        compose.onNodeWithText("casa0").assertIsDisplayed()
        compose.onNodeWithText("From Wiktionary online.").assertIsDisplayed()
        compose.onNodeWithText("Keep Wiktionary to look words up with no signal.").assertIsDisplayed()
        compose.onNodeWithText("Keep · 9.2 GB").assertIsDisplayed()
        compose.onNodeWithTag(OnlineDefineTags.LATER).performClick()
        compose.onNodeWithTag(OnlineDefineTags.OFFER).assertDoesNotExist()
        assertThat(prefs.done).containsExactly(KeepOfferKind.DICTIONARY)
        shown.value = 1
        compose.onNodeWithText("casa1").assertIsDisplayed()
        compose.onNodeWithTag(OnlineDefineTags.OFFER).assertDoesNotExist()
    }

    /** A dead renderer closes the app unless the page takes it; the sheet stays, on the page shown last. */
    @Test fun aDeadRendererOpensTheOnlineDefinePageAgain() {
        compose.setContent { OnlineDefineDialog(OnlineDefinition("casa", "https://en.m.wiktionary.org/wiki/casa"), offers) {} }
        val dead = compose.runOnIdle { sheetWebView() }
        val killed = object : RenderProcessGoneDetail() {
            override fun didCrash() = false
            override fun rendererPriorityAtExit() = 0
        }
        compose.runOnUiThread {
            dead.webViewClient.doUpdateVisitedHistory(dead, "https://en.m.wiktionary.org/wiki/casar", false)
            assertThat(dead.webViewClient.onRenderProcessGone(dead, killed)).isTrue()
        }
        val fresh = compose.runOnIdle { sheetWebView() }
        assertThat(fresh).isNotSameInstanceAs(dead)
        assertThat(shadowOf(fresh).lastLoadedUrl).isEqualTo("https://en.m.wiktionary.org/wiki/casar")
        assertThat(shadowOf(dead).wasDestroyCalled()).isTrue()
        compose.onNodeWithText("casa").assertIsDisplayed()
    }

    private fun sheetWebView(): WebView {
        fun find(view: View): WebView? = view as? WebView
            ?: (view as? ViewGroup)?.let { group -> (0 until group.childCount).firstNotNullOfOrNull { find(group.getChildAt(it)) } }
        return find(ShadowDialog.getLatestDialog().window!!.decorView)!!
    }

    @Test fun aSpanishStartIsToldPlainlyThatThePhonesVoiceReads() {
        val owl = app.granger.core.catalog.VoiceEntry(
            id = app.granger.voice.StartOffers.OWL_VOICE, title = "Owl", engine = "piper", language = "en-GB", sizeBytes = 67_464_428,
            sha256 = "0".repeat(64), url = "https://example.org/owl.zip", license = "CC0",
        )
        val reading = MutableStateFlow<app.granger.core.speech.VoiceId?>(null)
        val start = app.granger.voice.StartOffers(
            object : app.granger.voice.StartOfferPrefs { override var voiceOffered = false },
            FakeCatalogSource(catalog.copy(voices = listOf(owl))), downloads, reading, meaningSearch = false,
            root = { "/storage/granger" }, wifiOnly = { false }, scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
            language = { "es" },
        )
        compose.setContent { app.granger.voice.StartOfferDialog(start) }
        reading.value = app.granger.core.speech.VoiceId.System("com.google.android.tts", "es-es-x-eea-local")
        compose.onNodeWithText("Reading in the phone's voice").assertIsDisplayed()
        compose.onNodeWithText("Granger has no voice in Spanish yet, so the phone's own voice reads aloud. You can change it in the phone's settings.").assertIsDisplayed()
        compose.onNodeWithText("Get the voice · 67 MB").assertDoesNotExist()
        compose.onNodeWithText("OK").performClick()
        compose.waitForIdle()
        assertThat(start.offer.value).isNull()
        assertThat(downloads.enqueued).isEmpty()
    }
}
