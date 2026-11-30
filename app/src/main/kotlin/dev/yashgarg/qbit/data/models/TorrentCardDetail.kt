package dev.yashgarg.qbit.data.models

/**
 * An optional piece of information on the torrent-list cards. The user picks which are shown, for
 * every card at once; the name, progress and speeds are always shown. Persisted by [name], so the
 * order here is the order on the card and in the settings dialog.
 */
enum class TorrentCardDetail(val shownByDefault: Boolean) {
    CATEGORY(true),
    TAGS(true),
    REMAINING(true),
    ETA(true),
    PEERS(false),
    RATIO(false),
    UPLOADED(false),
    DOWNLOADED(false),
    SEEDING_TIME(false),
    ADDED_ON(false),
    COMPLETED_ON(false),
    TRACKER(false),
    AVAILABILITY(false);

    companion object {
        val DEFAULT_NAMES: Set<String> =
            entries.filter { it.shownByDefault }.map { it.name }.toSet()

        /** The details in [names], ignoring names this version doesn't know. */
        fun fromNames(names: Set<String>): Set<TorrentCardDetail> =
            entries.filterTo(mutableSetOf()) { it.name in names }
    }
}
