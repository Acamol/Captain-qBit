package dev.yashgarg.qbit.worker

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationCompat.Action
import androidx.datastore.core.DataStore
import androidx.hilt.work.HiltWorker
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dev.yashgarg.qbit.MainActivity
import dev.yashgarg.qbit.QbitApplication
import dev.yashgarg.qbit.R
import dev.yashgarg.qbit.common.R as CommonR
import dev.yashgarg.qbit.data.daos.ConfigDao
import dev.yashgarg.qbit.data.manager.ClientManager
import dev.yashgarg.qbit.data.models.AppPreferences
import dev.yashgarg.qbit.data.models.OwnAdds
import dev.yashgarg.qbit.data.models.OwnAdds.pruned
import dev.yashgarg.qbit.data.models.activeServer
import dev.yashgarg.qbit.notifications.AppNotificationManager
import dev.yashgarg.qbit.notifications.EventNotificationOpenActivity
import dev.yashgarg.qbit.notifications.EventNotifications
import dev.yashgarg.qbit.ui.rss.flattenFeeds
import dev.yashgarg.qbit.utils.LocalizedContext
import dev.yashgarg.qbit.utils.TorrentFileParser
import dev.yashgarg.qbit.utils.nowMinutesOfDay
import dev.yashgarg.qbit.utils.shouldSilenceEventAlert
import dev.yashgarg.qbit.utils.toHumanReadable
import dev.yashgarg.qbit.widget.StatusWidgetState
import dev.yashgarg.qbit.widget.StatusWidgetUpdater
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import qbittorrent.getGlobalTransferInfo
import qbittorrent.getRssItems
import qbittorrent.getRssRefreshIntervalMinutes
import qbittorrent.getSpeedLimitsMode
import qbittorrent.getTorrents
import qbittorrent.models.RssItem
import qbittorrent.models.Torrent

@HiltWorker
class StatusWorker
@AssistedInject
constructor(
    @Assisted appContext: Context,
    @Assisted workerParams: WorkerParameters,
    private val clientManager: ClientManager,
    private val prefsStore: DataStore<AppPreferences>,
    private val configDao: ConfigDao,
) : CoroutineWorker(appContext, workerParams) {

    // Notification text has to honour the language chosen in the app, which the worker's
    // applicationContext does not below API 33. Channel ids are translatable="false" and stay on
    // the raw context, as do the Intents and the notification manager itself.
    private val localized: Context
        get() = LocalizedContext.of(applicationContext)

    // Lets WorkManager start this as an expedited foreground service right away. Pick the channel
    // up front from the user's prefs so an events-only user never even briefly sees the louder
    // status notification.
    override suspend fun getForegroundInfo(): ForegroundInfo {
        (applicationContext as QbitApplication).startup.awaitReady()
        val prefs = prefsStore.data.first()
        val serverName = serverName(prefs)
        return if (prefs.statusNotification) {
            createForegroundInfo(
                localized.getString(CommonR.string.status_connecting),
                "",
                serverName = serverName,
            )
        } else {
            createForegroundInfo(
                null,
                localized.getString(CommonR.string.status_alerts_are_on),
                minimal = true,
                serverName = serverName,
            )
        }
    }

    private suspend fun serverName(prefs: AppPreferences): String? =
        configDao.getConfigs().first().activeServer(prefs.activeServerId)?.serverName

    override suspend fun doWork(): Result {
        // Promote to a foreground service immediately, while the app is still likely in the
        // foreground. If we waited until the first data emission (which needs a server round
        // trip), the user could background the app first and Android 12+ would then block the
        // foreground-service start, so the notification would never appear.
        setForeground(getForegroundInfo())
        getStatus()
        return Result.success()
    }

    // Serves the ongoing status notification, torrent-event alerts (completed / checked), and RSS
    // new-article alerts out of a single loop, but on independent cadences (statusRefreshIntervalMs
    // / eventPollIntervalMs / rssIntervalMs) — so slowing the speed readout down for battery
    // doesn't
    // also delay completion alerts. The user can toggle each independently in Settings; the service
    // keeps running while any of them is enabled, and stops itself once all are off.
    private suspend fun getStatus() {
        var lastStatusFetch = 0L
        var lastEventFetch = 0L
        var lastRssFetch = 0L
        var lastWidgetCountsFetch = 0L
        // Refetched from the server each time the RSS branch actually runs (see below) - there's no
        // separate app-side setting for this on purpose, since checking faster than qBittorrent's
        // own rss_refresh_interval just re-reads the same cached articles. Falls back to a sane
        // default until the first successful fetch.
        var rssIntervalMs = 300_000L
        while (true) {
            val prefs = prefsStore.data.first()
            val eventsOn = prefs.notifyOnComplete || prefs.notifyOnChecked || prefs.notifyOnAdded
            val rssOn = prefs.notifyOnNewRssArticles
            if (!prefs.statusNotification && !eventsOn && !rssOn) return
            // Re-checked every tick (not just at start) so blocking notifications mid-session -
            // e.g. via system Settings, without touching the app - stops this loop's polling and
            // releases the foreground service on its very next iteration, rather than only when
            // something external (app foreground, a Settings toggle) happens to re-enqueue.
            if (!AppNotificationManager.notificationsEnabled(applicationContext)) return

            // Fetch the client each tick so the worker follows a server switch (setActiveServer
            // rebuilds it); a captured reference would keep polling the old server.
            val client = clientManager.checkAndGetClient()
            if (client == null) {
                delay(RECONNECT_RETRY_MS)
                continue
            }

            val now = System.currentTimeMillis()

            if (prefs.statusNotification) {
                if (now - lastStatusFetch >= prefs.statusRefreshIntervalMs) {
                    try {
                        val info = client.getGlobalTransferInfo()
                        val hasWidgets = StatusWidgetUpdater.hasWidgets(applicationContext)
                        val slow =
                            hasWidgets && now - lastWidgetCountsFetch >= WIDGET_COUNTS_INTERVAL_MS
                        val altSpeed =
                            if (prefs.showAltSpeedInStatusNotification || slow) {
                                readAlternativeSpeedMode(
                                    read = { client.getSpeedLimitsMode() },
                                    onError = {
                                        Log.w(
                                            "StatusWorker",
                                            "Failed to read speed limits mode",
                                            it,
                                        )
                                    },
                                )
                            } else null
                        if (hasWidgets) {
                            // Speeds ride along with every status tick for free; the torrent list
                            // behind the counts (and the alt-speed mode) is fetched far less often.
                            if (slow) lastWidgetCountsFetch = now
                            StatusWidgetUpdater.showTransfer(
                                applicationContext,
                                serverName(prefs),
                                info,
                                counts =
                                    if (slow) StatusWidgetState.countsOf(client.getTorrents())
                                    else null,
                                altSpeedLimits = if (slow) altSpeed else null,
                            )
                        }
                        setForeground(
                            createForegroundInfo(
                                localized.getString(CommonR.string.status_server_connected),
                                statusNotificationText(
                                    speeds =
                                        localized.getString(
                                            CommonR.string.status_dl_ul_speed,
                                            info.dlInfoSpeed.toHumanReadable(),
                                            info.upInfoSpeed.toHumanReadable(),
                                        ),
                                    indicatorEnabled = prefs.showAltSpeedInStatusNotification,
                                    altSpeed = altSpeed,
                                    indicator =
                                        localized.getString(
                                            CommonR.string.notification_alt_speed_active,
                                        ),
                                ),
                                serverName = serverName(prefs),
                            ),
                        )
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        // Show the server is unreachable rather than freezing the last live
                        // readout.
                        if (StatusWidgetUpdater.hasWidgets(applicationContext)) {
                            StatusWidgetUpdater.showStatus(
                                applicationContext,
                                StatusWidgetState.Status.OFFLINE,
                                serverName(prefs),
                            )
                        }
                        setForeground(
                            createForegroundInfo(
                                localized.getString(CommonR.string.status_server_offline),
                                localized.getString(CommonR.string.status_reconnecting),
                                serverName = serverName(prefs),
                            ),
                        )
                    }
                    lastStatusFetch = now
                }
            } else {
                // Events/RSS-only: Android still requires an ongoing notification for the
                // service, so show a minimal, min-importance one (no sound/status-bar icon)
                // instead of the speed readout.
                setForeground(
                    createForegroundInfo(
                        null,
                        localized.getString(CommonR.string.status_alerts_are_on),
                        minimal = true,
                        serverName = serverName(prefs),
                    ),
                )
            }

            if (eventsOn && now - lastEventFetch >= prefs.eventPollIntervalMs) {
                try {
                    val torrents = client.getTorrents()
                    if (prefs.notifyOnComplete) notifyCompletions(torrents, prefs)
                    if (prefs.notifyOnChecked) notifyRechecks(torrents, prefs)
                    if (prefs.notifyOnAdded) notifyAdded(client, torrents, prefs)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Transient error — retry on the next tick.
                }
                lastEventFetch = now
            }

            if (rssOn && now - lastRssFetch >= rssIntervalMs) {
                try {
                    rssIntervalMs = client.getRssRefreshIntervalMinutes().coerceAtLeast(1) * 60_000L
                    notifyNewRssArticles(client.getRssItems(), prefs)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Transient error — retry on the next tick.
                }
                lastRssFetch = now
            }

            // Tick at the finer-grained of the active cadences; each branch above only does its
            // own (network-hitting) work once its own interval has actually elapsed.
            val nextTick =
                listOfNotNull(
                        prefs.statusRefreshIntervalMs.takeIf { prefs.statusNotification },
                        prefs.eventPollIntervalMs.takeIf { eventsOn },
                        rssIntervalMs.takeIf { rssOn },
                    )
                    .min()
                    .coerceAtLeast(MIN_TICK_MS)
            delay(nextTick)
        }
    }

    /**
     * Fire a "download complete" alert for any torrent whose completion is newer than the
     * per-server watermark, then advance (and persist) the watermark. Using qBittorrent's own
     * `completion_on` timestamp — rather than diffing progress across our polls — means completions
     * that happen while this worker isn't running are still caught on the next poll, and rechecks
     * (which don't change completion_on) never re-alert. The watermark is written only when it
     * moves.
     */
    private suspend fun notifyCompletions(torrents: List<Torrent>, prefs: AppPreferences) {
        val serverId = prefs.activeServerId
        // Only actually-complete torrents carry a real completion_on; incomplete ones report -1.
        val completed = torrents.filter { it.progress >= 1f && it.completedOn > 0 }
        val newestCompletion = completed.maxOfOrNull { it.completedOn } ?: 0L

        // Adopt the current state as a silent baseline when the toggle was just enabled, or the
        // very
        // first time we watch this server. This both suppresses completions that predate our
        // interest and — because the watermark is now written even when nothing is complete yet —
        // ensures the *next* completion actually alerts.
        if (prefs.notifCompleteRebaseline || prefs.notifCompletionSeen[serverId] == null) {
            prefsStore.updateData {
                it.copy(
                    notifCompletionSeen = it.notifCompletionSeen + (serverId to newestCompletion),
                    notifCompleteRebaseline = false,
                )
            }
            return
        }

        val watermark = prefs.notifCompletionSeen[serverId] ?: newestCompletion
        completed
            .filter { it.completedOn > watermark }
            .forEach {
                notifyEvent(
                    "complete:${it.hash}".hashCode(),
                    localized.getString(CommonR.string.status_download_complete),
                    it.name,
                    torrentHash = it.hash,
                )
            }
        if (newestCompletion > watermark) persistCompletionWatermark(serverId, newestCompletion)
    }

    private suspend fun persistCompletionWatermark(serverId: Int, value: Long) {
        prefsStore.updateData {
            it.copy(notifCompletionSeen = it.notifCompletionSeen + (serverId to value))
        }
    }

    /**
     * Fire a "torrent added" alert for any torrent whose `added_on` is newer than the per-server
     * watermark, then advance it. Mirrors [notifyCompletions]: the first poll after enabling (or on
     * a server never watched) is adopted silently so existing torrents don't alert.
     */
    private suspend fun notifyAdded(
        client: qbittorrent.QBittorrentClient,
        torrents: List<Torrent>,
        prefs: AppPreferences,
    ) {
        val serverId = prefs.activeServerId
        val newest = torrents.maxOfOrNull { it.addedOn } ?: 0L

        if (prefs.notifAddedRebaseline || prefs.notifAddedSeen[serverId] == null) {
            prefsStore.updateData {
                it.copy(
                    notifAddedSeen = it.notifAddedSeen + (serverId to newest),
                    notifAddedAtMark =
                        it.notifAddedAtMark +
                            (serverId to
                                torrents
                                    .filter { t -> t.addedOn == newest }
                                    .map { t -> t.hash }
                                    .toSet()),
                    notifAddedRebaseline = false,
                )
            }
            return
        }

        val watermark = prefs.notifAddedSeen[serverId] ?: newest
        val now = System.currentTimeMillis()
        val ownAdds = prefs.notifOwnAdds.pruned(now)
        val consumed = mutableSetOf<String>()
        val atMark = prefs.notifAddedAtMark[serverId].orEmpty()
        val fresh = torrents.filter {
            it.addedOn > watermark || (it.addedOn == watermark && it.hash !in atMark)
        }
        val rssMatcher =
            if (prefs.notifyIgnoreRssAdds && fresh.isNotEmpty()) rssMatcher(client) else null
        fresh.forEach {
            val ownKey = OwnAdds.key(serverId, it.hash)
            if (ownKey in ownAdds) {
                consumed += ownKey
                return@forEach
            }
            if (rssMatcher != null && rssMatcher(it)) return@forEach
            notifyEvent(
                "added:${it.hash}".hashCode(),
                localized.getString(CommonR.string.status_torrent_added),
                it.name,
                torrentHash = it.hash,
            )
        }
        val mark = maxOf(newest, watermark)
        if (
            newest > watermark ||
                fresh.isNotEmpty() ||
                consumed.isNotEmpty() ||
                ownAdds.size != prefs.notifOwnAdds.size
        ) {
            prefsStore.updateData {
                it.copy(
                    notifAddedSeen = it.notifAddedSeen + (serverId to mark),
                    notifAddedAtMark =
                        it.notifAddedAtMark +
                            (serverId to
                                torrents
                                    .filter { t -> t.addedOn == mark }
                                    .map { t -> t.hash }
                                    .toSet()),
                    notifOwnAdds = it.notifOwnAdds.pruned(now) - consumed,
                )
            }
        }
    }

    /**
     * Builds a predicate telling whether a torrent came from an RSS article: its hash matches the
     * article's magnet, or its name equals the article title. Null when the articles can't be read,
     * so nothing is suppressed on error.
     */
    private suspend fun rssMatcher(
        client: qbittorrent.QBittorrentClient,
    ): ((Torrent) -> Boolean)? {
        val articles =
            try {
                client.getRssItems().flattenFeeds().flatMap { it.articles }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                return null
            }
        val hashes =
            articles
                .flatMap { listOfNotNull(it.torrentURL, it.link) }
                .mapNotNull { TorrentFileParser.magnetHash(it) }
                .toSet()
        val titles = articles.map { it.title.trim().lowercase() }.toSet()
        return { t -> t.hash.lowercase() in hashes || t.name.trim().lowercase() in titles }
    }

    /**
     * Fire a "check complete" alert for any torrent that was being checked as of the last poll but
     * no longer is. The set of currently-checking hashes is persisted per server (like the
     * completion watermark), so this survives the worker restarting and never needs a live
     * in-memory baseline. A torrent already done when we first watch is never in the set, so it
     * doesn't alert; one caught mid-check is recorded and alerts once it finishes.
     */
    private suspend fun notifyRechecks(torrents: List<Torrent>, prefs: AppPreferences) {
        val serverId = prefs.activeServerId
        val byHash = torrents.associateBy(Torrent::hash)
        val nowChecking = torrents.filter { it.state.isChecking() }.map(Torrent::hash).toSet()

        // Just enabled: adopt the current checking set as a silent baseline so we don't fire for
        // rechecks that finished while the toggle was off.
        if (prefs.notifCheckedRebaseline) {
            prefsStore.updateData {
                it.copy(
                    notifCheckingSeen = it.notifCheckingSeen + (serverId to nowChecking),
                    notifCheckedRebaseline = false,
                )
            }
            return
        }

        val wasChecking = prefs.notifCheckingSeen[serverId] ?: emptySet()

        wasChecking.forEach { hash ->
            if (hash !in nowChecking) {
                byHash[hash]?.let {
                    notifyEvent(
                        "checked:$hash".hashCode(),
                        localized.getString(CommonR.string.status_check_complete),
                        it.name,
                    )
                }
            }
        }
        if (nowChecking != wasChecking) {
            prefsStore.updateData {
                it.copy(notifCheckingSeen = it.notifCheckingSeen + (serverId to nowChecking))
            }
        }
    }

    /**
     * Fire a "new articles" alert per feed that has any article id not yet accounted for, then
     * record every feed's current article ids so the same articles never re-alert. Keyed by
     * `serverId|feedPath` (not just serverId, like the torrent watermarks above) since a server can
     * have many feeds at once. A feed with no stored baseline yet - newly added since RSS
     * notifications were turned on - is seeded silently rather than alerting for its whole existing
     * backlog.
     */
    private suspend fun notifyNewRssArticles(items: List<RssItem>, prefs: AppPreferences) {
        val serverId = prefs.activeServerId
        val feeds = items.flattenFeeds()

        if (prefs.notifRssRebaseline) {
            val baseline = feeds.associate {
                feedKey(serverId, it.path) to it.articles.map { a -> a.id }.toSet()
            }
            prefsStore.updateData {
                it.copy(
                    notifRssArticleSeen = it.notifRssArticleSeen + baseline,
                    notifRssRebaseline = false,
                )
            }
            return
        }

        var updatedSeen = prefs.notifRssArticleSeen
        feeds.forEach { feed ->
            val key = feedKey(serverId, feed.path)
            val currentIds = feed.articles.map { it.id }.toSet()
            val previouslySeen = updatedSeen[key]
            if (previouslySeen == null) {
                updatedSeen = updatedSeen + (key to currentIds)
                return@forEach
            }

            val newArticles = feed.articles.filter { it.id !in previouslySeen }
            if (newArticles.isNotEmpty()) {
                notifyEvent(
                    "rss:$key".hashCode(),
                    localized.resources.getQuantityString(
                        CommonR.plurals.status_new_rss_articles,
                        newArticles.size,
                    ),
                    if (newArticles.size == 1) newArticles.first().title
                    else
                        localized.getString(
                            CommonR.string.status_new_articles_in_feed,
                            newArticles.size,
                            feed.name,
                        ),
                    rssItemPath = feed.path,
                )
            }
            updatedSeen = updatedSeen + (key to currentIds)
        }
        if (updatedSeen != prefs.notifRssArticleSeen) {
            prefsStore.updateData { it.copy(notifRssArticleSeen = updatedSeen) }
        }
    }

    private fun feedKey(serverId: Int, feedPath: String) = "$serverId|$feedPath"

    // Read at post time rather than passed down from the poll loop, so a window that opens or
    // closes between polls takes effect on the very next alert.
    private suspend fun inQuietHours(): Boolean {
        val prefs = prefsStore.data.first()
        return shouldSilenceEventAlert(
            prefs.eventAlertMode,
            nowMinutesOfDay(),
            prefs.quietHoursStartMinutes,
            prefs.quietHoursEndMinutes,
        )
    }

    private suspend fun notifyEvent(
        id: Int,
        title: String,
        content: String,
        torrentHash: String? = null,
        rssItemPath: String? = null,
    ) {
        val intent =
            Intent(applicationContext, EventNotificationOpenActivity::class.java).apply {
                if (torrentHash != null) putExtra(MainActivity.EXTRA_TORRENT_HASH, torrentHash)
                if (rssItemPath != null) putExtra(MainActivity.EXTRA_RSS_ITEM_PATH, rssItemPath)
                putExtra(EventNotifications.EXTRA_NOTIFICATION_ID, id)
            }
        val pendingIntent =
            PendingIntent.getActivity(
                applicationContext,
                id,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        EventNotifications.post(
            localized,
            id,
            title,
            content,
            pendingIntent,
            quiet = inQuietHours(),
        )
    }

    private fun Torrent.State.isChecking(): Boolean =
        this == Torrent.State.CHECKING_UP ||
            this == Torrent.State.CHECKING_DL ||
            this == Torrent.State.CHECKING_RESUME_DATA

    private fun createForegroundInfo(
        status: String?,
        text: String,
        minimal: Boolean = false,
        serverName: String? = null,
    ): ForegroundInfo {
        val closeIntent = WorkManager.getInstance(applicationContext).createCancelPendingIntent(id)
        val intent =
            Intent(applicationContext, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
            }
        val pendingIntent =
            PendingIntent.getActivity(applicationContext, 0, intent, PendingIntent.FLAG_IMMUTABLE)
        val channelId =
            applicationContext.getString(
                if (minimal) CommonR.string.monitor_channel_id
                else CommonR.string.status_channel_id,
            )
        val notification =
            AppNotificationManager.createNotification(
                applicationContext,
                serverName ?: localized.getString(CommonR.string.app_name),
                text,
                R.drawable.ic_stat_qbit,
                persistent = true,
                actions =
                    listOf(
                        Action(
                            null,
                            localized.getString(CommonR.string.stop_monitoring_action),
                            closeIntent,
                        ),
                    ),
                contentIntent = pendingIntent,
                channelId = channelId,
                priority =
                    if (minimal) NotificationCompat.PRIORITY_MIN
                    else NotificationCompat.PRIORITY_LOW,
                subText = status,
            )
        // Android 10+ requires declaring a foreground service type for setForeground(). From
        // Android 14 we use specialUse: this monitor runs as long as the user keeps it enabled,
        // and Android 15 force-stops dataSync services after 6 hours.
        return when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE ->
                ForegroundInfo(1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ->
                ForegroundInfo(1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            else -> ForegroundInfo(1, notification)
        }
    }

    companion object {
        // Retry cadence while the client can't be reached at all; unrelated to the
        // user-configurable
        // statusRefreshIntervalMs / eventPollIntervalMs, which only apply once a client exists.
        private const val RECONNECT_RETRY_MS = 5_000L
        private const val MIN_TICK_MS = 1_000L
        private const val WIDGET_COUNTS_INTERVAL_MS = 60_000L
        private const val WORK_TAG = "status_update"

        // No network constraint on purpose: the poll loop already tolerates being offline (it
        // delays and retries each tick). A CONNECTED constraint instead HURT here — a brief drop
        // during a Wi-Fi<->mobile handoff made WorkManager stop the service, and it couldn't be
        // restarted from the background (Android 12+ blocks foreground-service starts), so the
        // notification vanished until the app was reopened.
        val constraints = Constraints.NONE

        /**
         * (Re)start the monitoring service. REPLACE resets only the in-memory recheck baseline;
         * completion alerts use the persisted watermark, so they aren't lost across a restart.
         */
        fun enqueue(context: Context) {
            WorkManager.getInstance(context)
                .enqueueUniqueWork(
                    WORK_TAG,
                    ExistingWorkPolicy.REPLACE,
                    OneTimeWorkRequestBuilder<StatusWorker>()
                        .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                        .setConstraints(constraints)
                        .addTag(WORK_TAG)
                        .build(),
                )
        }

        fun cancel(context: Context) {
            WorkManager.getInstance(context).cancelAllWorkByTag(WORK_TAG)
        }
    }
}
