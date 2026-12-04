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

/** Plan GX, G20: a start in another language is offered a voice in it, or told plainly that the phone's voice reads. */
class StartOffersLanguageTest {
    private fun voice(id: String, language: String) = VoiceEntry(
        id = id, title = id, engine = "piper", language = language, sizeBytes = 67_000_000, sha256 = "0".repeat(64),
        url = "https://example.org/$id.zip", license = "CC0",
    )

    private val english = listOf(voice("vits-piper-en_US-ljspeech-medium", "en-US"), voice(StartOffers.OWL_VOICE, "en-GB"))

    @Test fun englishIsOfferedTheOwl() {
        assertEquals(StartOffers.VoicePick.Offer(english[1]), StartOffers.pickFor(english, emptyList(), "en"))
    }

    @Test fun spanishWithNoSpanishVoiceIsToldThePhonesVoiceReads() {
        assertEquals(StartOffers.VoicePick.PhoneVoice, StartOffers.pickFor(english, emptyList(), "es"))
        val offer = StartOffer(null, null, "es")
        assertEquals(true, offer.phoneVoiceOnly)
        assertEquals(0L, offer.voiceBytes)
    }

    @Test fun spanishIsOfferedASpanishVoiceGrangersFirst() {
        val es = voice("vits-piper-es_MX-ald-medium", "es-MX")
        val granger = voice("vits-piper-es_419-granger_lechuza-medium", "es-419")
        assertEquals(StartOffers.VoicePick.Offer(granger), StartOffers.pickFor(english + es + granger, emptyList(), "es"))
        assertEquals(StartOffers.VoicePick.Offer(es), StartOffers.pickFor(english + es, emptyList(), "es"))
    }

    @Test fun aSpanishVoiceHereOrComingMeansNoOffer() {
        val es = voice("vits-piper-es_MX-ald-medium", "es-MX")
        val queued = app.granger.core.downloads.DownloadRecord(
            itemId = es.id, hash = "0".repeat(64), kind = app.granger.core.downloads.ItemKind.VOICE, title = es.id, urls = listOf("https://example.org"),
            sizeBytes = 1, filePath = "/v", snapshotDate = "", wifiOnly = false, state = DownloadState.QUEUED, createdAt = 0, updatedAt = 0,
        )
        assertEquals(StartOffers.VoicePick.None, StartOffers.pickFor(english + es, listOf(queued), "es"))
    }
}
