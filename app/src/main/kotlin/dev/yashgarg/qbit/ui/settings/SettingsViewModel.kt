package dev.yashgarg.qbit.ui.settings

import androidx.datastore.core.DataStore
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.github.michaelbull.result.Result
import com.github.michaelbull.result.andThen
import com.github.michaelbull.result.get
import com.github.michaelbull.result.getError
import com.github.michaelbull.result.map
import com.github.michaelbull.result.onErr
import com.github.michaelbull.result.onOk
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.yashgarg.qbit.data.QbitRepository
import dev.yashgarg.qbit.data.daos.ConfigDao
import dev.yashgarg.qbit.data.manager.AppLockManager
import dev.yashgarg.qbit.data.manager.AppLockSettings
import dev.yashgarg.qbit.data.models.AppPreferences
import dev.yashgarg.qbit.data.models.EventAlertMode
import dev.yashgarg.qbit.data.models.TorrentCardDetail
import dev.yashgarg.qbit.data.models.activeServer
import dev.yashgarg.qbit.ui.server.SpeedLimitChanges
import dev.yashgarg.qbit.ui.server.SpeedLimits
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.retry
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import qbittorrent.models.AltSpeedSchedule

@HiltViewModel
class SettingsViewModel
@Inject
constructor(
    private val prefsStore: DataStore<AppPreferences>,
    private val repository: QbitRepository,
    private val appLockManager: AppLockManager,
    configDao: ConfigDao,
) : ViewModel() {

    /** The server the app is connected to. Null until loaded. */
    val activeServer: StateFlow<ActiveServer?> =
        combine(configDao.getConfigs(), prefsStore.data.map { it.activeServerId }) { configs, id ->
                ActiveServer(configs.activeServer(id)?.serverName)
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(SUBSCRIPTION_TIMEOUT_MS), null)

    /** [name] is null when no server is saved. */
    data class ActiveServer(val name: String?)

    // Options uses a separate instance per server; Speed limits has one per navigation entry.
    private var serverOptionsRequested = false
    private var serverOptionsJob: Job? = null

    /** Reads the server-side values the Server options page shows. */
    fun loadServerOptions(refresh: Boolean = false) {
        if (serverOptionsRequested && !refresh) return
        serverOptionsRequested = true
        serverOptionsJob?.cancel()
        serverOptionsJob = viewModelScope.launch {
            launch { repository.getAutoTmmEnabled().onOk { _autoTmmEnabled.value = it } }
            launch {
                repository.getRssRefreshInterval().onOk { _rssRefreshIntervalMinutes.value = it }
            }
            launch {
                repository.getRssMaxArticlesPerFeed().onOk { _rssMaxArticlesPerFeed.value = it }
            }
            launch {
                repository.getRssProcessingEnabled().onOk { _rssProcessingEnabled.value = it }
            }
            launch {
                repository.getRssAutoDownloadingEnabled().onOk {
                    _rssAutoDownloadingEnabled.value = it
                }
            }
            launch { repository.isQueueingEnabled().onOk { _queueingEnabled.value = it } }
        }
    }

    /**
     * Reads the limits the Speed limits page shows. Its schedule is read as the page collects it
     * (see [altSpeedSchedule]).
     */
    suspend fun loadSpeedLimits(): Unit = speedLimitsLoadMutex.withLock {
        coroutineScope {
            if (_globalLimits.value == null) launch { loadGlobalLimits() }
            if (_altLimits.value == null) launch { loadAltLimits() }
        }
    }

    private suspend fun loadGlobalLimits() {
        _globalLimits.value =
            repository.getGlobalDownloadLimit().andThen { dl ->
                repository.getGlobalUploadLimit().map { ul -> SpeedLimits(dl, ul) }
            }
    }

    private suspend fun loadAltLimits() {
        _altLimits.value = repository.getAltSpeedLimits().map { (dl, ul) -> SpeedLimits(dl, ul) }
    }

    internal fun retrySpeedLimits(alternate: Boolean) {
        viewModelScope.launch {
            speedLimitsLoadMutex.withLock {
                if (alternate) {
                    if (_altLimits.value?.getError() == null) return@withLock
                    _altLimits.value = null
                    loadAltLimits()
                } else {
                    if (_globalLimits.value?.getError() == null) return@withLock
                    _globalLimits.value = null
                    loadGlobalLimits()
                }
            }
        }
    }

    private val _autoTmmEnabled = MutableStateFlow(false)

    /**
     * qBittorrent's own global default Auto Torrent Management setting (server-side, not local).
     */
    val autoTmmEnabled: StateFlow<Boolean> = _autoTmmEnabled.asStateFlow()

    fun setAutoTmmEnabled(enabled: Boolean) {
        viewModelScope.launch {
            repository.setAutoTmmEnabled(enabled).onOk { _autoTmmEnabled.value = enabled }
        }
    }

    private val _rssRefreshIntervalMinutes = MutableStateFlow(30)

    /** How often qBittorrent itself re-fetches RSS feeds, in minutes (server-side, not local). */
    val rssRefreshIntervalMinutes: StateFlow<Int> = _rssRefreshIntervalMinutes.asStateFlow()

    fun setRssRefreshInterval(minutes: Int) {
        viewModelScope.launch {
            repository.setRssRefreshInterval(minutes).onOk {
                _rssRefreshIntervalMinutes.value = minutes
            }
        }
    }

    private val _rssMaxArticlesPerFeed = MutableStateFlow(50)

    /** Maximum number of articles qBittorrent keeps per RSS feed (server-side, not local). */
    val rssMaxArticlesPerFeed: StateFlow<Int> = _rssMaxArticlesPerFeed.asStateFlow()

    fun setRssMaxArticlesPerFeed(count: Int) {
        viewModelScope.launch {
            repository.setRssMaxArticlesPerFeed(count).onOk { _rssMaxArticlesPerFeed.value = count }
        }
    }

    private val _rssProcessingEnabled = MutableStateFlow(false)

    /** Whether qBittorrent fetches RSS feeds at all (server-side, not local). */
    val rssProcessingEnabled: StateFlow<Boolean> = _rssProcessingEnabled.asStateFlow()

    fun setRssProcessingEnabled(enabled: Boolean) {
        viewModelScope.launch {
            repository.setRssProcessingEnabled(enabled).onOk {
                _rssProcessingEnabled.value = enabled
            }
        }
    }

    private val _rssAutoDownloadingEnabled = MutableStateFlow(false)

    /** Whether qBittorrent's RSS rules auto-download matches (server-side, not local). */
    val rssAutoDownloadingEnabled: StateFlow<Boolean> = _rssAutoDownloadingEnabled.asStateFlow()

    fun setRssAutoDownloadingEnabled(enabled: Boolean) {
        viewModelScope.launch {
            repository.setRssAutoDownloadingEnabled(enabled).onOk {
                _rssAutoDownloadingEnabled.value = enabled
            }
        }
    }

    private val _queueingEnabled = MutableStateFlow(false)

    /** Whether the server caps how many torrents are active at once (server-side, not local). */
    val queueingEnabled: StateFlow<Boolean> = _queueingEnabled.asStateFlow()

    fun setQueueingEnabled(enabled: Boolean) {
        viewModelScope.launch {
            repository.setQueueingEnabled(enabled).onOk { _queueingEnabled.value = enabled }
        }
    }

    /** The last mode the server reported, through the sync stream or a direct read. */
    private val reportedSpeedLimitMode = MutableStateFlow(0)

    /** The mode we asked for, shown until the toggle's round trip has settled. */
    private val pendingSpeedLimitMode = MutableStateFlow<Int?>(null)

    private var togglesInFlight = 0

    /**
     * Set when a toggle settles: the next poll may have been sent before it did, so it would carry
     * the old mode.
     */
    private var discardNextPoll = false

    /**
     * 0 = normal speed limits, nonzero = alternate speed limits are active.
     *
     * The schedule flips this on the server with nothing to tell us, so it follows the sync stream
     * rather than only the values we write ourselves. That stream polls the server, so it only runs
     * while something collects this: the Speed limits screen, while it is visible.
     */
    val speedLimitMode: StateFlow<Int> = channelFlow {
        launch { followServerSpeedLimitMode() }
        combine(reportedSpeedLimitMode, pendingSpeedLimitMode) { reported, pending ->
                pending ?: reported
            }
            .collect { send(it) }
    }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(SUBSCRIPTION_TIMEOUT_MS), 0)

    private suspend fun followServerSpeedLimitMode() {
        discardNextPoll = false
        repository
            .observeMainData()
            .map { if (it.serverState.useAltSpeedLimits) 1 else 0 }
            // Retry rather than catch: catching ends the flow, so one blip would stop the switch
            // tracking the server for good. Retrying also re-resolves the client, which is what
            // picks up a server switch.
            .retry {
                delay(SYNC_RETRY_MS)
                true
            }
            .collect { serverMode ->
                // While a toggle is in flight, a poll may predate it and would bounce the switch
                // back; the toggle settles the value itself once it completes.
                when {
                    togglesInFlight > 0 -> Unit
                    discardNextPoll -> discardNextPoll = false
                    else -> reportedSpeedLimitMode.value = serverMode
                }
            }
    }

    fun toggleSpeedLimits() {
        // The server only offers a toggle, so ask for the opposite of what is shown.
        pendingSpeedLimitMode.value = if (speedLimitMode.value == 0) 1 else 0
        togglesInFlight++
        viewModelScope.launch {
            try {
                repository.toggleSpeedLimitsMode()
                // Read the result back rather than trusting the target: the server may have moved
                // on its own since the switch was last updated.
                repository.getSpeedLimitMode().onOk { reportedSpeedLimitMode.value = it }
            } finally {
                if (--togglesInFlight == 0) {
                    pendingSpeedLimitMode.value = null
                    discardNextPoll = true
                }
            }
        }
    }

    private val speedLimitsLoadMutex = Mutex()
    private val _globalLimits = MutableStateFlow<Result<SpeedLimits, Throwable>?>(null)
    internal val globalLimits = _globalLimits.asStateFlow()
    private val _altLimits = MutableStateFlow<Result<SpeedLimits, Throwable>?>(null)
    internal val altLimits = _altLimits.asStateFlow()

    internal fun setGlobalLimits(changes: SpeedLimitChanges) {
        if (_globalLimits.value?.get() == null) return
        viewModelScope.launch {
            changes.download?.let { dl ->
                repository.setGlobalDownloadLimit(dl).onOk {
                    _globalLimits.value = _globalLimits.value?.map { it.copy(download = dl) }
                }
            }
            changes.upload?.let { ul ->
                repository.setGlobalUploadLimit(ul).onOk {
                    _globalLimits.value = _globalLimits.value?.map { it.copy(upload = ul) }
                }
            }
        }
    }

    internal fun setAltLimits(changes: SpeedLimitChanges) {
        if (_altLimits.value?.get() == null) return
        viewModelScope.launch {
            repository.setAltSpeedLimits(changes.download, changes.upload).onOk {
                _altLimits.value =
                    _altLimits.value?.map {
                        SpeedLimits(changes.download ?: it.download, changes.upload ?: it.upload)
                    }
            }
        }
    }

    private val _altSpeedSchedule = MutableStateFlow<AltSpeedSchedule?>(null)

    /** The schedule the server last confirmed, restored when a write fails. */
    private var confirmedAltSpeedSchedule: AltSpeedSchedule? = null

    /** Every write sends the whole schedule, so they go out one at a time, in order. */
    private val altSpeedScheduleWrites = Mutex()

    /**
     * When the server switches to its alternate limits, and on which days. Null until it has been
     * read: every write sends the whole schedule, so editing before then would overwrite the
     * server's with placeholders. The read is retried while the Speed limits screen is visible.
     */
    val altSpeedSchedule: StateFlow<AltSpeedSchedule?> = channelFlow {
        launch { loadAltSpeedSchedule() }
        _altSpeedSchedule.collect { send(it) }
    }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(SUBSCRIPTION_TIMEOUT_MS), null)

    private suspend fun loadAltSpeedSchedule() {
        while (_altSpeedSchedule.value == null) {
            val loaded =
                repository
                    .getAltSpeedSchedule()
                    .onOk {
                        confirmedAltSpeedSchedule = it
                        _altSpeedSchedule.value = it
                    }
                    .isOk
            if (!loaded) delay(SYNC_RETRY_MS)
        }
    }

    /**
     * Shown at once, so an edit made before the previous write returns builds on it rather than on
     * the server's older copy.
     */
    fun setAltSpeedSchedule(schedule: AltSpeedSchedule) {
        _altSpeedSchedule.value = schedule
        viewModelScope.launch {
            altSpeedScheduleWrites.withLock {
                repository
                    .setAltSpeedSchedule(schedule)
                    .onOk { confirmedAltSpeedSchedule = schedule }
                    .onErr {
                        // A newer edit is already queued and will send its own copy.
                        if (_altSpeedSchedule.value == schedule) {
                            _altSpeedSchedule.value = confirmedAltSpeedSchedule
                        }
                    }
            }
        }
    }

    val dynamicColors: StateFlow<Boolean> =
        prefsStore.data
            .map { it.dynamicColors }
            .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    val compactTorrentList: StateFlow<Boolean> =
        prefsStore.data
            .map { it.compactTorrentList }
            .stateIn(viewModelScope, SharingStarted.Eagerly, AppPreferences().compactTorrentList)

    val showServerOverview: StateFlow<Boolean> =
        prefsStore.data
            .map { it.showServerOverview }
            .stateIn(viewModelScope, SharingStarted.Eagerly, AppPreferences().showServerOverview)

    val torrentCardDetails: StateFlow<Set<TorrentCardDetail>> =
        prefsStore.data
            .map { TorrentCardDetail.fromNames(it.torrentCardDetails) }
            .stateIn(
                viewModelScope,
                SharingStarted.Eagerly,
                TorrentCardDetail.fromNames(TorrentCardDetail.DEFAULT_NAMES),
            )

    val themeMode: StateFlow<Int> =
        prefsStore.data.map { it.themeMode }.stateIn(viewModelScope, SharingStarted.Eagerly, 2)

    val statusNotification: StateFlow<Boolean> =
        prefsStore.data
            .map { it.statusNotification }
            .stateIn(viewModelScope, SharingStarted.Eagerly, true)

    val showAltSpeedInStatusNotification: StateFlow<Boolean> =
        prefsStore.data
            .map { it.showAltSpeedInStatusNotification }
            .stateIn(viewModelScope, SharingStarted.Eagerly, true)

    val notifyOnComplete: StateFlow<Boolean> =
        prefsStore.data
            .map { it.notifyOnComplete }
            .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    val notifyOnChecked: StateFlow<Boolean> =
        prefsStore.data
            .map { it.notifyOnChecked }
            .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    val notifyOnAdded: StateFlow<Boolean> =
        prefsStore.data
            .map { it.notifyOnAdded }
            .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    val notifySkipOwnAdds: StateFlow<Boolean> =
        prefsStore.data
            .map { it.notifySkipOwnAdds }
            .stateIn(viewModelScope, SharingStarted.Eagerly, true)

    val notifyIgnoreRssAdds: StateFlow<Boolean> =
        prefsStore.data
            .map { it.notifyIgnoreRssAdds }
            .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    val notifyOnNewRssArticles: StateFlow<Boolean> =
        prefsStore.data
            .map { it.notifyOnNewRssArticles }
            .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    val statusRefreshIntervalMs: StateFlow<Long> =
        prefsStore.data
            .map { it.statusRefreshIntervalMs }
            .stateIn(viewModelScope, SharingStarted.Eagerly, 5_000L)

    val eventPollIntervalMs: StateFlow<Long> =
        prefsStore.data
            .map { it.eventPollIntervalMs }
            .stateIn(viewModelScope, SharingStarted.Eagerly, 5_000L)

    val syncIntervalMs: StateFlow<Long> =
        prefsStore.data
            .map { it.syncIntervalMs }
            .stateIn(viewModelScope, SharingStarted.Eagerly, 5_000L)

    fun setDynamicColors(enabled: Boolean) {
        viewModelScope.launch { prefsStore.updateData { it.copy(dynamicColors = enabled) } }
    }

    fun setCompactTorrentList(enabled: Boolean) {
        viewModelScope.launch { prefsStore.updateData { it.copy(compactTorrentList = enabled) } }
    }

    fun setShowServerOverview(enabled: Boolean) {
        viewModelScope.launch { prefsStore.updateData { it.copy(showServerOverview = enabled) } }
    }

    fun setTorrentCardDetail(detail: TorrentCardDetail, shown: Boolean) {
        viewModelScope.launch {
            prefsStore.updateData {
                it.copy(
                    torrentCardDetails =
                        if (shown) it.torrentCardDetails + detail.name
                        else it.torrentCardDetails - detail.name,
                )
            }
        }
    }

    fun resetTorrentCardDetails() {
        viewModelScope.launch {
            prefsStore.updateData { it.copy(torrentCardDetails = TorrentCardDetail.DEFAULT_NAMES) }
        }
    }

    fun setThemeMode(mode: Int) {
        viewModelScope.launch { prefsStore.updateData { it.copy(themeMode = mode) } }
    }

    /** [tag] is a BCP-47 language tag, or "" to follow the system locale. */
    fun setLanguageTag(tag: String) {
        viewModelScope.launch { prefsStore.updateData { it.copy(languageTag = tag) } }
    }

    fun setStatusNotification(enabled: Boolean) {
        viewModelScope.launch { prefsStore.updateData { it.copy(statusNotification = enabled) } }
    }

    fun setShowAltSpeedInStatusNotification(enabled: Boolean) {
        viewModelScope.launch {
            prefsStore.updateData { it.copy(showAltSpeedInStatusNotification = enabled) }
        }
    }

    fun setNotifyOnComplete(enabled: Boolean) {
        viewModelScope.launch {
            prefsStore.updateData {
                it.copy(
                    notifyOnComplete = enabled,
                    // Enabling: tell the worker to re-baseline so past completions aren't replayed.
                    notifCompleteRebaseline = enabled || it.notifCompleteRebaseline,
                )
            }
        }
    }

    fun setNotifyOnChecked(enabled: Boolean) {
        viewModelScope.launch {
            prefsStore.updateData {
                it.copy(
                    notifyOnChecked = enabled,
                    notifCheckedRebaseline = enabled || it.notifCheckedRebaseline,
                )
            }
        }
    }

    fun setNotifyIgnoreRssAdds(enabled: Boolean) {
        viewModelScope.launch { prefsStore.updateData { it.copy(notifyIgnoreRssAdds = enabled) } }
    }

    fun setNotifySkipOwnAdds(enabled: Boolean) {
        viewModelScope.launch { prefsStore.updateData { it.copy(notifySkipOwnAdds = enabled) } }
    }

    fun setNotifyOnAdded(enabled: Boolean) {
        viewModelScope.launch {
            prefsStore.updateData {
                it.copy(
                    notifyOnAdded = enabled,
                    notifAddedRebaseline = enabled || it.notifAddedRebaseline,
                )
            }
        }
    }

    val eventAlertMode: StateFlow<EventAlertMode> =
        prefsStore.data
            .map { it.eventAlertMode }
            .stateIn(viewModelScope, SharingStarted.Eagerly, EventAlertMode.ALWAYS)

    val quietHoursStartMinutes: StateFlow<Int> =
        prefsStore.data
            .map { it.quietHoursStartMinutes }
            .stateIn(viewModelScope, SharingStarted.Eagerly, 22 * 60)

    val quietHoursEndMinutes: StateFlow<Int> =
        prefsStore.data
            .map { it.quietHoursEndMinutes }
            .stateIn(viewModelScope, SharingStarted.Eagerly, 7 * 60)

    fun setEventAlertMode(mode: EventAlertMode) {
        viewModelScope.launch { prefsStore.updateData { it.copy(eventAlertMode = mode) } }
    }

    /** Both are minutes since midnight. */
    fun setQuietHours(startMinutes: Int, endMinutes: Int) {
        viewModelScope.launch {
            prefsStore.updateData {
                it.copy(quietHoursStartMinutes = startMinutes, quietHoursEndMinutes = endMinutes)
            }
        }
    }

    fun setNotifyOnNewRssArticles(enabled: Boolean) {
        viewModelScope.launch {
            prefsStore.updateData {
                it.copy(
                    notifyOnNewRssArticles = enabled,
                    notifRssRebaseline = enabled || it.notifRssRebaseline,
                )
            }
        }
    }

    fun setStatusRefreshIntervalMs(ms: Long) {
        viewModelScope.launch { prefsStore.updateData { it.copy(statusRefreshIntervalMs = ms) } }
    }

    fun setEventPollIntervalMs(ms: Long) {
        viewModelScope.launch { prefsStore.updateData { it.copy(eventPollIntervalMs = ms) } }
    }

    fun setSyncIntervalMs(ms: Long) {
        viewModelScope.launch { prefsStore.updateData { it.copy(syncIntervalMs = ms) } }
    }

    /** The Privacy & security settings. */
    data class PrivacyPrefs(
        val appLockEnabled: Boolean,
        val appLockTimeoutMs: Long,
        val appLockOnScreenOff: Boolean,
        val hideInRecents: Boolean,
        val blockScreenshots: Boolean,
    ) {
        constructor(
            prefs: AppPreferences,
        ) : this(
            prefs.appLockEnabled,
            AppLockSettings.from(prefs).timeoutMs,
            prefs.appLockOnScreenOff,
            prefs.hideInRecents,
            prefs.blockScreenshots,
        )
    }

    val privacyPrefs: StateFlow<PrivacyPrefs> =
        prefsStore.data
            .map { PrivacyPrefs(it) }
            .stateIn(viewModelScope, SharingStarted.Eagerly, PrivacyPrefs(AppPreferences()))

    fun isAppLockAvailable(): Boolean = appLockManager.isAvailable()

    /** Asks the user to authenticate first, so the lock can't be changed by someone else. */
    fun setAppLockEnabled(title: String, enabled: Boolean) {
        appLockManager.authenticate(
            title,
            onSuccess = {
                viewModelScope.launch {
                    prefsStore.updateData { it.copy(appLockEnabled = enabled) }
                }
            },
        )
    }

    fun setAppLockTimeoutMs(title: String, ms: Long) =
        changeLockSettings(title) { it.copy(appLockTimeoutMs = ms) }

    fun setAppLockOnScreenOff(title: String, enabled: Boolean) =
        changeLockSettings(title) { it.copy(appLockOnScreenOff = enabled) }

    /** Applies [change], asking the user to authenticate first when it weakens the lock. */
    private fun changeLockSettings(title: String, change: (AppPreferences) -> AppPreferences) {
        viewModelScope.launch {
            val current = prefsStore.data.first()
            val weakening =
                AppLockSettings.from(current).weakeningTo(AppLockSettings.from(change(current)))
            val apply = {
                viewModelScope.launch { prefsStore.updateData(change) }
                Unit
            }
            if (weakening == null) apply() else appLockManager.authenticate(title, { apply() })
        }
    }

    fun setHideInRecents(enabled: Boolean) {
        viewModelScope.launch { prefsStore.updateData { it.copy(hideInRecents = enabled) } }
    }

    fun setBlockScreenshots(enabled: Boolean) {
        viewModelScope.launch { prefsStore.updateData { it.copy(blockScreenshots = enabled) } }
    }
}

/** Matches the torrent list's sync retry pacing. */
private const val SYNC_RETRY_MS = 5000L

/** Keeps the poll alive across a configuration change, which re-subscribes within moments. */
private const val SUBSCRIPTION_TIMEOUT_MS = 5000L
