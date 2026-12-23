package app.granger

import app.granger.core.catalog.Catalog
import app.granger.core.catalog.BookEntry
import app.granger.core.catalog.CatalogItem
import app.granger.core.catalog.CatalogSource
import app.granger.core.catalog.CatalogState
import app.granger.core.catalog.ModelEntry
import app.granger.core.catalog.ModelRole
import app.granger.core.catalog.PackEntry
import app.granger.core.catalog.Preset
import app.granger.core.downloads.DownloadLive
import app.granger.core.downloads.DownloadRecord
import app.granger.core.downloads.DownloadSpec
import app.granger.core.downloads.DownloadState
import app.granger.core.downloads.Downloads
import app.granger.core.downloads.EnqueueResult
import app.granger.core.downloads.HashAlgorithm
import app.granger.core.downloads.ItemKind
import app.granger.core.downloads.Volume
import app.granger.core.downloads.VolumeSource
import app.granger.core.downloads.isActive
import app.granger.sources.DownloadPrefs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import java.io.File

val SHA_A = "a".repeat(64)
val SHA_B = "b".repeat(64)

fun packEntry(
    id: String,
    category: String = "Medical",
    size: Long = 1_000,
    sha256: String = SHA_A,
    description: String = "",
    urls: List<String> = listOf("https://a.test/$id.zim"),
    license: String = "CC BY-SA 4.0",
    nonCommercial: Boolean = false,
    featured: Boolean = false,
    zimName: String = "n-$id",
) = PackEntry(
    id = id, title = "Pack $id", description = description, category = category, language = "eng", sizeBytes = size, sha256 = sha256,
    urls = urls, snapshotDate = "2026-10-10", license = license,
    hasFulltextIndex = true, zimUuid = "u-$id", zimName = zimName, nonCommercial = nonCommercial, featured = featured,
)

fun modelEntry(id: String, role: ModelRole = ModelRole.SMALL, size: Long = 2_000, sha256: String = SHA_B) = ModelEntry(
    id = id, title = "Model $id", role = role, fileName = "$id.litertlm", sizeBytes = size, minRamGb = 6,
    sha256 = sha256, url = "https://hf.test/$id", license = "Apache-2.0", evalPassed = true,
)

fun bookEntry(id: String, category: String = "Novels", sha256: String = SHA_A, author: String = "An Author") = BookEntry(
    id = id, title = "Book $id", author = author, category = category, language = "eng", sizeBytes = 500, sha256 = sha256,
    urls = listOf("https://a.test/$id.epub"), releaseDate = "2026-10-10", license = "Public domain", collection = "classics",
)

/**
 * Plan KB2 Task 3.2: African Storybook · English as the parser leaves it (testdata/catalog/asb-catalog.json's set): three
 * books at levels 1, 2 and 1, each stamped with its set, an all-books preset and one per level.
 */
fun asbSet(language: String = "en", languageName: String = "English"): app.granger.core.catalog.BookSet {
    val setId = "african-storybook-$language"
    fun book(node: Char, title: String, level: Int, size: Long) = BookEntry(
        id = "asb-$language-${node.toString().repeat(32)}", title = title, author = "A. Writer", description = "About $title.",
        category = "Level $level", language = language, sizeBytes = size, sha256 = SHA_A,
        urls = listOf("https://github.com/nealt9000/Granger/releases/download/asb-$language-2026-11-16/asb-$language-$node.epub"),
        releaseDate = "2026-11-16", license = "CC BY 4.0, African Storybook Initiative", collection = setId, published = 2014,
        domain = "literature", level = level, bookSet = setId,
    )
    val books = listOf(book('a', "A very tall man", 1, 1_000_000), book('b', "Goat and the hyena", 2, 2_000_000), book('c', "Cows at the market", 1, 3_000_000))
    val title = "African Storybook · $languageName"
    return app.granger.core.catalog.BookSet(
        id = setId, title = title, language = language, shelf = "children", provider = "African Storybook Initiative",
        license = "CC BY 4.0, African Storybook Initiative",
        presets = listOf(
            Preset(setId, title, books.map { it.id }, language),
            Preset("$setId-level-1", "$title: Level 1", listOf(books[0].id, books[2].id), language),
            Preset("$setId-level-2", "$title: Level 2", listOf(books[1].id), language),
        ),
        books = books,
    )
}

fun catalogOf(
    packs: List<PackEntry> = emptyList(),
    models: List<ModelEntry> = emptyList(),
    presets: List<Preset> = emptyList(),
    books: List<BookEntry> = emptyList(),
) = Catalog(1, "2026-10-16T00:00:00Z", packs, models, books = books, presets = presets)

fun record(
    itemId: String,
    state: DownloadState,
    sha256: String = SHA_A,
    kind: ItemKind = ItemKind.PACK,
    filePath: String = "/internal/packs/$itemId.zim",
    sizeBytes: Long = 1_000,
    bytesDone: Long = 0,
    error: String? = null,
    wifiOnly: Boolean = true,
    verifiedAt: Long? = null,
    title: String = "Title $itemId",
    hashAlgorithm: HashAlgorithm = HashAlgorithm.SHA256,
) = DownloadRecord(
    itemId = itemId, hash = sha256, hashAlgorithm = hashAlgorithm, kind = kind, title = title, urls = listOf("https://a.test/$itemId"),
    sizeBytes = sizeBytes, filePath = filePath, snapshotDate = "2026-10-10", wifiOnly = wifiOnly, state = state,
    bytesDone = bytesDone, error = error, verifiedAt = verifiedAt, createdAt = 1, updatedAt = 1,
)

fun volume(path: String, label: String, free: Long = 50_000_000_000, total: Long = 128_000_000_000, granger: Long = 0) =
    Volume(File(path), label, removable = label == "SD card", freeBytes = free, totalBytes = total, grangerBytes = granger)

class FakeCatalogSource(catalog: Catalog? = null) : CatalogSource {
    val mutable = MutableStateFlow(CatalogState(catalog = catalog))
    override val state: StateFlow<CatalogState> = mutable
    var loads = 0
    var refreshes = 0
    /** Runs on each refresh, e.g. to set the state a failed fetch leaves. */
    var onRefresh: () -> Unit = {}
    override suspend fun load() { loads++ }
    override suspend fun refresh() { refreshes++; onRefresh() }
}

class FakeDownloads : Downloads {
    val list = MutableStateFlow<List<DownloadRecord>>(emptyList())
    override val records = list
    var nextResult: EnqueueResult = EnqueueResult.Queued
    val enqueued = mutableListOf<Pair<String, File>>()
    val enqueuedSpecs = mutableListOf<DownloadSpec>()
    val calls = mutableListOf<String>()

    /** Runs as a spec is enqueued, before the result is decided. */
    var onEnqueue: (DownloadSpec) -> Unit = {}

    override suspend fun enqueue(spec: DownloadSpec, volumeRoot: String, wifiOnly: Boolean): EnqueueResult {
        val volumeRoot = File(volumeRoot)
        onEnqueue(spec)
        enqueuedSpecs += spec
        enqueued += spec.itemId to volumeRoot
        val result = nextResult
        if (result == EnqueueResult.Queued) {
            list.update {
                it + record(
                    spec.itemId, DownloadState.QUEUED, sha256 = spec.hash, kind = spec.kind,
                    filePath = File(volumeRoot, spec.relativePath).path, sizeBytes = spec.sizeBytes, wifiOnly = wifiOnly,
                    title = spec.title, hashAlgorithm = spec.hashAlgorithm,
                )
            }
        }
        return result
    }

    override suspend fun enqueue(item: CatalogItem, volumeRoot: String, wifiOnly: Boolean): EnqueueResult {
        val volumeRoot = File(volumeRoot)
        enqueued += item.id to volumeRoot
        val result = nextResult
        if (result == EnqueueResult.Queued) {
            list.update { it + record(item.id, DownloadState.QUEUED, sha256 = item.sha256, sizeBytes = item.sizeBytes, wifiOnly = wifiOnly) }
        }
        return result
    }

    override suspend fun retry(itemId: String) { calls += "retry:$itemId" }
    override suspend fun cancel(itemId: String) { calls += "cancel:$itemId" }
    override suspend fun remove(itemId: String) { calls += "remove:$itemId" }
    override suspend fun removeVersion(itemId: String, hash: String) { calls += "removeVersion:$itemId:$hash" }
    /** As the real one: only an installed item, and never onto one that has a record. */
    override suspend fun rekey(itemId: String, to: String, title: String, groupId: String?): Boolean {
        calls += "rekey:$itemId:$to"
        val versions = list.value.filter { it.itemId == itemId }
        if (versions.isEmpty() || versions.any { it.state != DownloadState.INSTALLED } || list.value.any { it.itemId == to }) return false
        list.update { all -> all.map { if (it.itemId == itemId) it.copy(itemId = to, title = title, groupId = groupId) else it } }
        return true
    }
    override suspend fun repair(itemId: String) { calls += "repair:$itemId" }
    override suspend fun recordCheck(itemId: String, hash: String, verified: Boolean) { calls += "check:$itemId:$verified" }
    override suspend fun setWifiOnly(wifiOnly: Boolean) { calls += "wifi:$wifiOnly" }
    val pausedFlow = MutableStateFlow(false)
    override val paused: StateFlow<Boolean> = pausedFlow
    val liveFlow = MutableStateFlow(DownloadLive())
    override val live: kotlinx.coroutines.flow.Flow<DownloadLive> = liveFlow
    override suspend fun recover() { calls += "recover" }
    override suspend fun pause() { calls += "pause"; pausedFlow.value = true }
    override suspend fun resume() { calls += "resume"; pausedFlow.value = false }
    /** As the real one: the item moves ahead of everything else waiting, behind the file running. */
    override suspend fun downloadNext(itemId: String) {
        calls += "next:$itemId"
        list.update { all ->
            val moved = all.firstOrNull { it.itemId == itemId && it.state == DownloadState.QUEUED } ?: return@update all
            val rest = all - moved
            val at = rest.indexOfFirst { it.state == DownloadState.QUEUED }.takeIf { it >= 0 } ?: rest.size
            rest.take(at) + moved + rest.drop(at)
        }
    }

    /** Each enqueueGroup call: the group id, its specs in order, and the volume. */
    val enqueuedGroups = mutableListOf<Triple<String, List<DownloadSpec>, File>>()

    /** The groups queued to go next rather than at the back. */
    val groupsNext = mutableListOf<String>()

    override suspend fun enqueueGroup(
        groupId: String, specs: List<DownloadSpec>, volumeRoot: String, wifiOnly: Boolean, next: Boolean,
    ): EnqueueResult {
        val volumeRoot = File(volumeRoot)
        specs.forEach(onEnqueue)
        enqueuedGroups += Triple(groupId, specs, volumeRoot)
        calls += "enqueueGroup:$groupId"
        if (next) groupsNext += groupId
        val result = nextResult
        if (result == EnqueueResult.Queued) {
            list.update {
                it + specs.map { spec ->
                    record(
                        spec.itemId, DownloadState.QUEUED, sha256 = spec.hash, kind = spec.kind,
                        filePath = File(volumeRoot, spec.relativePath).path, sizeBytes = spec.sizeBytes, wifiOnly = wifiOnly,
                        title = spec.title, hashAlgorithm = spec.hashAlgorithm,
                    ).copy(groupId = groupId)
                }
            }
        }
        return result
    }

    /** As the real one: the group's unfinished records go, the installed ones stay. */
    override suspend fun cancelGroup(groupId: String) {
        calls += "cancelGroup:$groupId"
        list.update { all -> all.filterNot { it.groupId == groupId && it.isActive } }
    }

    /** As the real one: every record of the group goes. */
    override suspend fun removeGroup(groupId: String) {
        calls += "removeGroup:$groupId"
        list.update { all -> all.filterNot { it.groupId == groupId } }
    }
    override suspend fun retryGroup(groupId: String) { calls += "retryGroup:$groupId" }
}

class FakeVolumes(var volumes: List<Volume>) : VolumeSource {
    override fun list() = volumes
}

class FakePrefs(
    override var wifiOnly: Boolean = true,
    override var volumePath: String? = null,
    override var askBeforeLarge: Boolean = true,
    override var paused: Boolean = false,
    override var batchStartedAt: Long = 0,
) : DownloadPrefs
