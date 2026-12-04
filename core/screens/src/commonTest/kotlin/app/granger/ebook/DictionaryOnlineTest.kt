package app.granger.ebook

import app.granger.core.library.Pack
import app.granger.core.library.PackStatus
import kotlin.test.Test
import kotlin.test.assertEquals

/** Plan GX, G19: with no Wiktionary kept, Define uses the online Wiktionary while Granger is online. */
class DictionaryOnlineTest {
    private fun pack(name: String) = Pack(
        id = "uuid-$name", filePath = "/p/$name.zim", title = name, description = "", language = "eng", date = "2026-11-01",
        sizeBytes = 1, hasFulltextIndex = true, status = PackStatus.OK, addedAt = 0, name = name,
    )

    @Test fun aKeptWiktionaryComesFirstThenOnlineThenThePhonesOwn() {
        assertEquals(DictionaryChoice.Wiktionary("uuid-wiktionary_en_all"), Dictionary.choose(listOf(pack("wiktionary_en_all")), hasProcessTextHandler = true, online = true))
        assertEquals(DictionaryChoice.Online, Dictionary.choose(listOf(pack("wikipedia_en_top")), hasProcessTextHandler = true, online = true))
        assertEquals(DictionaryChoice.ProcessText, Dictionary.choose(emptyList(), hasProcessTextHandler = true, online = false), "offline: the phone's own")
        assertEquals(DictionaryChoice.None, Dictionary.choose(emptyList(), hasProcessTextHandler = false, online = false))
    }

    @Test fun theOnlinePageIsTheMainLanguagesWiktionaryAtTheBooksSection() {
        assertEquals("https://en.m.wiktionary.org/wiki/casa#Spanish", Dictionary.onlineUrl("casa", "es", listOf("en")))
        assertEquals("https://en.m.wiktionary.org/wiki/house#English", Dictionary.onlineUrl("house", null, listOf("en")))
        assertEquals("https://es.m.wiktionary.org/wiki/ni%C3%B1o#Espa%C3%B1ol", Dictionary.onlineUrl("niño", "spa", listOf("es", "en")))
        assertEquals("https://en.m.wiktionary.org/wiki/ice_cream#English", Dictionary.onlineUrl(" ice cream ", "en", emptyList()))
    }
}
