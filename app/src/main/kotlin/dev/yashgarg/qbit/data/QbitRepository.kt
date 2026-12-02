package dev.yashgarg.qbit.data

import com.github.michaelbull.result.Result
import com.github.michaelbull.result.coroutines.runSuspendCatching
import dev.yashgarg.qbit.data.manager.ClientManager
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import qbittorrent.*
import qbittorrent.models.AltSpeedSchedule
import qbittorrent.models.LogEntry
import qbittorrent.models.MainData
import qbittorrent.models.PieceState
import qbittorrent.models.RssItem
import qbittorrent.models.RssRule
import qbittorrent.models.SchedulerDays
import qbittorrent.models.SearchPlugin
import qbittorrent.models.SearchResultsPage
import qbittorrent.models.Torrent
import qbittorrent.models.TorrentFile
import qbittorrent.models.TorrentPeers
import qbittorrent.models.TorrentProperties
import qbittorrent.models.TorrentTracker

internal class MetadataStopUnsupported : IllegalStateException()

class QbitRepository
private constructor(
    private val resolveClient: suspend () -> QBittorrentClient?,
    private val manager: ClientManager? = null,
) {
    @Inject
    constructor(
        clientManager: ClientManager,
    ) : this(clientManager::checkAndGetClient, clientManager)

    /** List actions and observers must use the same client that supplied the displayed hashes. */
    internal suspend fun forCurrentClient(): QbitRepository? =
        resolveClient()?.let { current -> QbitRepository({ current }) }

    internal suspend fun forServer(id: Int): Pair<QbitRepository, QBittorrentClient> {
        val client =
            manager?.createClientForServer(id)
                ?: throw IllegalStateException("Selected server is no longer available")
        return QbitRepository({ client }) to client
    }

    internal suspend fun getCategories(): Result<List<String>, Throwable> = runSuspendCatching {
        client().getCategories().map { it.name }.sorted()
    }

    internal suspend fun getDefaultSavePath(): Result<String, Throwable> = runSuspendCatching {
        client().getDefaultSavePath()
    }

    internal suspend fun getDirectoryContent(path: String): Result<List<String>, Throwable> =
        runSuspendCatching {
            client().getDirectoryContent(path)
        }

    private suspend fun client(): QBittorrentClient =
        resolveClient() ?: throw IllegalStateException("No active qBittorrent client")

    fun observeMainData(): Flow<MainData> {
        return flow { emitAll(client().observeMainData()) }
    }

    /** Latest MainData sync error (null while reachable); stays set until the next success. */
    fun observeMainDataError(): Flow<Throwable?> {
        return flow { emitAll(client().observeMainDataError()) }
    }

    fun observeTorrent(hash: String, waitIfMissing: Boolean): Flow<Torrent> {
        return flow { emitAll(client().observeTorrent(hash, waitIfMissing)) }
    }

    fun observeTorrentPeers(hash: String): Flow<TorrentPeers> {
        return flow { emitAll(client().observeTorrentPeers(hash)) }
    }

    suspend fun getApiVersion(): Result<String, Throwable> {
        return runSuspendCatching { client().getApiVersion() }
    }

    suspend fun getVersion(): Result<String, Throwable> {
        return runSuspendCatching { client().getVersion() }
    }

    internal suspend fun getTorrentTags(hash: String): Result<List<String>?, Throwable> =
        runSuspendCatching {
            client()
                .getTorrents(hashes = listOf(hash))
                .firstOrNull {
                    it.hash.equals(hash, ignoreCase = true)
                }
                ?.tags
        }

    suspend fun addTorrentUrl(
        url: String,
        category: String? = null,
        savePath: String? = null,
        paused: Boolean? = null,
        autoTmm: Boolean? = null,
        tag: String? = null,
        stopAfterMetadata: Boolean = false,
    ): Result<Unit, Throwable> {
        return runSuspendCatching {
            val client = client()
            if (stopAfterMetadata) {
                // Older servers silently ignore unknown add parameters and would download payload.
                val parts = client.getVersion().trim().removePrefix("v").split('.')
                val major = parts.getOrNull(0)?.toIntOrNull() ?: 0
                val minor = parts.getOrNull(1)?.toIntOrNull() ?: 0
                if (!(major > 4 || major == 4 && minor >= 5)) throw MetadataStopUnsupported()
            }
            client.addTorrent {
                this.stopAfterMetadata = stopAfterMetadata
                urls.add(url)
                tag?.let(tags::add)
                this.category = category
                this.savepath = savePath
                this.paused = paused
                this.autoTMM = autoTmm
            }
        }
    }

    suspend fun addTorrentFile(
        bytes: ByteArray,
        category: String? = null,
        savePath: String? = null,
        paused: Boolean? = null,
        autoTmm: Boolean? = null,
        tag: String? = null,
    ): Result<Unit, Throwable> {
        return runSuspendCatching {
            client().addTorrent {
                rawTorrents["torrent_file"] = bytes
                tag?.let(tags::add)
                this.category = category
                this.savepath = savePath
                this.paused = paused
                this.autoTMM = autoTmm
            }
        }
    }

    suspend fun setTorrentCategory(
        hashes: List<String>,
        category: String,
    ): Result<Unit, Throwable> {
        return runSuspendCatching { client().setTorrentCategory(hashes, category) }
    }

    suspend fun createCategory(name: String, savePath: String = ""): Result<Unit, Throwable> {
        return runSuspendCatching { client().createCategory(name, savePath) }
    }

    suspend fun setTorrentLocation(hash: String, path: String): Result<Unit, Throwable> {
        return runSuspendCatching { client().setTorrentLocation(listOf(hash), path) }
    }

    suspend fun setAutoTorrentManagement(hash: String, enabled: Boolean): Result<Unit, Throwable> {
        return runSuspendCatching { client().setAutoTorrentManagement(listOf(hash), enabled) }
    }

    suspend fun addTorrentTags(hashes: List<String>, tags: List<String>): Result<Unit, Throwable> {
        return runSuspendCatching { client().addTorrentTags(hashes, tags) }
    }

    suspend fun removeTorrentTags(
        hashes: List<String>,
        tags: List<String>,
    ): Result<Unit, Throwable> {
        return runSuspendCatching { client().removeTorrentTags(hashes, tags) }
    }

    suspend fun createTags(tags: List<String>): Result<Unit, Throwable> {
        return runSuspendCatching { client().createTags(tags) }
    }

    suspend fun deleteTags(tags: List<String>): Result<Unit, Throwable> {
        return runSuspendCatching { client().deleteTags(tags) }
    }

    suspend fun deleteCategories(names: List<String>): Result<Unit, Throwable> {
        return runSuspendCatching { client().removeCategories(names) }
    }

    /**
     * Edits an existing category's save path - the officially supported operation; qBittorrent has
     * no endpoint to rename a category's identifier.
     */
    suspend fun editCategory(name: String, savePath: String): Result<Unit, Throwable> {
        return runSuspendCatching { client().editCategory(name, savePath) }
    }

    suspend fun removeTorrents(
        hashes: List<String>,
        deleteFiles: Boolean = false,
    ): Result<Unit, Throwable> {
        return runSuspendCatching { client().deleteTorrents(hashes, deleteFiles) }
    }

    suspend fun getLogs(): Result<List<LogEntry>, Throwable> {
        return runSuspendCatching { client().getLogs() }
    }

    suspend fun toggleTorrentsState(hashes: List<String>, pause: Boolean): Result<Unit, Throwable> {
        return runSuspendCatching {
            if (pause) client().pauseTorrents(hashes) else client().resumeTorrents(hashes)
        }
    }

    suspend fun getSpeedLimitMode(): Result<Int, Throwable> {
        return runSuspendCatching { client().getSpeedLimitsMode() }
    }

    suspend fun toggleSpeedLimitsMode(): Result<Unit, Throwable> {
        return runSuspendCatching { client().toggleSpeedLimitsMode() }
    }

    /** Per-torrent limits are in bytes/s; 0 means unlimited. */
    suspend fun setTorrentDownloadLimit(hash: String, limit: Long): Result<Unit, Throwable> {
        return runSuspendCatching { client().setTorrentDownloadLimit(listOf(hash), limit) }
    }

    suspend fun setTorrentUploadLimit(hash: String, limit: Long): Result<Unit, Throwable> {
        return runSuspendCatching { client().setTorrentUploadLimit(listOf(hash), limit) }
    }

    /**
     * Share limits. For each value: -2 = use the global limit, -1 = no limit, else the limit
     * ([ratioLimit] as a ratio, [seedingTimeMinutes] in minutes).
     */
    suspend fun setTorrentShareLimits(
        hash: String,
        ratioLimit: Float,
        seedingTimeMinutes: Long,
        inactiveSeedingTimeMinutes: Long,
    ): Result<Unit, Throwable> {
        return runSuspendCatching {
            client()
                .setTorrentShareLimits(
                    listOf(hash),
                    ratioLimit,
                    seedingTimeMinutes,
                    inactiveSeedingTimeMinutes,
                )
        }
    }

    /** Global limits are in bytes/s; 0 means unlimited. */
    suspend fun getGlobalDownloadLimit(): Result<Int, Throwable> {
        return runSuspendCatching { client().getGlobalDownloadLimit() }
    }

    suspend fun setGlobalDownloadLimit(limit: Int): Result<Unit, Throwable> {
        return runSuspendCatching { client().setGlobalDownloadLimit(limit) }
    }

    suspend fun getGlobalUploadLimit(): Result<Int, Throwable> {
        return runSuspendCatching { client().getGlobalUploadLimit() }
    }

    suspend fun setGlobalUploadLimit(limit: Int): Result<Unit, Throwable> {
        return runSuspendCatching { client().setGlobalUploadLimit(limit) }
    }

    /**
     * Alternate speed limits live in the server's app preferences. Despite the API docs' "KiB/s"
     * wording, on real servers (verified on qBit 5.2.2: a stored 1024 shows as 1 KiB in the WebUI)
     * these are in **bytes/s** — same unit as the transfer endpoints — with -1 meaning "no limit".
     * So we only translate the -1 (no limit) <-> 0 (unlimited) sentinel; no KiB conversion. Returns
     * download-to-upload in bytes/s.
     */
    suspend fun getAltSpeedLimits(): Result<Pair<Int, Int>, Throwable> {
        return runSuspendCatching {
            val prefs = client().getPreferences()
            val dl = prefs.getValue("alt_dl_limit").jsonPrimitive.content.toInt()
            val ul = prefs.getValue("alt_up_limit").jsonPrimitive.content.toInt()
            prefLimitToBytes(dl) to prefLimitToBytes(ul)
        }
    }

    suspend fun setAltSpeedLimits(
        downloadBytesPerSec: Int?,
        uploadBytesPerSec: Int?,
    ): Result<Unit, Throwable> {
        return runSuspendCatching {
            client()
                .setPreferences(
                    buildJsonObject {
                        downloadBytesPerSec?.let { put("alt_dl_limit", bytesToPrefLimit(it)) }
                        uploadBytesPerSec?.let { put("alt_up_limit", bytesToPrefLimit(it)) }
                    },
                )
        }
    }

    /** Whether the server has torrent queueing enabled (an app preference). */
    suspend fun isQueueingEnabled(): Result<Boolean, Throwable> {
        return runSuspendCatching {
            client().getPreferences()["queueing_enabled"]?.jsonPrimitive?.booleanOrNull ?: false
        }
    }

    suspend fun setQueueingEnabled(enabled: Boolean): Result<Unit, Throwable> {
        return runSuspendCatching {
            client().setPreferences(buildJsonObject { put("queueing_enabled", enabled) })
        }
    }

    /**
     * Whether newly added torrents default to Auto Torrent Management (a global server setting).
     */
    suspend fun getAutoTmmEnabled(): Result<Boolean, Throwable> {
        return runSuspendCatching { client().getAutoTmmEnabled() }
    }

    suspend fun setAutoTmmEnabled(enabled: Boolean): Result<Unit, Throwable> {
        return runSuspendCatching { client().setAutoTmmEnabled(enabled) }
    }

    /** Whether the server fetches RSS feeds at all - distinct from per-rule auto-downloading. */
    suspend fun getRssProcessingEnabled(): Result<Boolean, Throwable> {
        return runSuspendCatching { client().getRssProcessingEnabled() }
    }

    suspend fun setRssProcessingEnabled(enabled: Boolean): Result<Unit, Throwable> {
        return runSuspendCatching { client().setRssProcessingEnabled(enabled) }
    }

    /** Whether matching RSS rules auto-download torrents - distinct from fetching the feeds. */
    suspend fun getRssAutoDownloadingEnabled(): Result<Boolean, Throwable> {
        return runSuspendCatching { client().getRssAutoDownloadingEnabled() }
    }

    suspend fun setRssAutoDownloadingEnabled(enabled: Boolean): Result<Unit, Throwable> {
        return runSuspendCatching { client().setRssAutoDownloadingEnabled(enabled) }
    }

    /**
     * The window during which the server swaps to its alternate speed limits, and on which days.
     * Times are minutes from midnight, matching the app's other time-of-day settings.
     */
    suspend fun getAltSpeedSchedule(): Result<AltSpeedSchedule, Throwable> {
        return runSuspendCatching {
            val prefs = client().getPreferences()
            fun int(key: String) = prefs[key]?.jsonPrimitive?.content?.toIntOrNull() ?: 0
            AltSpeedSchedule(
                enabled = prefs["scheduler_enabled"]?.jsonPrimitive?.booleanOrNull ?: false,
                fromMinutesOfDay = int("schedule_from_hour") * 60 + int("schedule_from_min"),
                toMinutesOfDay = int("schedule_to_hour") * 60 + int("schedule_to_min"),
                days = SchedulerDays.fromValue(int("scheduler_days")),
            )
        }
    }

    suspend fun setAltSpeedSchedule(schedule: AltSpeedSchedule): Result<Unit, Throwable> {
        return runSuspendCatching {
            client()
                .setPreferences(
                    buildJsonObject {
                        put("scheduler_enabled", schedule.enabled)
                        // The server only applies a time when both halves of the pair are present,
                        // so hour and minute always travel together.
                        put("schedule_from_hour", schedule.fromMinutesOfDay / 60)
                        put("schedule_from_min", schedule.fromMinutesOfDay % 60)
                        put("schedule_to_hour", schedule.toMinutesOfDay / 60)
                        put("schedule_to_min", schedule.toMinutesOfDay % 60)
                        put("scheduler_days", schedule.days.value)
                    },
                )
        }
    }

    // Preference limit (-1 = no limit) as app-side bytes/s (0 = unlimited).
    private fun prefLimitToBytes(pref: Int): Int = if (pref <= 0) 0 else pref

    // App-side bytes/s (0 = unlimited) as a preference limit (-1 = no limit).
    private fun bytesToPrefLimit(bytes: Int): Int = if (bytes <= 0) -1 else bytes

    suspend fun setForceStart(hash: String, value: Boolean): Result<Unit, Throwable> {
        return runSuspendCatching { client().setForceStart(listOf(hash), value) }
    }

    suspend fun setSuperSeeding(hash: String, value: Boolean): Result<Unit, Throwable> {
        return runSuspendCatching { client().setSuperSeeding(listOf(hash), value) }
    }

    suspend fun toggleSequentialDownload(hash: String): Result<Unit, Throwable> {
        return runSuspendCatching { client().toggleSequentialDownload(listOf(hash)) }
    }

    suspend fun toggleFirstLastPriority(hash: String): Result<Unit, Throwable> {
        return runSuspendCatching { client().toggleFirstLastPriority(listOf(hash)) }
    }

    suspend fun recheckTorrents(hashes: List<String>): Result<Unit, Throwable> {
        return runSuspendCatching { client().recheckTorrents(hashes) }
    }

    suspend fun reannounceTorrents(hashes: List<String>): Result<Unit, Throwable> {
        return runSuspendCatching { client().reannounceTorrents(hashes) }
    }

    suspend fun renameTorrent(hash: String, name: String): Result<Unit, Throwable> {
        return runSuspendCatching { client().setTorrentName(hash, name) }
    }

    /**
     * Queue-priority actions. These only have an effect when torrent queueing is enabled on the
     * server; qBittorrent otherwise reports every torrent's priority as -1 and ignores the call.
     */
    suspend fun increaseTorrentPriority(hashes: List<String>): Result<Unit, Throwable> {
        return runSuspendCatching { client().increasePriority(hashes) }
    }

    suspend fun decreaseTorrentPriority(hashes: List<String>): Result<Unit, Throwable> {
        return runSuspendCatching { client().decreasePriority(hashes) }
    }

    suspend fun maxTorrentPriority(hashes: List<String>): Result<Unit, Throwable> {
        return runSuspendCatching { client().maxPriority(hashes) }
    }

    suspend fun minTorrentPriority(hashes: List<String>): Result<Unit, Throwable> {
        return runSuspendCatching { client().minPriority(hashes) }
    }

    suspend fun banPeers(peers: List<String>): Result<Unit, Throwable> {
        return runSuspendCatching { client().banPeers(peers) }
    }

    suspend fun getTorrentProperties(hash: String): Result<TorrentProperties, Throwable> {
        return runSuspendCatching { client().getTorrentProperties(hash) }
    }

    suspend fun getTorrentTrackers(hash: String): Result<List<TorrentTracker>, Throwable> {
        return runSuspendCatching { client().getTrackers(hash) ?: emptyList() }
    }

    suspend fun getPieceStates(hash: String): Result<List<PieceState>, Throwable> {
        return runSuspendCatching { client().getPieceStates(hash) }
    }

    suspend fun addTorrentTrackers(hash: String, urls: List<String>): Result<Unit, Throwable> {
        return runSuspendCatching { client().addTrackers(hash, urls) }
    }

    suspend fun editTorrentTracker(
        hash: String,
        originalUrl: String,
        newUrl: String,
    ): Result<Unit, Throwable> {
        return runSuspendCatching { client().editTrackers(hash, originalUrl, newUrl) }
    }

    suspend fun removeTorrentTrackers(hash: String, urls: List<String>): Result<Unit, Throwable> {
        return runSuspendCatching { client().removeTrackers(hash, urls) }
    }

    suspend fun getTorrentFiles(hash: String): Result<List<TorrentFile>, Throwable> {
        return runSuspendCatching { client().getTorrentFiles(hash) }
    }

    /** [oldPath]/[newPath] are relative to the torrent root, "/"-separated. */
    suspend fun renameFile(
        hash: String,
        oldPath: String,
        newPath: String,
    ): Result<Unit, Throwable> {
        return runSuspendCatching { client().renameFile(hash, oldPath, newPath) }
    }

    suspend fun renameFolder(
        hash: String,
        oldPath: String,
        newPath: String,
    ): Result<Unit, Throwable> {
        return runSuspendCatching { client().renameFolder(hash, oldPath, newPath) }
    }

    /** Priorities: 0 = do not download, 1 = normal, 6 = high, 7 = maximal. */
    suspend fun setFilePriority(
        hash: String,
        ids: List<Int>,
        priority: Int,
    ): Result<Unit, Throwable> {
        return runSuspendCatching { client().setFilePriority(hash, ids, priority) }
    }

    suspend fun getRssItems(): Result<List<RssItem>, Throwable> {
        return runSuspendCatching { client().getRssItems() }
    }

    suspend fun addRssFolder(path: String): Result<Unit, Throwable> {
        return runSuspendCatching { client().addRssFolder(path) }
    }

    suspend fun addRssFeed(url: String, path: String? = null): Result<Unit, Throwable> {
        return runSuspendCatching { client().addRssFeed(url, path) }
    }

    suspend fun removeRssItem(itemPath: String): Result<Unit, Throwable> {
        return runSuspendCatching { client().removeRssItem(itemPath) }
    }

    suspend fun moveRssItem(itemPath: String, destPath: String): Result<Unit, Throwable> {
        return runSuspendCatching { client().moveRssItem(itemPath, destPath) }
    }

    suspend fun markRssItemAsRead(
        itemPath: String,
        articleId: String? = null,
    ): Result<Unit, Throwable> {
        return runSuspendCatching { client().markRssItemAsRead(itemPath, articleId) }
    }

    suspend fun refreshRssItem(itemPath: String): Result<Unit, Throwable> {
        return runSuspendCatching { client().refreshRssItem(itemPath) }
    }

    suspend fun getRssRules(): Result<Map<String, RssRule>, Throwable> {
        return runSuspendCatching { client().getRssRules() }
    }

    suspend fun setRssRule(ruleName: String, rule: RssRule): Result<Unit, Throwable> {
        return runSuspendCatching { client().setRssRule(ruleName, rule) }
    }

    suspend fun renameRssRule(ruleName: String, newRuleName: String): Result<Unit, Throwable> {
        return runSuspendCatching { client().renameRssRule(ruleName, newRuleName) }
    }

    suspend fun removeRssRule(ruleName: String): Result<Unit, Throwable> {
        return runSuspendCatching { client().removeRssRule(ruleName) }
    }

    suspend fun getRssMatchingArticles(
        ruleName: String,
    ): Result<Map<String, List<String>>, Throwable> {
        return runSuspendCatching { client().getRssMatchingArticles(ruleName) }
    }

    /** Minutes between automatic RSS refreshes - a single global setting, not per-feed. */
    suspend fun getRssRefreshInterval(): Result<Int, Throwable> {
        return runSuspendCatching { client().getRssRefreshIntervalMinutes() }
    }

    suspend fun setRssRefreshInterval(minutes: Int): Result<Unit, Throwable> {
        return runSuspendCatching {
            client().setPreferences(buildJsonObject { put("rss_refresh_interval", minutes) })
        }
    }

    /** Maximum number of articles qBittorrent keeps per RSS feed - a single global setting. */
    suspend fun getRssMaxArticlesPerFeed(): Result<Int, Throwable> {
        return runSuspendCatching { client().getRssMaxArticlesPerFeed() }
    }

    suspend fun setRssMaxArticlesPerFeed(count: Int): Result<Unit, Throwable> {
        return runSuspendCatching {
            client().setPreferences(buildJsonObject { put("rss_max_articles_per_feed", count) })
        }
    }

    suspend fun getSearchPlugins(): Result<List<SearchPlugin>, Throwable> {
        return runSuspendCatching { client().getSearchPlugins() }
    }

    suspend fun startSearch(
        pattern: String,
        plugins: List<String> = listOf(SEARCH_PLUGINS_ENABLED),
        category: String = SEARCH_CATEGORY_ALL,
    ): Result<Int, Throwable> {
        return runSuspendCatching { client().startSearch(pattern, plugins, category) }
    }

    suspend fun getSearchResults(
        id: Int,
        limit: Int = 0,
        offset: Int = 0,
    ): Result<SearchResultsPage, Throwable> {
        return runSuspendCatching { client().getSearchResults(id, limit, offset) }
    }

    suspend fun stopSearch(id: Int): Result<Unit, Throwable> {
        return runSuspendCatching { client().stopSearch(id) }
    }

    suspend fun deleteSearch(id: Int): Result<Unit, Throwable> {
        return runSuspendCatching { client().deleteSearch(id) }
    }

    suspend fun enableSearchPlugins(
        names: List<String>,
        enabled: Boolean,
    ): Result<Unit, Throwable> {
        return runSuspendCatching { client().enableSearchPlugins(names, enabled) }
    }

    suspend fun installSearchPlugins(sources: List<String>): Result<Unit, Throwable> {
        return runSuspendCatching { client().installSearchPlugins(sources) }
    }

    suspend fun uninstallSearchPlugins(names: List<String>): Result<Unit, Throwable> {
        return runSuspendCatching { client().uninstallSearchPlugins(names) }
    }

    suspend fun updateSearchPlugins(): Result<Unit, Throwable> {
        return runSuspendCatching { client().updateSearchPlugins() }
    }
}
