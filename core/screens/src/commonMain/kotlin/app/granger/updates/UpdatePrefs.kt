package app.granger.updates

/** What Granger remembers about telling the user of updates (GRA-243). */
interface UpdatePrefs {
    /** Settings' "Tell me about updates". On, but a notification still needs the phone's permission. */
    var tell: Boolean

    /** The updates (`itemId@hash`) named in the last notification, and when it was posted; 0 for never. */
    var announced: Set<String>
    var announcedAt: Long

    /** The updates Home's card was closed on; a newer one brings the card back. */
    var dismissed: Set<String>

    /** The card has offered notifications, once. */
    var offered: Boolean
}

/** For tests and previews. */
class MemoryUpdatePrefs(
    override var tell: Boolean = true,
    override var announced: Set<String> = emptySet(),
    override var announcedAt: Long = 0,
    override var dismissed: Set<String> = emptySet(),
    override var offered: Boolean = false,
) : UpdatePrefs
