package app.granger.voice

import app.granger.core.catalog.VoiceEntry
import app.granger.core.downloads.DownloadRecord
import app.granger.core.downloads.DownloadState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The first-read-aloud offer's pick (Plan LB F4b): the Owl voice, unless a Granger voice is here or coming. */
class StartOffersTest {
    private fun voice(id: String) = VoiceEntry(
        id = id, title = id, engine = "piper", language = "en_GB", sizeBytes = 67_000_000, sha256 = "0".repeat(64),
        url = "https://example.org/$id.zip", license = "CC0",
    )

    private val voices = listOf(voice("vits-piper-en_US-ljspeech-medium"), voice(StartOffers.OWL_VOICE))

    @Test fun theOwlIsOfferedWhenNoGrangerVoiceIsHere() {
        assertEquals(StartOffers.OWL_VOICE, StartOffers.pick(voices, emptyList())?.id)
    }

    @Test fun nothingIsOfferedWhenAGrangerVoiceIsHereOrComing() {
        val queued = record("vits-piper-en_US-ljspeech-medium", DownloadState.QUEUED)
        assertNull(StartOffers.pick(voices, listOf(queued)))
        assertNull(StartOffers.pick(voices, listOf(record(StartOffers.OWL_VOICE, DownloadState.INSTALLED))))
        assertEquals(StartOffers.OWL_VOICE, StartOffers.pick(voices, listOf(record(StartOffers.OWL_VOICE, DownloadState.FAILED)))?.id, "a failed try is offered again")
    }

    @Test fun aCatalogWithoutTheOwlOffersNothing() {
        assertNull(StartOffers.pick(listOf(voice("other")), emptyList()))
    }

    private fun record(id: String, state: DownloadState) = DownloadRecord(
        itemId = id, hash = "0".repeat(64), kind = app.granger.core.downloads.ItemKind.VOICE, title = id, urls = listOf("https://example.org/$id"),
        sizeBytes = 1, filePath = "/v/$id", snapshotDate = "", wifiOnly = false, state = state, createdAt = 0, updatedAt = 0,
    )
}
