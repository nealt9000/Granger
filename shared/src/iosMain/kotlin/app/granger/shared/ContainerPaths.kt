package app.granger.shared

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.readString
import kotlinx.io.writeString

/**
 * iOS gives the app a new container path (`…/Containers/Data/Application/<UUID>/`) on a reinstall over a backup and on
 * App Store and TestFlight updates: the files move with it, but the absolute paths the databases stored still name
 * the old one (Plan I8 G8). At launch, before Room opens them, every stored path into one of the app's own folders
 * under an older container is pointed at today's. Android's paths don't move, and nothing here runs there.
 *
 * Only the app's own places are rewritten: anything under `Library/` (which no other app can hand over) and the
 * folders Granger makes in Documents. A path into another app's Documents (a folder picked in Files) is left alone.
 */
object ContainerPaths {
    private const val UUID = "[0-9A-Fa-f]{8}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{12}"

    /**
     * A container's root: a phone's (`/private/var/mobile/…`, or without `/private`) or a Simulator's (CoreSimulator's
     * or XCTestDevices' devices under a Mac user's Library). Group 1 is the app's container UUID.
     */
    private val CONTAINER = Regex(
        "(?:(?:/private)?/var/mobile|/Users/[^/\"]+/Library/Developer/[A-Za-z]+(?:/Devices)?/$UUID/data)" +
            "/Containers/Data/Application/($UUID)(?![0-9A-Fa-f-])",
    )

    /** What follows a container root when the path is the app's own (see the class note). */
    private val OWN = Regex("^/(?:Library(?:/|$)|Documents/(?:Packs|Books|Music|models|\\.granger)(?:/|$))")

    /** The marker under the library folder: the container root the paths were last made right for. */
    const val MARKER = ".container-home"

    /** The databases under the library folder whose paths are kept right. */
    val DATABASES = listOf("library.db", "downloads.db")

    /**
     * [stored] with every path into the app's own folders under a container other than [home]'s pointed at [home];
     * null when nothing in it changes (already today's, no container path in it, another app's, or [home] isn't a
     * container). Works within a longer string too (a `file://` URI, JSON), where a space in [home] is written `%20`.
     */
    fun rebase(stored: String, home: String): String? {
        if (!stored.contains("/Containers/Data/Application/")) return null
        val root = home.trimEnd('/')
        val current = CONTAINER.matchEntire(root)?.groupValues?.get(1) ?: return null
        var changed = false
        val out = CONTAINER.replace(stored) { m ->
            val uuid = m.groupValues[1]
            val rest = stored.substring(m.range.last + 1)
            if (uuid.equals(current, ignoreCase = true) || !OWN.containsMatchIn(rest)) return@replace m.value
            changed = true
            val inUri = m.range.first >= 7 && stored.regionMatches(m.range.first - 7, "file://", 0, 7)
            if (inUri) root.replace(" ", "%20") else root
        }
        return out.takeIf { changed }
    }

    /**
     * At launch: when the container moved since the last look (the marker in [dir] names another root, or there's no
     * marker yet), every text column of [DATABASES] is looked through and stale paths rewritten; then the marker names
     * [home]. Cheap when nothing moved: one small file read. The number of values rewritten.
     */
    fun atLaunch(dir: String, home: String): Int {
        val root = home.trimEnd('/')
        if (CONTAINER.matchEntire(root) == null) return 0
        val marker = Path(dir, MARKER)
        val last = runCatching { SystemFileSystem.source(marker).buffered().use { it.readString() }.trim() }.getOrNull()
        if (last == root) return 0
        var moved = 0
        var failed = false
        for (name in DATABASES) {
            val db = "${dir.trimEnd('/')}/$name"
            if (SystemFileSystem.metadataOrNull(Path(db))?.isRegularFile != true) continue
            runCatching { rebaseDatabase(db, root) }.onSuccess { moved += it }.onFailure { failed = true }
        }
        // A database that couldn't be looked through is tried again next launch.
        if (!failed) runCatching {
            SystemFileSystem.createDirectories(Path(dir))
            SystemFileSystem.sink(marker).buffered().use { it.writeString(root) }
        }
        return moved
    }

    /**
     * Every stale path in the database at [file] pointed at [home], whatever its schema version: each ordinary table's
     * text columns (full-text tables and their shadow tables hold words, not paths). The number of values rewritten.
     */
    fun rebaseDatabase(file: String, home: String): Int {
        val c = BundledSQLiteDriver().open(file)
        try {
            c.execSQL("PRAGMA busy_timeout = 5000")
            val tables = tablesOf(c)
            var moved = 0
            c.execSQL("BEGIN IMMEDIATE")
            try {
                for (table in tables) moved += rebaseTable(c, table, home)
                c.execSQL("COMMIT")
            } catch (e: Throwable) {
                runCatching { c.execSQL("ROLLBACK") }
                throw e
            }
            return moved
        } finally {
            c.close()
        }
    }

    private fun tablesOf(c: SQLiteConnection): List<String> {
        val all = mutableListOf<Pair<String, String>>()
        c.prepare("SELECT name, coalesce(sql, '') FROM sqlite_master WHERE type = 'table'").use {
            while (it.step()) all += it.getText(0) to it.getText(1)
        }
        val virtual = all.filter { it.second.trimStart().startsWith("CREATE VIRTUAL", ignoreCase = true) }.map { it.first }
        return all.map { it.first }.filter { name ->
            !name.startsWith("sqlite_") && name != "room_master_table" && name !in virtual &&
                virtual.none { name.startsWith(it + "_") }
        }
    }

    private fun quote(name: String) = "\"" + name.replace("\"", "\"\"") + "\""

    private fun rebaseTable(c: SQLiteConnection, table: String, home: String): Int {
        val columns = mutableListOf<String>()
        c.prepare("SELECT name, type FROM pragma_table_info(?)").use {
            it.bindText(1, table)
            while (it.step()) {
                val type = it.getText(1).uppercase()
                if (type.isEmpty() || "TEXT" in type || "CHAR" in type || "CLOB" in type) columns += it.getText(0)
            }
        }
        if (columns.isEmpty()) return 0
        val where = columns.joinToString(" OR ") { "${quote(it)} LIKE '%/Containers/Data/Application/%'" }
        val changes = mutableListOf<Triple<Long, String, String>>()
        c.prepare("SELECT rowid, ${columns.joinToString { quote(it) }} FROM ${quote(table)} WHERE $where").use {
            while (it.step()) {
                val rowid = it.getLong(0)
                columns.forEachIndexed { i, column ->
                    if (it.isNull(i + 1)) return@forEachIndexed
                    rebase(it.getText(i + 1), home)?.let { new -> changes += Triple(rowid, column, new) }
                }
            }
        }
        var moved = 0
        for ((rowid, column, new) in changes) {
            // OR IGNORE: should today's path already have a row of its own (a key), the stale one is left as it was.
            c.prepare("UPDATE OR IGNORE ${quote(table)} SET ${quote(column)} = ? WHERE rowid = ?").use {
                it.bindText(1, new)
                it.bindLong(2, rowid)
                it.step()
            }
            c.prepare("SELECT changes()").use { if (it.step() && it.getLong(0) > 0) moved++ }
        }
        return moved
    }
}
