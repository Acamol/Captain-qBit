package dev.yashgarg.qbit.data.models

import androidx.annotation.Keep
import androidx.appcompat.app.AppCompatDelegate
import kotlinx.serialization.Serializable

/** Per-server filter + sort selections, so each server restores its own view. */
@Keep
@Serializable
data class ServerViewPrefs(
    val sortOptionName: String = "NAME",
    val sortDirectionAsc: Boolean = true,
    val filterStateName: String = "ALL",
    val filterCategory: String? = null,
    val filterTracker: String? = null,
    val filterTags: Set<String> = emptySet(),
    val filterUntagged: Boolean = false,
)

/**
 * App-wide settings, persisted via DataStore: appearance, notifications, polling intervals and the
 * add-torrent and per-server view defaults. Nothing here is sent to a qBittorrent server.
 */
@Keep
@Serializable
data class AppPreferences(
    val addTorrentAutoTmm: Boolean = false,
    val addTorrentPaused: Boolean = false,
    val addTorrentCategory: String = "",
    /** Per-server view state (filters + sort), keyed by [ServerConfig.configId]. */
    val serverViewPrefs: Map<Int, ServerViewPrefs> = emptyMap(),
    val dynamicColors: Boolean = false,
    val compactTorrentList: Boolean = true,
    val showServerOverview: Boolean = true,
    // TorrentCardDetail names shown on every torrent card. Stored as strings so a name added by a
    // newer version doesn't break decoding here, and survives toggling the others.
    val torrentCardDetails: Set<String> = TorrentCardDetail.DEFAULT_NAMES,
    val activeServerId: Int = -1,
    val categoryColors: Map<String, Int> = emptyMap(),
    /** Categories whose [categoryColors] entry was picked by the app ("Auto"), not the user. */
    val autoCategoryColors: Set<String> = emptySet(),
    val statusNotification: Boolean = true,
    val showAltSpeedInStatusNotification: Boolean = true,
    val notifyOnComplete: Boolean = false,
    val notifyOnChecked: Boolean = false,
    val notifyOnAdded: Boolean = false,
    // Set once the notification-permission rationale dialog has been answered (either way), so it
    // only ever shows once per install rather than nagging on every launch.
    val notificationPermissionAsked: Boolean = false,
    // Same idea for the local-network-permission rationale dialog (Android 17+, needed to reach a
    // self-hosted server on the LAN).
    val localNetworkPermissionAsked: Boolean = false,
    // Newest torrent completion_on (unix seconds) already accounted for by the complete-notifier,
    // keyed by server id. Lets completion alerts survive the worker process restarting: a torrent
    // whose completion_on is newer than this still fires. Written only when it advances.
    val notifCompletionSeen: Map<Int, Long> = emptyMap(),
    // Hashes that were being checked as of the last poll, keyed by server id. The checked-notifier
    // compares each poll against this set and alerts for torrents that have since left it, so
    // recheck alerts survive the worker restarting and don't need a live in-memory baseline.
    val notifCheckingSeen: Map<Int, Set<String>> = emptyMap(),
    // Set true when a completion/checked notification is turned ON, so the worker's next poll
    // adopts
    // the current state as a silent baseline (instead of replaying everything that finished while
    // the toggle was off). Cleared once consumed. Not set on worker restart, so downtime
    // completions still alert.
    val notifCompleteRebaseline: Boolean = false,
    val notifCheckedRebaseline: Boolean = false,
    // Newest torrent added_on (unix seconds) already accounted for by the added-notifier, keyed by
    // server id. Same watermark scheme as notifCompletionSeen.
    val notifAddedSeen: Map<Int, Long> = emptyMap(),
    // Hashes already seen at the watermark second (added_on has 1s resolution).
    val notifAddedAtMark: Map<Int, Set<String>> = emptyMap(),
    val notifAddedRebaseline: Boolean = false,
    // Torrents added from this app (see OwnAdds), so the added-notifier skips them.
    val notifySkipOwnAdds: Boolean = true,
    val notifyIgnoreRssAdds: Boolean = false,
    val notifOwnAdds: Map<String, Long> = emptyMap(),
    val notifyOnNewRssArticles: Boolean = false,
    // When a torrent/RSS alert may make a sound. A silenced alert is posted to a silent channel
    // rather than dropped, so an overnight completion is still waiting in the morning.
    val eventAlertMode: EventAlertMode = EventAlertMode.ALWAYS,
    // The window used by EventAlertMode.OUTSIDE_QUIET_HOURS, as minutes since midnight. May wrap
    // past midnight, which is the usual case (22:00 to 07:00).
    val quietHoursStartMinutes: Int = 22 * 60,
    val quietHoursEndMinutes: Int = 7 * 60,
    // Article ids already accounted for by the RSS notifier, keyed by "$serverId|$feedPath" (a
    // feed path alone isn't unique across servers). Ids for articles no longer present in a feed's
    // current fetch are dropped on the next poll, so this stays bounded by each feed's own
    // (server-capped) article list instead of growing forever.
    val notifRssArticleSeen: Map<String, Set<String>> = emptyMap(),
    // Set true when the RSS notification is turned ON, so the worker's next poll adopts every
    // feed's current article set as a silent baseline instead of alerting for the whole backlog.
    val notifRssRebaseline: Boolean = false,
    // Defaults to MODE_NIGHT_YES to preserve the app's original dark-only behaviour for existing
    // installs. Annotated on the getter (not the constructor parameter, which is where a bare
    // annotation would land) so reads flowing into AppCompatDelegate.setDefaultNightMode are
    // type-checked against the valid night-mode constants.
    @get:AppCompatDelegate.NightMode val themeMode: Int = AppCompatDelegate.MODE_NIGHT_YES,
    // The chosen per-app language as a BCP-47 tag; "" follows the system locale list. Persisted
    // because below API 33 AppCompatDelegate.setApplicationLocales keeps the choice in memory only,
    // so without this the app reverts to the system language on every cold start.
    val languageTag: String = "",
    // Highest versionCode whose "What's New" has been shown. 0 = never recorded (fresh install),
    // so the dialog is skipped on first run and only appears after an upgrade.
    val lastSeenVersionCode: Int = 0,
    // How often StatusWorker re-fetches global transfer speeds for the status notification, in
    // milliseconds. Independent of eventPollIntervalMs so completion/recheck alerts can stay
    // prompt even when this is slowed down for battery.
    val statusRefreshIntervalMs: Long = 5_000L,
    // How often StatusWorker polls the torrent list to detect completions/rechecks, in
    // milliseconds.
    val eventPollIntervalMs: Long = 5_000L,
    // How often the live torrent-list sync (while a server screen is open) polls the server, in
    // milliseconds.
    val syncIntervalMs: Long = 5_000L,
    // App lock and privacy: the PRIVACY backup group.
    // Requires the device's biometrics or screen lock to get into the app.
    val appLockEnabled: Boolean = false,
    // How long the app may sit in the background before it locks again. 0 locks as soon as it's
    // left; AppLockSettings.TIMEOUT_NEVER only locks when the app is started afresh.
    val appLockTimeoutMs: Long = 30_000L,
    // Lock as soon as the screen turns off, regardless of appLockTimeoutMs.
    val appLockOnScreenOff: Boolean = true,
    // Blank the app's preview in the recent apps screen. Independent of the app lock.
    val hideInRecents: Boolean = false,
    // FLAG_SECURE: no screenshots, screen recordings or casting of the app's content.
    val blockScreenshots: Boolean = false,
)
