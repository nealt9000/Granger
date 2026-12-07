package app.granger.core.speech

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runTest

/** Plan G24: a text's language, and the voice that reads it. */
class VoiceForTextTest {
    private val owl = Voice(VoiceId.Granger("vits-piper-en_GB-granger_owl-medium"), "Owl", "en-GB")
    private val englishPhone = Voice(VoiceId.System("tts", "en-us-x-iom-local"), "iom", "en-US")
    private val spanishBest = Voice(VoiceId.System("tts", "es-us-x-sfb-local"), "sfb", "es-US")
    private val spanishOther = Voice(VoiceId.System("tts", "es-es-x-eea-local"), "eea", "es-ES")
    private val french = Voice(VoiceId.System("tts", "fr-fr-x-frc-local"), "frc", "fr-FR")
    private val all = listOf(owl, englishPhone, spanishBest, spanishOther, french)

    @Test fun primarySubtagsCompareAcrossForms() {
        assertEquals("es", TextLanguage.primary("es-419"))
        assertEquals("es", TextLanguage.primary("spa"))
        assertEquals("en", TextLanguage.primary("en_GB"))
        assertEquals("en", TextLanguage.primary(" EN "))
        assertNull(TextLanguage.primary(""))
        assertNull(TextLanguage.primary(null))
    }

    @Test fun theGuessTellsSpanishFromEnglishAndOtherwiseSaysNothing() {
        assertEquals("es", TextLanguage.guess("Don Quijote de la Mancha es una novela escrita por Miguel de Cervantes. Fue publicada en dos partes."))
        assertEquals("en", TextLanguage.guess("Mars is the fourth planet from the Sun. It is often called the Red Planet, and it has two moons."))
        assertNull(TextLanguage.guess("Mars"))                         // too little to tell
        assertNull(TextLanguage.guess("La Paz. Buenos Aires. The end."))  // neither clearly wins
        assertNull(TextLanguage.guess(""))
    }

    @Test fun theSourcesOwnLanguageWinsOverTheGuess() = runTest {
        val spanishWords = "El sol es una estrella. La luz del sol llega a la Tierra en ocho minutos."
        assertEquals("en", TextLanguage.of(TextReadSource("text:a", "A", spanishWords, language = "en-GB")))  // call 3
        assertEquals("es", TextLanguage.of(TextReadSource("text:b", "B", spanishWords)))
        assertNull(TextLanguage.of(TextReadSource("text:c", "C", "Mars.")))
    }

    @Test fun aSourceStillBeingWrittenIsNotWaitedFor() = runTest {
        val open = object : ReadSource {
            override val key = "text:open"
            override val title = "Open"
            override suspend fun utterances(from: ReadAddress?, limit: Int): List<Utterance> = awaitCancellation()
        }
        assertNull(TextLanguage.of(open))
    }

    @Test fun theChosenVoiceReadsItsOwnLanguageAndTextsOfUnknownLanguage() {
        assertEquals(VoiceForText.Pick(owl, VoiceForText.Why.CHOSEN, "en"), VoiceForText.pick(owl, "en", all))
        assertEquals(VoiceForText.Pick(owl, VoiceForText.Why.CHOSEN, null), VoiceForText.pick(owl, null, all))
        assertFalse(VoiceForText.pick(owl, null, all)!!.forLanguage)
    }

    @Test fun aSpanishTextGoesToThePhonesBestSpanishVoiceOrThePickedOne() {
        val auto = VoiceForText.pick(owl, "es", all)!!
        assertEquals(spanishBest, auto.voice)
        assertEquals(VoiceForText.Why.PHONE, auto.why)
        assertTrue(auto.forLanguage)
        assertEquals(spanishOther, VoiceForText.pick(owl, "es-MX", all, picked = spanishOther.id)!!.voice)
        // A picked voice that's gone: Automatic.
        assertEquals(spanishBest, VoiceForText.pick(owl, "es", all, picked = VoiceId.System("tts", "gone"))!!.voice)
        // The chosen voice is already Spanish: it reads.
        assertEquals(VoiceForText.Why.CHOSEN, VoiceForText.pick(spanishOther, "es", all)!!.why)
    }

    @Test fun aGrangerVoiceInTheLanguageComesBeforeThePhones() {
        val spanishGranger = Voice(VoiceId.Granger("vits-piper-es_MX-granger_owl-medium"), "Búho", "es-MX")
        val pick = VoiceForText.pick(owl, "es", all + spanishGranger, picked = spanishOther.id)!!
        assertEquals(spanishGranger, pick.voice)
        assertEquals(VoiceForText.Why.GRANGER, pick.why)
    }

    @Test fun withNoVoiceForTheLanguageTheChosenOneReads() {
        val pick = VoiceForText.pick(owl, "es", listOf(owl, englishPhone))!!
        assertEquals(owl, pick.voice)
        assertEquals(VoiceForText.Why.NO_VOICE, pick.why)
        assertFalse(pick.forLanguage)
        // Other languages follow the same rule (call 2).
        assertEquals(french, VoiceForText.pick(owl, "fr", all)!!.voice)
        assertEquals(VoiceForText.Why.NO_VOICE, VoiceForText.pick(owl, "de", all)!!.why)
    }

    @Test fun withNoChosenVoiceASpanishVoiceStillReadsSpanish() {
        assertEquals(spanishBest, VoiceForText.pick(null, "es", all)!!.voice)
        assertNull(VoiceForText.pick(null, "de", all))
        assertNull(VoiceForText.pick(null, null, all))
    }

    @Test fun theNoteIsShownOnceForSpanishOnly() {
        var noted = false
        val notes = NoVoiceNotes(object : NoVoiceNotePrefs {
            override var noted: Boolean
                get() = noted
                set(value) { noted = value }
        })
        notes.picked(VoiceForText.Pick(owl, VoiceForText.Why.NO_VOICE, "de"))
        assertNull(notes.note.value)                                    // call 2: no note for other languages
        notes.picked(VoiceForText.Pick(spanishBest, VoiceForText.Why.PHONE, "es"))
        assertNull(notes.note.value)                                    // a Spanish voice reads: nothing to say
        notes.picked(VoiceForText.Pick(owl, VoiceForText.Why.NO_VOICE, "es"))
        assertEquals(NoVoiceNote("es", "Owl"), notes.note.value)
        notes.dismiss()
        assertNull(notes.note.value)
        assertTrue(noted)
        notes.picked(VoiceForText.Pick(owl, VoiceForText.Why.NO_VOICE, "es"))
        assertNull(notes.note.value)                                    // once
    }
}
