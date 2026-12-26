package dev.yashgarg.qbit.ui.rss

import android.app.Application
import androidx.datastore.core.DataStore
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Ok
import com.github.michaelbull.result.andThen
import com.github.michaelbull.result.coroutines.runSuspendCatching
import com.github.michaelbull.result.onErr
import com.github.michaelbull.result.onOk
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.yashgarg.qbit.common.R as CommonR
import dev.yashgarg.qbit.data.QbitRepository
import dev.yashgarg.qbit.data.RssRepository
import dev.yashgarg.qbit.data.manager.ClientManager
import dev.yashgarg.qbit.data.models.AppPreferences
import dev.yashgarg.qbit.ui.common.StatusViewModel
import dev.yashgarg.qbit.ui.navigation.Routes
import dev.yashgarg.qbit.utils.friendlyMessage
import io.ktor.client.call.body
import io.ktor.client.request.get
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import qbittorrent.models.RssRule
import qbittorrent.models.applyEditsTo

/**
 * Shared across the Feeds/Rules screen, the per-feed articles screen, and the rule editor - each
 * gets its own instance (one per nav back-stack entry) but all load the same items/rules, so
 * [itemPath]/[ruleName] (from this entry's [SavedStateHandle], present only on the latter two
 * screens' routes) just pick out which node/rule this particular screen is showing.
 */
@HiltViewModel
class RssViewModel
@Inject
constructor(
    private val repository: QbitRepository,
    private val rssRepository: RssRepository,
    savedStateHandle: SavedStateHandle,
    application: Application,
    prefsStore: DataStore<AppPreferences>,
) : StatusViewModel(application) {
    private val _uiState = MutableStateFlow(RssState())
    val uiState = _uiState.asStateFlow()

    val categoryColors: StateFlow<Map<String, Int>> =
        prefsStore.data
            .map { it.categoryColors }
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    val itemPath: String? = savedStateHandle.get<String>(Routes.ARG_RSS_ITEM_PATH)
    val ruleName: String? =
        savedStateHandle.get<String>(Routes.ARG_RSS_RULE_NAME)?.takeIf { it.isNotBlank() }
    private var itemsJob: Job? = null
    private var rulesJob: Job? = null

    init {
        refresh()
        viewModelScope.launch {
            rssRepository.getRssRefreshInterval().onOk { minutes ->
                _uiState.update { it.copy(refreshIntervalMinutes = minutes) }
            }
        }
        viewModelScope.launch {
            rssRepository.getRssProcessingEnabled().onOk { enabled ->
                _uiState.update { it.copy(rssProcessingEnabled = enabled) }
            }
        }
        viewModelScope.launch {
            rssRepository.getRssAutoDownloadingEnabled().onOk { enabled ->
                _uiState.update { it.copy(rssAutoDownloadingEnabled = enabled) }
            }
        }
        // Categories/tags for the rule editor's pickers, and already-added torrent hashes for the
        // articles screen's "already added" indicator - same source TorrentDetailsViewModel uses.
        // Wrapped in syncWhileForeground since this ViewModel (like the main list's) outlives
        // normal navigation - without it, this would keep polling the server in the background
        // indefinitely once the RSS screen had been opened even once.
        viewModelScope.launch {
            syncWhileForeground {
                repository
                    .observeMainData()
                    .catch { /* non-fatal, ignore */ }
                    .collectLatest { mainData ->
                        _uiState.update {
                            it.copy(
                                availableCategories = mainData.categories.keys.sorted(),
                                availableTags = mainData.tags.sorted(),
                                existingTorrentHashes =
                                    mainData.torrents.keys.map(String::lowercase).toSet(),
                            )
                        }
                    }
            }
        }
    }

    fun refresh() {
        refreshItems()
        refreshRules()
    }

    fun setRssProcessingEnabled(enabled: Boolean) {
        launchStatus(
            successMessage = getString(CommonR.string.status_rss_processing_updated),
            failureMessage = getString(CommonR.string.status_rss_processing_update_failure),
            onSuccess = { _uiState.update { it.copy(rssProcessingEnabled = enabled) } },
        ) {
            rssRepository.setRssProcessingEnabled(enabled)
        }
    }

    fun setRssAutoDownloadingEnabled(enabled: Boolean) {
        launchStatus(
            successMessage = getString(CommonR.string.status_rss_auto_downloading_updated),
            failureMessage = getString(CommonR.string.status_rss_auto_downloading_update_failure),
            onSuccess = { _uiState.update { it.copy(rssAutoDownloadingEnabled = enabled) } },
        ) {
            rssRepository.setRssAutoDownloadingEnabled(enabled)
        }
    }

    fun toggleSort() {
        _uiState.update { it.copy(sortDescending = !it.sortDescending) }
    }

    fun setRefreshInterval(minutes: Int) {
        launchStatus(
            successMessage = getString(CommonR.string.status_rss_interval_updated),
            failureMessage = getString(CommonR.string.status_rss_interval_update_failure),
            onSuccess = { _uiState.update { it.copy(refreshIntervalMinutes = minutes) } },
        ) {
            rssRepository.setRssRefreshInterval(minutes)
        }
    }

    private fun RssLoad.reloading() =
        if (this == RssLoad.Ready || this == RssLoad.Refreshing) RssLoad.Refreshing
        else RssLoad.Loading

    fun refreshItems() {
        itemsJob?.cancel()
        _uiState.update { it.copy(itemsLoad = it.itemsLoad.reloading()) }
        itemsJob = viewModelScope.launch {
            val result = rssRepository.getRssItems()
            ensureActive()
            result
                .onOk { items ->
                    _uiState.update { it.copy(items = items, itemsLoad = RssLoad.Ready) }
                }
                .onErr {
                    val message =
                        it.friendlyMessage(getString(CommonR.string.status_rss_load_failure))
                    _uiState.update { state -> state.copy(itemsLoad = RssLoad.Failed(message)) }
                }
        }
    }

    fun refreshRules() {
        rulesJob?.cancel()
        _uiState.update { it.copy(rulesLoad = it.rulesLoad.reloading()) }
        rulesJob = viewModelScope.launch {
            val result = rssRepository.getRssRules()
            ensureActive()
            result
                .onOk { rules ->
                    _uiState.update { it.copy(rules = rules, rulesLoad = RssLoad.Ready) }
                }
                .onErr {
                    val message =
                        it.friendlyMessage(getString(CommonR.string.status_rss_rules_load_failure))
                    _uiState.update { state -> state.copy(rulesLoad = RssLoad.Failed(message)) }
                }
        }
    }

    fun addFolder(path: String) {
        launchStatus(
            successMessage = getString(CommonR.string.status_rss_folder_added),
            failureMessage = getString(CommonR.string.status_rss_add_folder_failure),
            onSuccess = { refreshItems() },
        ) {
            rssRepository.addRssFolder(path)
        }
    }

    fun addFeed(url: String, path: String? = null) {
        launchStatus(
            successMessage = getString(CommonR.string.status_rss_feed_added),
            failureMessage = getString(CommonR.string.status_rss_add_feed_failure),
            onSuccess = { refreshItems() },
        ) {
            rssRepository.addRssFeed(url, path)
        }
    }

    fun removeItem(itemPath: String) {
        launchStatus(
            successMessage = getString(CommonR.string.status_rss_item_removed),
            failureMessage = getString(CommonR.string.status_rss_remove_item_failure),
            onSuccess = { refreshItems() },
        ) {
            rssRepository.removeRssItem(itemPath)
        }
    }

    /** No success toast - drag-to-move already shows the item in its new spot. */
    fun moveItem(itemPath: String, destPath: String) {
        viewModelScope.launch {
            rssRepository
                .moveRssItem(itemPath, destPath)
                .onOk { refreshItems() }
                .onErr {
                    emitStatus(
                        it.friendlyMessage(getString(CommonR.string.status_rss_move_item_failure)),
                    )
                }
        }
    }

    /** [articleId] null marks every article in the feed/folder as read. */
    fun markAsRead(itemPath: String, articleId: String? = null) {
        launchStatus(
            successMessage = getString(CommonR.string.status_rss_marked_read),
            failureMessage = getString(CommonR.string.status_rss_mark_read_failure),
            onSuccess = { refreshItems() },
        ) {
            rssRepository.markRssItemAsRead(itemPath, articleId)
        }
    }

    /**
     * Marks every feed as read individually, rather than trusting a single call against the tree
     * root or a folder to recurse - not reliably true of every qBittorrent version, and the mock
     * server used for manual testing doesn't recurse either. Best-effort: a failure on one feed
     * doesn't stop the rest from being marked.
     */
    fun markAllAsRead() {
        launchStatus(
            successMessage = getString(CommonR.string.status_rss_marked_read),
            failureMessage = getString(CommonR.string.status_rss_mark_read_failure),
            onSuccess = { refreshItems() },
        ) {
            var firstError: Throwable? = null
            _uiState.value.items.flattenFeeds().forEach { feed ->
                rssRepository.markRssItemAsRead(feed.path).onErr { firstError = firstError ?: it }
            }
            firstError?.let { Err(it) } ?: Ok(Unit)
        }
    }

    fun refreshItem(itemPath: String) {
        launchStatus(
            successMessage = getString(CommonR.string.status_rss_refreshing_item),
            failureMessage = getString(CommonR.string.status_rss_refresh_item_failure),
            onSuccess = { refreshItems() },
        ) {
            rssRepository.refreshRssItem(itemPath)
        }
    }

    fun toggleRule(name: String, enabled: Boolean) {
        val state = _uiState.value
        if (state.rulesLoad != RssLoad.Ready) return
        val original = state.rules[name] ?: return
        setRule(name, original.copy(enabled = enabled))
    }

    fun saveEditorRule(name: String, draft: RssRule, onSaved: () -> Unit) {
        val state = _uiState.value
        if (!state.canSaveRule(ruleName, name)) return
        setRule(ruleName ?: name.trim(), draft, creating = ruleName == null, onSaved = onSaved)
    }

    /** [onSaved] fires only on success - the rule editor uses it to navigate back. */
    private fun setRule(
        ruleName: String,
        draft: RssRule,
        creating: Boolean = false,
        onSaved: () -> Unit = {},
    ) {
        launchStatus(
            successMessage = getString(CommonR.string.status_rss_rule_saved),
            failureMessage = getString(CommonR.string.status_rss_save_rule_failure),
            onSuccess = {
                refreshRules()
                onSaved()
            },
        ) {
            // History can advance while an editor is open. Re-read before the replacing POST so
            // we only change the fields the user edited (or enabled for the list switch).
            rssRepository.getRssRules().andThen { rules ->
                val latest = rules[ruleName]
                val rule =
                    when {
                        creating && latest == null -> draft
                        !creating && latest != null -> draft.applyEditsTo(latest)
                        else -> null
                    }
                if (rule != null) rssRepository.setRssRule(ruleName, rule)
                else {
                    _uiState.update { it.copy(rules = rules) }
                    Err(IllegalStateException("Rule changed before save"))
                }
            }
        }
    }

    fun renameRule(ruleName: String, newRuleName: String) {
        launchStatus(
            successMessage = getString(CommonR.string.status_rss_rule_renamed),
            failureMessage = getString(CommonR.string.status_rss_rename_rule_failure),
            onSuccess = { refreshRules() },
        ) {
            rssRepository.renameRssRule(ruleName, newRuleName)
        }
    }

    fun removeRule(ruleName: String) {
        launchStatus(
            successMessage = getString(CommonR.string.status_rss_rule_removed),
            failureMessage = getString(CommonR.string.status_rss_remove_rule_failure),
            onSuccess = { refreshRules() },
        ) {
            rssRepository.removeRssRule(ruleName)
        }
    }

    fun loadMatchingArticles(ruleName: String, onResult: (Map<String, List<String>>?) -> Unit) {
        viewModelScope.launch {
            rssRepository.getRssMatchingArticles(ruleName).onOk(onResult).onErr {
                onResult(null)
                emitStatus(it.friendlyMessage())
            }
        }
    }

    /**
     * Fetches an article's `.torrent`-file link ourselves, rather than handing the URL to the
     * qBittorrent server to fetch - so the add screen's Files tab can preview it before adding, and
     * so a tracker's single-use download link is only ever fetched once (the add itself then
     * uploads these same bytes instead of re-requesting the URL). [onResult] gets the bytes, or
     * null on failure (a status toast is already emitted in that case).
     */
    fun fetchTorrentBytes(url: String, onResult: (ByteArray?) -> Unit) {
        viewModelScope.launch {
            runSuspendCatching { ClientManager.httpClient().use { it.get(url).body<ByteArray>() } }
                .onOk(onResult)
                .onErr {
                    emitStatus(
                        it.friendlyMessage(
                            getString(CommonR.string.status_rss_fetch_torrent_failure),
                        ),
                    )
                    onResult(null)
                }
        }
    }
}
