package app.granger.core.catalog

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.time.Instant

class CatalogRepository(
    private val client: OkHttpClient,
    private val url: String,
    private val publicKey: ByteArray,
    private val cacheDir: File,
    private val includeUnevaluatedModels: Boolean,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val now: () -> Long = System::currentTimeMillis,
    /** False on a phone too small for Ask: the catalog shown has no search vectors ([Catalog.forBuild]). */
    private val includeVectors: Boolean = true,
) : CatalogSource {
    private val _state = MutableStateFlow(CatalogState())
    override val state: StateFlow<CatalogState> = _state.asStateFlow()

    private val mutex = Mutex()
    private val jsonFile = File(cacheDir, "catalog.json")
    private val sigFile = File(cacheDir, "catalog.json.sig")
    /** The cached catalog.json's ETag, so a check that finds nothing new costs one small request (GRA-243). */
    private val etagFile = File(cacheDir, "catalog.json.etag")

    /** The verified catalog before [Catalog.forBuild]; the reference for rejecting older ones. */
    private var current: Catalog? = null

    override suspend fun load() = mutex.withLock { loadCacheOnce() }

    override suspend fun refresh() = mutex.withLock {
        loadCacheOnce()
        _state.update { it.copy(refreshing = true) }
        var error: CatalogError? = CatalogError.NETWORK
        try {
            error = withContext(io) { fetchAndCache() }
        } finally {
            _state.update { it.copy(refreshing = false, error = error) }
        }
    }

    private suspend fun loadCacheOnce() {
        if (current != null) return
        withContext(io) {
            if (!jsonFile.isFile || !sigFile.isFile) return@withContext
            val parsed = CatalogParser.parse(jsonFile.readBytes(), sigFile.readBytes(), publicKey)
            if (parsed is ParseResult.Ok) show(parsed.catalog, jsonFile.lastModified())
        }
    }

    /** Null on success; otherwise why the shown catalog was kept. */
    private fun fetchAndCache(): CatalogError? {
        // Only with a verified cache to keep: otherwise a "not modified" would leave nothing to show.
        val cached = current
        val known = if (cached == null) null else runCatching { etagFile.readText() }.getOrNull()?.ifBlank { null }
        var fetched = get(url, known) ?: return CatalogError.NETWORK
        if (fetched.bytes == null) {
            if (cached == null || known == null) return CatalogError.NETWORK
            val t = now()
            jsonFile.setLastModified(t)
            show(cached, t)
            return null
        }
        var bytes = fetched.bytes!!
        var signature = get("$url.sig")?.bytes ?: return CatalogError.NETWORK
        var parsed = CatalogParser.parse(bytes, signature, publicKey)
        if (parsed is ParseResult.Invalid && parsed.error == CatalogError.BAD_SIGNATURE) {
            // Just after a catalog is published the host's cache can serve the new file with the old signature (or the
            // reverse) for a few minutes. Ask once more past the cache before calling it a failed check.
            val fresh = "fresh=${now()}"
            fetched = get(withQuery(url, fresh)) ?: return CatalogError.BAD_SIGNATURE
            bytes = fetched.bytes ?: return CatalogError.BAD_SIGNATURE
            signature = get(withQuery("$url.sig", fresh))?.bytes ?: return CatalogError.BAD_SIGNATURE
            parsed = CatalogParser.parse(bytes, signature, publicKey)
        }
        val catalog = when (parsed) {
            is ParseResult.Invalid -> return parsed.error
            is ParseResult.Ok -> parsed.catalog
        }
        // A replayed old catalog is validly signed; never step backwards (it could re-list a pulled pack).
        val shown = current
        if (shown != null && Instant.parse(catalog.generatedAt) < Instant.parse(shown.generatedAt)) {
            return CatalogError.OLDER_THAN_CACHED
        }
        writeCache(bytes, signature, fetched.etag)
        show(catalog, now())
        return null
    }

    private fun withQuery(target: String, query: String) = if ('?' in target) "$target&$query" else "$target?$query"

    private fun show(catalog: Catalog, fetchedAt: Long) {
        current = catalog
        _state.update { it.copy(catalog = catalog.forBuild(includeUnevaluatedModels, includeVectors), fetchedAt = fetchedAt) }
    }

    /** [bytes] is null when the server says the file is still the one [Fetched.etag] names. */
    private class Fetched(val bytes: ByteArray?, val etag: String?)

    private fun get(target: String, ifNoneMatch: String? = null): Fetched? = try {
        val request = Request.Builder().url(target)
        if (ifNoneMatch != null) request.header("If-None-Match", ifNoneMatch)
        client.newCall(request.build()).execute().use { response ->
            val body = response.body
            when {
                response.code == 304 && ifNoneMatch != null -> Fetched(null, ifNoneMatch)
                !response.isSuccessful || body.contentLength() > MAX_BYTES -> null
                else -> body.bytes().takeIf { it.size <= MAX_BYTES }?.let { Fetched(it, response.header("ETag")) }
            }
        }
    } catch (e: Exception) {
        null
    }

    private fun writeCache(bytes: ByteArray, signature: ByteArray, etag: String?) {
        val tmpJson = File(cacheDir, "catalog.json.tmp")
        val tmpSig = File(cacheDir, "catalog.json.sig.tmp")
        try {
            cacheDir.mkdirs()
            // Gone first, so it never names a file other than the one cached.
            etagFile.delete()
            tmpJson.writeBytes(bytes)
            tmpSig.writeBytes(signature)
            // A crash between the two renames leaves a mismatched pair, which fails verification and is
            // treated as no cache: safe, and fixed by the next refresh.
            val cached = tmpJson.renameTo(jsonFile) && tmpSig.renameTo(sigFile)
            if (cached && etag != null) etagFile.writeText(etag)
        } catch (e: IOException) {
            // The catalog is verified, so it is still shown; only the cache is not updated.
            tmpJson.delete()
            tmpSig.delete()
        }
    }

    private companion object {
        // The English Kiwix catalog is about 1 MB; every language would be about 3 MB.
        const val MAX_BYTES = 16L * 1024 * 1024
    }
}
