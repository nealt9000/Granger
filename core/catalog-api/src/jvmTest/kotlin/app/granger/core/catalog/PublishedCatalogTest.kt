package app.granger.core.catalog

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.io.File
import java.util.Base64

/** The catalog in catalog/ must verify with the committed key and lose no entries to validation. */
class PublishedCatalogTest {
    private fun repoFile(path: String): File {
        var dir: File? = File("").absoluteFile
        while (dir != null && !File(dir, "catalog/catalog.json").isFile) dir = dir.parentFile
        return File(dir ?: error("catalog/catalog.json not found"), path)
    }

    @Test fun publishedCatalogVerifiesAndParsesCompletely() {
        val bytes = repoFile("catalog/catalog.json").readBytes()
        val key = Base64.getDecoder().decode(repoFile("catalog/public-key.txt").readText().trim())
        val result = CatalogParser.parse(bytes, repoFile("catalog/catalog.json.sig").readBytes(), key)
        val catalog = (result as ParseResult.Ok).catalog

        val raw = kotlinx.serialization.json.Json.parseToJsonElement(bytes.decodeToString()) as kotlinx.serialization.json.JsonObject
        assertThat(catalog.packs.size).isEqualTo((raw["packs"] as kotlinx.serialization.json.JsonArray).size)
        assertThat(catalog.models.size).isEqualTo((raw["models"] as kotlinx.serialization.json.JsonArray).size)
        assertThat(catalog.books.size).isEqualTo((raw["books"] as kotlinx.serialization.json.JsonArray).size)
        // Granger Classics (GC2, 2026-11-09) and Clásicos Granger (Plan L3).
        assertThat(catalog.books.count { it.language == "en" }).isEqualTo(524)
        assertThat(catalog.books.count { it.language == "es" }).isEqualTo(185)
        assertThat(catalog.books).hasSize(709)
        assertThat(catalog.packs.map { it.id }).doesNotContain("granger_classics_en")
        // Starter: the 4 non-Classics items plus the 524 books (GC2; 29 more in GRA-214, 48 by Chesterton in GRA-235, ten 1931-era books in GRA-237).
        assertThat(catalog.presets.single { it.id == "starter" }.items).hasSize(528)
        assertThat(catalog.presets.single { it.id == "granger-classics" }.items).hasSize(524)
        assertThat(catalog.presets.single { it.id == "clasicos-granger" }.items).hasSize(185)
    }

    /** Plan H1: the readiness model rides in the catalog, and every pack and book names its domain or is storage-only. */
    @Test fun publishedCatalogCarriesTheOnboardingTables() {
        val bytes = repoFile("catalog/catalog.json").readBytes()
        val key = Base64.getDecoder().decode(repoFile("catalog/public-key.txt").readText().trim())
        val catalog = (CatalogParser.parse(bytes, repoFile("catalog/catalog.json.sig").readBytes(), key) as ParseResult.Ok).catalog

        val onboarding = catalog.onboarding!!
        assertThat(onboarding.useCases.map { it.id }).containsExactly("offgrid", "travel", "study", "build", "medical", "software", "faith").inOrder()
        // The generator checked every token, so the parser dropped none.
        val raw = kotlinx.serialization.json.Json.parseToJsonElement(bytes.decodeToString()) as kotlinx.serialization.json.JsonObject
        val rawBlock = raw["onboarding"] as kotlinx.serialization.json.JsonObject
        val rawItems = (rawBlock["useCases"] as kotlinx.serialization.json.JsonArray).sumOf {
            ((it as kotlinx.serialization.json.JsonObject)["items"] as kotlinx.serialization.json.JsonArray).size
        }
        assertThat(onboarding.useCases.sumOf { it.items.size }).isEqualTo(rawItems)
        assertThat(onboarding.larger).hasSize((rawBlock["larger"] as kotlinx.serialization.json.JsonArray).size)
        val maps = catalog.packs.filter { it.family == "maps" }
        assertThat(maps.size).isGreaterThan(150)
        assertThat(onboarding.larger.all { id -> maps.any { it.id == id } }).isTrue()
        assertThat(onboarding.useCases.all { it.blurb.isNotBlank() }).isTrue()
        assertThat(onboarding.covered["maps_en_central-america"]).contains("Puerto Rico")
        assertThat(onboarding.covered.keys.all { id -> maps.any { it.id == id } }).isTrue()
    }

    @Test fun publishedCatalogCarriesTheReadinessModel() {
        val bytes = repoFile("catalog/catalog.json").readBytes()
        val key = Base64.getDecoder().decode(repoFile("catalog/public-key.txt").readText().trim())
        val catalog = (CatalogParser.parse(bytes, repoFile("catalog/catalog.json.sig").readBytes(), key) as ParseResult.Ok).catalog

        val domains = catalog.readiness!!.domains
        assertThat(domains.map { it.id }).containsExactly(
            "medicine", "food", "making", "science", "technology", "maps", "reference", "literature", "thought",
        ).inOrder()
        val ids = domains.mapTo(HashSet()) { it.id }
        for (domain in domains) {
            assertThat(domain.essential).isNotEmpty()
            assertThat(domain.comprehensive).containsAtLeastElementsIn(domain.essential)
        }
        // The parser keeps only tokens it can resolve; the generator checked them too, so none were lost.
        val raw = kotlinx.serialization.json.Json.parseToJsonElement(bytes.decodeToString()) as kotlinx.serialization.json.JsonObject
        val rawDomains = raw["readiness"]!!.let { it as kotlinx.serialization.json.JsonObject }["domains"] as kotlinx.serialization.json.JsonArray
        assertThat(domains.sumOf { it.comprehensive.size }).isEqualTo(
            rawDomains.sumOf { ((it as kotlinx.serialization.json.JsonObject)["comprehensive"] as kotlinx.serialization.json.JsonArray).size },
        )
        // Plan LB call 9a: "games" is Library's tenth shelf, not a readiness domain (storage only in Outfitting).
        assertThat(catalog.packs.filter { it.domain.isNotBlank() && it.domain !in ids && it.domain != "games" }).isEmpty()
        assertThat(catalog.packs.count { it.domain.isNotBlank() }).isGreaterThan(800)
        assertThat(catalog.books.all { it.domain == "literature" || it.domain == "thought" }).isTrue()
        assertThat(catalog.presets.single { it.id == "efficient" }.items).isNotEmpty()
        assertThat(catalog.presets.single { it.id == "comprehensive" }.items.size)
            .isAtLeast(catalog.presets.single { it.id == "efficient" }.items.size)
    }

    /** Plan KB: the 41 Gutenberg packs and the 9 nautilus packs are books; every flavoured pack names its flavour. */
    @Test fun publishedCatalogMarksTheBookPacksAndFlavours() {
        val bytes = repoFile("catalog/catalog.json").readBytes()
        val key = Base64.getDecoder().decode(repoFile("catalog/public-key.txt").readText().trim())
        val catalog = (CatalogParser.parse(bytes, repoFile("catalog/catalog.json.sig").readBytes(), key) as ParseResult.Ok).catalog

        // English (and multilingual) packs; the Spanish ones are checked below (Plan L3).
        val english = catalog.packs.filterNot { it.language == "es" || it.language == "sw" }
        val books = english.filter { it.isBookPack }
        assertThat(books).hasSize(68)
        assertThat(books.count { it.family == "gutenberg" }).isEqualTo(41)
        assertThat(catalog.packs.filter { it.family == "gutenberg" }.all { it.isBookPack }).isTrue()
        assertThat(books.filter { it.family != "gutenberg" }.map { it.zimName }).containsExactly(
            "zimgit-food-preparation_en", "zimgit-knots_en", "zimgit-medicine_en", "zimgit-post-disaster_en",
            "zimgit-water_en", "usda-2015_en", "prunelle_en_budding-authors", "prunelle_en_draw-your-african-story",
            "prunelle_en_interactive-books",
            // Plan KB2: book manifests, content blank.
            "irp.fas.org_en_military-medicine", "smbc-comics.com_en_all", "jeffe.cs.illinois.edu_en_all",
            "milneopentextbooks.org_en_all", "survivorlibrary.com_en_all",
            // Plan LB3: the LibreTexts packs, with their textbook lists.
            "libretexts.org_en_bio", "libretexts.org_en_biz", "libretexts.org_en_chem", "libretexts.org_en_eng",
            "libretexts.org_en_geo", "libretexts.org_en_human", "libretexts.org_en_k12", "libretexts.org_en_math",
            "libretexts.org_en_med", "libretexts.org_en_phys", "libretexts.org_en_socialsci", "libretexts.org_en_stats",
            "libretexts.org_en_workforce",
        )
        assertThat(catalog.packs.filter { it.flavour.isNotEmpty() }.all { it.id == "${it.zimName}_${it.flavour}" }).isTrue()
        assertThat(english.groupingBy { it.flavour }.eachCount())
            .containsExactly("", 772, "maxi", 92, "nopic", 50, "mini", 10)  // 772: the East Africa map (Kiwix refresh 2026-12-16)
        // Swahili, packs only (Plan E1 item 9): Wikipedia with and without pictures, Wiktionary, PhET, freeCodeCamp.
        assertThat(catalog.packs.filter { it.language == "sw" }.groupingBy { it.flavour }.eachCount())
            .containsExactly("", 6, "maxi", 1, "nopic", 2)
        // Spanish: Project Gutenberg's Spanish pack is a book pack too (the walkthrough, 2026-11-02).
        assertThat(catalog.packs.filter { it.language == "es" && it.isBookPack }.map { it.zimName }).contains("gutenberg_es_all")
        // Plan KB2 Task 4.1: every book pack has a shelf by kind, and only book packs do.
        assertThat(catalog.packs.filter { it.isBookPack }.map { it.shelf }.toSet()).containsExactlyElementsIn(Shelves.ORDER)
        assertThat(catalog.packs.filter { it.shelf.isNotEmpty() }.all { it.isBookPack }).isTrue()
        assertThat(catalog.packs.single { it.zimName == "irp.fas.org_en_military-medicine" }.shelf).isEqualTo(Shelves.MANUALS)
        assertThat(catalog.packs.single { it.zimName == "jeffe.cs.illinois.edu_en_all" }.shelf).isEqualTo(Shelves.LEARNING)
    }

    /** Plan WF: Wikipedia and Wikivoyage as sets, the subjects with what they add, the sample marked. */
    @Test fun publishedCatalogCarriesTheWikipediaFamily() {
        val bytes = repoFile("catalog/catalog.json").readBytes()
        val key = Base64.getDecoder().decode(repoFile("catalog/public-key.txt").readText().trim())
        val catalog = (CatalogParser.parse(bytes, repoFile("catalog/catalog.json.sig").readBytes(), key) as ParseResult.Ok).catalog

        val wikipedia = catalog.packs.filter { it.setId == "wikipedia_en" }
        assertThat(wikipedia.map { it.zimName to it.setRank }.distinct().sortedBy { it.second }).containsExactly(
            "wikipedia_en_100" to 1, "wikipedia_en_top" to 2, "wikipedia_en_top1m" to 3, "wikipedia_en_all" to 4,
        ).inOrder()
        assertThat(wikipedia.map { it.setLabel }.distinct()).containsExactly(
            "100 essential articles", "Best 50,000 articles", "Top 1 million articles", "Everything",
        )
        assertThat(wikipedia.size).isEqualTo(10)
        assertThat(catalog.packs.single { it.id == "wikipedia_en_top_nopic" }.title).isEqualTo("Wikipedia: Best 50,000 articles")
        val voyage = catalog.packs.filter { it.setId == "wikivoyage_en" }
        assertThat(voyage.map { it.setLabel }.distinct()).containsExactly("Europe", "The whole world")

        val subjects = catalog.packs.filter { it.isSubject && it.subjectOf == "wikipedia_en" }
        assertThat(subjects.map { it.zimName }.distinct()).hasSize(24)
        assertThat(subjects.all { it.articles > 0 }).isTrue()
        // Spanish Wikipedia's subjects belong to its own set (Plan L3).
        val subjectsEs = catalog.packs.filter { it.isSubject && it.subjectOf == "wikipedia_es" }
        assertThat(subjectsEs.map { it.zimName }.distinct()).hasSize(14)
        assertThat(catalog.packs.filter { it.isSubject }.all { it.subjectOf in setOf("wikipedia_en", "wikipedia_es") }).isTrue()
        val med = catalog.packs.single { it.id == "wikipedia_en_medicine_maxi" }
        assertThat(med.adds.getValue("wikipedia_en_top")).isWithin(0.001).of(0.955)
        assertThat(med.adds.getValue("wikipedia_en_top1m")).isWithin(0.001).of(0.656)
        // Every flavour of a curated pack takes its base title (the KB title bug).
        assertThat(catalog.packs.filter { it.zimName == "wikipedia_en_medicine" }.map { it.title }.distinct()).containsExactly("WikiMed")
        assertThat(catalog.packs.filter { it.sample }.map { it.zimName }.distinct()).containsExactly("wikipedia_en_ray-charles")
    }

    /** Plan H4: the calibrated tiers and the containment table. */
    @Test fun publishedCatalogCarriesTheCalibration() {
        val bytes = repoFile("catalog/catalog.json").readBytes()
        val key = Base64.getDecoder().decode(repoFile("catalog/public-key.txt").readText().trim())
        val catalog = (CatalogParser.parse(bytes, repoFile("catalog/catalog.json.sig").readBytes(), key) as ParseResult.Ok).catalog

        val readiness = catalog.readiness!!
        assertThat(readiness.containers("wikipedia_en_top")).contains("wikipedia_en_top1m")
        val comprehensive = catalog.presets.single { it.id == "comprehensive" }.items
        assertThat(comprehensive).doesNotContain("stackoverflow.com_en_all")
        assertThat(comprehensive).contains("wikipedia_en_top1m_nopic")
        assertThat(comprehensive).doesNotContain("wikipedia_en_top_nopic")
        // One flavour per ZIM: WikiMed once, with pictures.
        assertThat(comprehensive).contains("wikipedia_en_medicine_maxi")
        assertThat(comprehensive).doesNotContain("wikipedia_en_medicine_nopic")
    }

    /** Plan F1 part 2: release builds offer only the models that passed their eval: the librarian and its embedder, not E4B. */
    @Test fun publishedCatalogOffersTheEvaluatedModelsInRelease() {
        val bytes = repoFile("catalog/catalog.json").readBytes()
        val key = Base64.getDecoder().decode(repoFile("catalog/public-key.txt").readText().trim())
        val catalog = (CatalogParser.parse(bytes, repoFile("catalog/catalog.json.sig").readBytes(), key) as ParseResult.Ok).catalog

        assertThat(catalog.forBuild(includeUnevaluatedModels = false).models.map { it.id })
            .containsExactly("gemma-4-e2b-gpu", "embeddinggemma-2-text-270m")
    }

    /** Plan E1: a phone too small for Ask sees no search vectors, so a pack's size is its file, its time index (H5b) and its sidecars (LL0). */
    @Test fun aLibraryPhoneSeesNoSearchVectors() {
        val bytes = repoFile("catalog/catalog.json").readBytes()
        val key = Base64.getDecoder().decode(repoFile("catalog/public-key.txt").readText().trim())
        val catalog = (CatalogParser.parse(bytes, repoFile("catalog/catalog.json.sig").readBytes(), key) as ParseResult.Ok).catalog
        assertThat(catalog.packs.count { it.vectors != null } + catalog.books.count { it.vectors != null }).isGreaterThan(0)

        val small = catalog.forBuild(includeUnevaluatedModels = false, includeVectors = false)
        assertThat(small.packs.count { it.vectors != null } + small.books.count { it.vectors != null }).isEqualTo(0)
        assertThat(small.packs.map { it.downloadBytes }).isEqualTo(small.packs.map { it.sizeBytes + (it.timeIndex?.sizeBytes ?: 0L) + it.sidecars.sumOf { s -> s.sizeBytes } })
        assertThat(small.models.map { it.id }).containsExactly("gemma-4-e2b-gpu", "embeddinggemma-2-text-270m")
        assertThat(small.packs.map { it.id }).isEqualTo(catalog.packs.map { it.id })
    }

    /** Plan H5b: the time index rides with its Wikipedia packs, on every phone, Ask or not. */
    @Test fun publishedCatalogCarriesTheTimeIndexForEveryPhone() {
        val bytes = repoFile("catalog/catalog.json").readBytes()
        val key = Base64.getDecoder().decode(repoFile("catalog/public-key.txt").readText().trim())
        val catalog = (CatalogParser.parse(bytes, repoFile("catalog/catalog.json.sig").readBytes(), key) as ParseResult.Ok).catalog
        val dated = catalog.packs.filter { it.timeIndex != null }
        assertThat(dated.map { it.id }).contains("wikipedia_en_top_maxi")
        // Spanish too (2026-11-08), on every flavour of its snapshot.
        assertThat(dated.map { it.id }).containsAtLeast("wikipedia_es_top_nopic", "wikipedia_es_top_maxi", "wikipedia_es_top_mini")
        assertThat(dated.size).isAtLeast(8)
        for (p in dated) {
            val t = p.timeIndex!!
            assertThat(t.url).startsWith("https://github.com/nealt9000/Granger/releases/download/timeindex-")
            assertThat(t.sha256).hasLength(64)
            assertThat(t.format).isEqualTo(1)
            assertThat(t.count).isGreaterThan(0)
        }
        val small = catalog.forBuild(includeUnevaluatedModels = false, includeVectors = false)
        assertThat(small.packs.filter { it.timeIndex != null }.map { it.id }).isEqualTo(dated.map { it.id })
    }

    /**
     * Linked Library LL0: every Wikipedia pack but English all carries its QID index (release sidecars-2026-11-16 since Plan EX added subjects; first sidecars-2026-11-12, 44
     * files); English all's three wait for LL1's slimming (tools/sidecar/releases/held).
     */
    @Test fun publishedCatalogCarriesTheQidIndexes() {
        val bytes = repoFile("catalog/catalog.json").readBytes()
        val key = Base64.getDecoder().decode(repoFile("catalog/public-key.txt").readText().trim())
        val catalog = (CatalogParser.parse(bytes, repoFile("catalog/catalog.json.sig").readBytes(), key) as ParseResult.Ok).catalog
        val indexed = catalog.packs.filter { p -> p.sidecars.any { it.kind == "gqid" } }
        assertThat(indexed.map { it.id }).containsAtLeast("wikipedia_en_top_maxi", "wikipedia_es_top_maxi", "wikipedia_es_all_mini")
        assertThat(indexed.map { it.id }.filter { it.startsWith("wikipedia_en_all_") }).isEmpty()
        assertThat(indexed.size).isAtLeast(90)
        for (s in indexed.flatMap { it.sidecars }) {
            // Each monthly batch (GRA-006) adds its own dated release beside the earlier ones.
            assertThat(s.url).matches("https://github\\.com/nealt9000/Granger/releases/download/sidecars-\\d{4}-\\d{2}-\\d{2}/.+")
            assertThat(s.sha256).hasLength(64)
            assertThat(s.schemaVersion).isEqualTo(1)
        }
        // Plan LL1 Task 7: every Classic carries its reference links, from their own dated releases.
        val linked = catalog.books.filter { it.sidecars.isNotEmpty() }
        assertThat(linked.size).isEqualTo(709)
        for (s in linked.flatMap { it.sidecars }) {
            assertThat(s.kind).isEqualTo("glink")
            assertThat(s.url).matches("https://github\\.com/nealt9000/Granger/releases/download/links-\\d{4}-\\d{2}-\\d{2}/.+")
            assertThat(s.sha256).hasLength(64)
        }
    }
}
