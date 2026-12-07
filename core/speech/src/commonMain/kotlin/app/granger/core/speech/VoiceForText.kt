package app.granger.core.speech

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Which voice reads a text (Plan G24): the chosen voice reads every text in its own language, and a text in another
 * language goes to a voice that speaks it. Chosen once per source, when reading starts (call 1: never per sentence);
 * the choice in Settings stays as it is.
 */
object VoiceForText {
    /** Why [Pick.voice] reads. */
    enum class Why {
        /** The chosen voice: the text is in its language, or the text's language isn't known. */
        CHOSEN,
        /** One of Granger's voices in the text's language. */
        GRANGER,
        /** The phone's voice for the text's language: the one picked in Settings, else the best offline one. */
        PHONE,
        /** Nothing here speaks the text's language: the chosen voice reads it anyway. */
        NO_VOICE,
    }

    /** The voice that reads a text in [language] (null: not known), and why. */
    data class Pick(val voice: Voice, val why: Why, val language: String?) {
        /** Read by a voice other than the chosen one because of the text's language: the player says so (design 7). */
        val forLanguage: Boolean get() = why == Why.GRANGER || why == Why.PHONE
    }

    /**
     * The rule (design 3): [chosen] when the text's [language] is its own or isn't known; else a Granger voice in that
     * language; else the phone's ([picked] when it's here, else the first of [voices] in that language, which lists the
     * phone's voices best first); else [chosen] ([Why.NO_VOICE]). Null only when there's no [chosen] voice and nothing
     * speaks the language either.
     */
    fun pick(chosen: Voice?, language: String?, voices: List<Voice>, picked: VoiceId? = null): Pick? {
        val lang = TextLanguage.primary(language)
        if (chosen != null && (lang == null || TextLanguage.primary(chosen.language) == lang)) return Pick(chosen, Why.CHOSEN, lang)
        if (lang != null) {
            val inLang = voices.filter { TextLanguage.primary(it.language) == lang }
            inLang.firstOrNull { it.id is VoiceId.Granger }?.let { return Pick(it, Why.GRANGER, lang) }
            val phone = inLang.filter { it.id is VoiceId.System }
            (phone.firstOrNull { it.id == picked } ?: phone.firstOrNull())?.let { return Pick(it, Why.PHONE, lang) }
        }
        return chosen?.let { Pick(it, Why.NO_VOICE, lang) }
    }
}

/** Whether the no-Spanish-voice note has been shown (Plan G24): Android keeps it in SharedPreferences, the iPhone in UserDefaults. */
interface NoVoiceNotePrefs {
    var noted: Boolean
}

/** The note's words: the text's [language] has no voice here, so [voiceTitle] (the chosen voice) reads it. */
data class NoVoiceNote(val language: String, val voiceTitle: String)

/**
 * The one-time note (design 6): the first time a Spanish text is read and nothing here speaks Spanish. Other languages
 * get no note (call 2). [dismiss] answers it, once for good.
 */
class NoVoiceNotes(private val prefs: NoVoiceNotePrefs) {
    private val _note = MutableStateFlow<NoVoiceNote?>(null)

    /** The note to show now; null once dismissed, and while there's none. */
    val note: StateFlow<NoVoiceNote?> = _note.asStateFlow()

    /** The player picked [pick] for a text it now reads. */
    fun picked(pick: VoiceForText.Pick) {
        if (pick.why != VoiceForText.Why.NO_VOICE || pick.language !in NOTED || prefs.noted || _note.value != null) return
        _note.value = NoVoiceNote(pick.language ?: return, pick.voice.title)
    }

    fun dismiss() {
        if (_note.value == null) return
        prefs.noted = true
        _note.value = null
    }

    companion object {
        /** The languages Granger has besides English (call 2). */
        val NOTED = setOf(TextLanguage.SPANISH)
    }
}
