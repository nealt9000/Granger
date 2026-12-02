package app.granger.ebook

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Plan I8 G15: the wiki reader's "Wikipedia's own look" is off by default and kept with the other reading prefs. */
class WikiOwnLookTest {
    @Test fun ownLookIsOffByDefaultAndKept() {
        val kept = mutableMapOf<String, Any>()
        val store = ReadingPrefsStore(read = { kept[it] }, write = { kept.putAll(it) })
        assertFalse(store.prefs.value.wikiOwnLook)
        store.update(store.prefs.value.copy(wikiOwnLook = true))
        assertEquals(true, kept[ReadingPrefsStore.KEY_WIKI_OWN_LOOK], "stored as a boolean, as Android's switches are")
        assertTrue(ReadingPrefsStore(read = { kept[it] }).prefs.value.wikiOwnLook, "read back after a restart")
        // Turning it on changes nothing else.
        assertEquals(ReadingPrefs().copy(wikiOwnLook = true).copy(appNight = store.prefs.value.appNight), store.prefs.value)
        store.update(store.prefs.value.copy(wikiOwnLook = false))
        assertFalse(ReadingPrefsStore(read = { kept[it] }).prefs.value.wikiOwnLook)
        // A string, as an older store may hold one, still reads.
        assertTrue(ReadingPrefsStore(read = { if (it == ReadingPrefsStore.KEY_WIKI_OWN_LOOK) "true" else null }).prefs.value.wikiOwnLook)
    }
}
