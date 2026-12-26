package app.granger.credits

import app.granger.core.catalog.BookEntry
import app.granger.core.catalog.BookSet
import app.granger.core.catalog.Catalog
import app.granger.core.catalog.ModelEntry
import app.granger.core.catalog.ModelRole
import app.granger.core.catalog.PackEntry
import app.granger.core.catalog.VoiceEntry
import app.granger.core.downloads.DownloadRecord
import app.granger.core.downloads.DownloadState
import app.granger.core.downloads.ItemKind
import app.granger.core.library.Book
import app.granger.core.library.BookIds
import app.granger.core.library.BookOrigin
import app.granger.core.library.Pack
import app.granger.core.library.PackStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CreditsTest {
    private fun packEntry(id: String, license: String = "CC BY-SA 4.0", provider: String = "", zimName: String = id) = PackEntry(
        id = id, title = "Title $id", category = "Other", language = "en", sizeBytes = 1, sha256 = "0".repeat(64),
        urls = listOf("https://download.kiwix.org/zim/other/$id.zim"), snapshotDate = "2026-11-01", license = license,
        hasFulltextIndex = true, zimUuid = "u-$id", zimName = zimName, provider = provider,
    )

    private fun bookEntry(id: String, collection: String) = BookEntry(
        id = id, title = id, category = "Fiction", language = "en", sizeBytes = 1, sha256 = "0".repeat(64),
        urls = listOf("https://example.org/$id.epub"), releaseDate = "2026-11-01", license = "Public domain (US)", collection = collection,
    )

    private val catalog = Catalog(
        formatVersion = 1, generatedAt = "2026-11-01T00:00:00Z",
        packs = listOf(packEntry("wiki"), packEntry("maps_en_peru", "ODbL 1.0"), packEntry("pg", "Public domain (US)", "Project Gutenberg")),
        books = listOf(bookEntry("gc-odyssey", "granger-classics")),
        bookSets = listOf(
            BookSet("asb", provider = "African Storybook Initiative", license = "CC BY 4.0", books = listOf(bookEntry("asb-1", "asb").copy(license = "", bookSet = "asb"))),
        ),
        models = listOf(
            ModelEntry(
                id = "gemma", title = "Gemma", role = ModelRole.SMALL, fileName = "g.litertlm", sizeBytes = 1, sha256 = "1".repeat(64),
                url = "https://huggingface.co/litert-community/gemma/resolve/abc/g.litertlm", license = "Apache-2.0", minRamGb = 6, evalPassed = true,
            ),
        ),
        voices = listOf(
            VoiceEntry(
                id = "owl", title = "Owl", engine = "piper", language = "en-GB", sizeBytes = 1, sha256 = "2".repeat(64),
                url = "https://github.com/nealt9000/Granger/releases/download/voices-v1/owl.zip",
                license = "CC BY 4.0 (LibriTTS-R text)", attribution = "Trained for Granger",
            ),
        ),
    )

    private fun pack(id: String, name: String = id, title: String = id, status: PackStatus = PackStatus.OK) = Pack(
        id = id, filePath = "/p/$id.zim", title = title, description = "", language = "eng", date = "2026-11", sizeBytes = 1,
        hasFulltextIndex = true, status = status, addedAt = 0, name = name,
    )

    private fun book(origin: BookOrigin, ref: String, hidden: Boolean = false, author: String = "") = Book(
        id = BookIds.of(origin, ref), origin = origin, sourceRef = ref, filePath = "/b/$ref", title = ref, author = author, translator = "",
        date = "", language = "en", subjects = "", description = "", coverPath = null, sizeBytes = 1, status = PackStatus.OK,
        indexedAt = null, addedAt = 0, hidden = hidden,
    )

    private fun record(id: String, kind: ItemKind, state: DownloadState = DownloadState.INSTALLED) = DownloadRecord(
        itemId = id, hash = id, kind = kind, title = "Record $id", urls = emptyList(), sizeBytes = 1, filePath = "/d/$id",
        snapshotDate = "", wifiOnly = false, state = state, bytesDone = 1, error = null, createdAt = 0, updatedAt = 0,
    )

    private fun items(section: CreditSection, groups: List<CreditGroup>) = groups.firstOrNull { it.section == section }?.items.orEmpty()

    @Test fun nothingInstalledMakesNoGroups() {
        assertTrue(installedCredits(catalog, emptyList(), emptyList(), emptyList()).isEmpty())
    }

    @Test fun packsCarryTheCatalogsSourceAndLicence() {
        val groups = installedCredits(
            catalog, emptyList(),
            listOf(pack("u-wiki", name = "wiki"), pack("new", name = "maps_en_peru"), pack("u-pg", name = "pg"), pack("gone", status = PackStatus.MISSING)),
            emptyList(),
        )
        val packs = items(CreditSection.PACKS, groups).associateBy { it.id }
        assertEquals(setOf("u-wiki", "new", "u-pg"), packs.keys)
        assertEquals("Kiwix", packs.getValue("u-wiki").source)
        assertEquals("https://creativecommons.org/licenses/by-sa/4.0/", packs.getValue("u-wiki").licenceUrl)
        assertEquals("", packs.getValue("u-wiki").credit)
        assertEquals("© OpenStreetMap contributors", packs.getValue("new").credit, "a newer snapshot, matched by its ZIM name")
        assertEquals("ODbL 1.0", packs.getValue("new").licence)
        assertEquals("Project Gutenberg", packs.getValue("u-pg").source)
    }

    @Test fun aPackTheCatalogDoesNotKnowSaysNothingItCannotBackUp() {
        val own = items(CreditSection.PACKS, installedCredits(catalog, emptyList(), listOf(pack("mine", title = "My ZIM")), emptyList())).single()
        assertEquals("My ZIM", own.title)
        assertNull(own.source)
        assertEquals("", own.licence)
        assertNull(own.licenceUrl)
    }

    @Test fun booksListTheShelvesDownloadsOnly() {
        val books = listOf(
            book(BookOrigin.GRANGER, "gc-odyssey", author = "Homer"), book(BookOrigin.GRANGER, "asb-1"),
            book(BookOrigin.ARCHIVE_ORG, "someitem"), book(BookOrigin.IMPORT, "abc"), book(BookOrigin.KIWIX, "pack/key"),
            book(BookOrigin.GRANGER, "hidden", hidden = true),
        )
        val listed = items(CreditSection.BOOKS, installedCredits(catalog, emptyList(), emptyList(), books)).associateBy { it.title }
        assertEquals(setOf("gc-odyssey", "asb-1", "someitem"), listed.keys)
        assertEquals("Granger Classics", listed.getValue("gc-odyssey").source)
        assertEquals("Homer", listed.getValue("gc-odyssey").credit)
        assertNull(listed.getValue("gc-odyssey").licenceUrl, "public domain is not a licence with a page")
        assertEquals("African Storybook Initiative", listed.getValue("asb-1").source)
        assertEquals("CC BY 4.0", listed.getValue("asb-1").licence, "the set's, when the book states none")
        assertEquals("Internet Archive", listed.getValue("someitem").source)
        assertEquals("", listed.getValue("someitem").licence)
    }

    @Test fun modelsAndVoicesComeFromTheirDownloads() {
        val records = listOf(
            record("gemma", ItemKind.MODEL), record("owl", ItemKind.VOICE), record("retired", ItemKind.VOICE),
            record("half", ItemKind.MODEL, DownloadState.RUNNING),
        )
        val groups = installedCredits(catalog, records, emptyList(), emptyList())
        assertEquals(listOf(CreditSection.MODELS, CreditSection.VOICES), groups.map { it.section })
        val model = items(CreditSection.MODELS, groups).single()
        assertEquals("Hugging Face (litert-community)", model.source)
        assertEquals("https://www.apache.org/licenses/LICENSE-2.0", model.licenceUrl)
        val (owl, retired) = items(CreditSection.VOICES, groups)
        assertEquals("GitHub (nealt9000/Granger)", owl.source)
        assertEquals("Trained for Granger", owl.credit)
        assertEquals("https://creativecommons.org/licenses/by/4.0/", owl.licenceUrl)
        assertEquals("Record retired", retired.title)
        assertEquals("", retired.licence)
    }

    @Test fun onlyAStringNamingOneLicenceGetsALink() {
        assertEquals("https://creativecommons.org/licenses/by-nc-sa/2.0/uk/", licenceUrl("CC BY-NC-SA 2.0 UK"))
        assertEquals("https://creativecommons.org/publicdomain/zero/1.0/", licenceUrl("CC0 1.0 / Public Domain"))
        assertEquals("https://opendatacommons.org/licenses/odbl/1-0/", licenceUrl("ODbL 1.0"))
        listOf(
            "", "Not stated by the source", "Public domain (US)", "CC BY-SA", "GFDL", "GFDL & MIT",
            "Open licenses, per project (MIT, Apache, BSD, CC)", "Mixed open licenses (mostly CC BY-NC-SA 4.0)",
            "CC BY 4.0 (sims published before 2026-03-29); CC BY-NC 4.0 (later sims)", "CC BY / CC BY-SA (per work)",
            "Mixed: CC BY-SA, CC BY, Public Domain (per score)",
        ).forEach { assertNull(licenceUrl(it), it) }
    }
}
