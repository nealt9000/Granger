package app.granger.core.media

/**
 * A folder by storage volume and path, "primary:Music/Rock/" (an SD card's volume is its id, "1A2B-3C4D"): how a folder
 * left out of the scan (GRA-132) is kept and matched, whichever source finds its files.
 */
object StoragePlace {
    fun of(volume: String, path: String): String = "$volume:" + path.trim('/').let { if (it.isEmpty()) "" else "$it/" }

    /** The folder's path without its volume, as shown: "Music/Rock". */
    fun path(place: String): String = place.substringAfter(':').trim('/')

    /** Whether [place] is one of [folders] or inside one. Any case: shared storage ignores it. */
    fun isIn(place: String, folders: Set<String>): Boolean = folders.any { place.startsWith(it, ignoreCase = true) }
}
