package dev.yashgarg.qbit.ui.server

import android.app.Application
import androidx.datastore.core.DataStore
import androidx.lifecycle.viewModelScope
import com.github.michaelbull.result.Result
import com.github.michaelbull.result.map
import com.github.michaelbull.result.onOk
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.yashgarg.qbit.common.R as CommonR
import dev.yashgarg.qbit.data.QbitRepository
import dev.yashgarg.qbit.data.daos.ConfigDao
import dev.yashgarg.qbit.data.manager.CertificateProbe
import dev.yashgarg.qbit.data.manager.ClientManager
import dev.yashgarg.qbit.data.manager.PendingTorrentIntent
import dev.yashgarg.qbit.data.models.AppPreferences
import dev.yashgarg.qbit.data.models.ConfigStatus
import dev.yashgarg.qbit.data.models.ServerConfig
import dev.yashgarg.qbit.data.models.ServerViewPrefs
import dev.yashgarg.qbit.data.models.TorrentCardDetail
import dev.yashgarg.qbit.data.models.activeServer
import dev.yashgarg.qbit.ui.common.StatusViewModel
import dev.yashgarg.qbit.utils.friendlyMessage
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import qbittorrent.models.Torrent

@HiltViewModel
class ServerViewModel
@Inject
constructor(
    private val repository: QbitRepository,
    private val prefsStore: DataStore<AppPreferences>,
    private val configDao: ConfigDao,
    private val clientManager: ClientManager,
    private val pendingTorrentIntent: PendingTorrentIntent,
    application: Application,
) : StatusViewModel(application) {

    // Close filters on tab re-entry, but preserve an open sheet across configuration changes.
    var closeFiltersOnEntry = true
    private val _uiState = MutableStateFlow(ServerScreenState())
    val uiState = _uiState.asStateFlow()

    /** A torrent-file/magnet URI handed off by [MainActivity][dev.yashgarg.qbit.MainActivity]. */
    val pendingTorrentUri: StateFlow<String?> = pendingTorrentIntent.uri

    fun consumePendingTorrentUri() = pendingTorrentIntent.consume()

    val addTorrentRequested: StateFlow<Boolean> = pendingTorrentIntent.addRequested

    fun consumeAddTorrentRequest() = pendingTorrentIntent.consumeAddRequest()

    /** All saved servers, for the server switcher. */
    val servers: StateFlow<List<ServerConfig>> =
        configDao.getConfigs().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** The id of the server the app is connected to, or -1 when there is none. */
    val activeServerId: StateFlow<Int> =
        combine(configDao.getConfigs(), prefsStore.data.map { it.activeServerId }) { configs, id ->
                configs.activeServer(id)?.configId ?: -1
            }
            .stateIn(viewModelScope, SharingStarted.Eagerly, -1)

    /** User-picked colors per category (app-local; qBittorrent has no category color). */
    val categoryColors: StateFlow<Map<String, Int>> =
        prefsStore.data
            .map { it.categoryColors }
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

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

    fun setCompactTorrentList(enabled: Boolean) {
        viewModelScope.launch { prefsStore.updateData { it.copy(compactTorrentList = enabled) } }
    }

    /** Categories whose color was picked automatically ("Auto") rather than by the user. */
    val autoCategoryColors: StateFlow<Set<String>> =
        prefsStore.data
            .map { it.autoCategoryColors }
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptySet())

    /** Sets (or clears, when [color] is null) a user-picked app-local color for a category. */
    fun setCategoryColor(category: String, color: Int?) {
        viewModelScope.launch {
            prefsStore.updateData { prefs ->
                prefs.copy(
                    categoryColors =
                        if (color == null) prefs.categoryColors - category
                        else prefs.categoryColors + (category to color),
                    autoCategoryColors = prefs.autoCategoryColors - category,
                )
            }
        }
    }

    /**
     * Gives [category] an app-picked color, as distinct as possible from the other categories'
     * colors. With [another], the next distinct option after the current one ("Pick another"). The
     * pick is stored, so it stays put when other categories change.
     */
    fun setCategoryAutoColor(category: String, another: Boolean = false) {
        viewModelScope.launch {
            prefsStore.updateData { prefs ->
                // Only this server's categories: colors are kept per name across servers, and
                // ones left over from deleted categories shouldn't crowd out good picks.
                val others =
                    _uiState.value.availableCategories
                        .filter { it != category }
                        .mapNotNull { prefs.categoryColors[it] }
                val current = if (another) prefs.categoryColors[category] else null
                prefs.copy(
                    categoryColors =
                        prefs.categoryColors +
                            (category to CategoryColors.autoPick(category, others, current)),
                    autoCategoryColors = prefs.autoCategoryColors + category,
                )
            }
        }
    }

    fun switchServer(id: Int) {
        if (id == activeServerId.value) return
        viewModelScope.launch { clientManager.setActiveServer(id) }
    }

    fun deleteServer(id: Int) {
        viewModelScope.launch {
            if (!clientManager.deleteServer(id)) {
                emitStatus(getString(CommonR.string.status_cannot_delete_last_server))
            }
        }
    }

    /** Fetches the certificate a server presents, for the user to review before trusting it. */
    internal suspend fun probeCertificate(
        target: CertificateTarget,
    ): Result<CertificateReview, Throwable> =
        CertificateProbe.fetchPresentedCertificate(target.host, target.port ?: 443).map {
            CertificateReview(target, it)
        }

    internal suspend fun pinCertificate(review: CertificateReview) {
        withContext(Dispatchers.IO) {
            val active =
                configDao.getConfigs().first().activeServer(prefsStore.data.first().activeServerId)
            review.pinIfCurrent(active, configDao)
        }
    }

    // Eagerly so the DataStore-backed flow starts collecting as soon as the ViewModel is created;
    // the add-torrent dialog reads .value directly (no long-lived collector), and WhileSubscribed
    // would leave it stuck on the default until something subscribed.
    val addTorrentPrefs: StateFlow<AppPreferences> =
        prefsStore.data.stateIn(viewModelScope, SharingStarted.Eagerly, AppPreferences())

    fun saveAddTorrentPrefs(autoTmm: Boolean, paused: Boolean) {
        viewModelScope.launch {
            prefsStore.updateData {
                it.copy(addTorrentAutoTmm = autoTmm, addTorrentPaused = paused)
            }
        }
    }

    fun saveDefaultCategory(category: String?) {
        viewModelScope.launch {
            prefsStore.updateData { it.copy(addTorrentCategory = category.orEmpty()) }
        }
    }

    val sortedTorrents: StateFlow<List<Torrent>?> =
        _uiState
            .map { state ->
                if (state.dataLoading || state.hasError || state.data == null) null
                else
                    state.data.torrents.values
                        .filter(state::includes)
                        .sortedWith(state.sortOption, state.sortDirection)
            }
            .flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    private val _intent = MutableSharedFlow<Unit>()
    val intent = _intent.asSharedFlow()

    private val refreshRequests = MutableStateFlow(0L)
    private var displayedRepository: QbitRepository? = null

    init {
        viewModelScope.launch {
            clientManager.configStatus.collectLatest { status ->
                _uiState.update {
                    it.copy(
                        workspaceRevision = it.workspaceRevision + 1,
                        dataLoading = true,
                        data = null,
                        error = null,
                        hasError = false,
                        availableTags = emptyList(),
                        availableCategories = emptyList(),
                        availableTrackers = emptyList(),
                        trackerCounts = emptyMap(),
                        queueingEnabled = false,
                    )
                }
                if (status == ConfigStatus.EXISTS) {
                    syncWhileForeground { refreshRequests.collectLatest { syncData() } }
                }
            }
        }

        // Reflect the active server's name in the UI.
        viewModelScope.launch {
            combine(
                    configDao.getConfigs(),
                    prefsStore.data.map { it.activeServerId }.distinctUntilChanged(),
                ) { configs, activeId ->
                    configs.activeServer(activeId)
                }
                .collect { active -> _uiState.update { it.copy(serverName = active?.serverName) } }
        }

        // Restoring the view is separate from following client replacement: an interval or
        // credential edit needs a new collector, but must not reset the user's search or filters.
        viewModelScope.launch {
            prefsStore.data
                .distinctUntilChangedBy { it.activeServerId }
                .collect { prefs ->
                    _uiState.update { it.copy(searchQuery = "") }
                    applyViewPrefs(prefs, prefs.activeServerId)
                }
        }
    }

    /**
     * Restore [serverId]'s saved filters + sort into the UI state. Servers without a per-server
     * entry yet start from the defaults.
     */
    private fun applyViewPrefs(prefs: AppPreferences, serverId: Int) {
        val v = prefs.serverViewPrefs[serverId] ?: ServerViewPrefs()
        val option =
            try {
                SortOption.valueOf(v.sortOptionName)
            } catch (e: Exception) {
                SortOption.NAME
            }
        val filter =
            try {
                StateFilter.valueOf(v.filterStateName)
            } catch (e: Exception) {
                StateFilter.ALL
            }
        _uiState.update { state ->
            state.copy(
                sortOption = option,
                sortDirection = if (v.sortDirectionAsc) SortDirection.ASC else SortDirection.DESC,
                selectedFilter = filter,
                selectedCategory = v.filterCategory,
                selectedTracker = v.filterTracker,
                selectedTags = v.filterTags,
                filterUntagged = v.filterUntagged,
            )
        }
    }

    /** Persist the current filters + sort against the active server id. */
    private fun persistViewPrefs() {
        val s = _uiState.value
        viewModelScope.launch {
            prefsStore.updateData { prefs ->
                val entry =
                    ServerViewPrefs(
                        sortOptionName = s.sortOption.name,
                        sortDirectionAsc = s.sortDirection == SortDirection.ASC,
                        filterStateName = s.selectedFilter.name,
                        filterCategory = s.selectedCategory,
                        filterTracker = s.selectedTracker,
                        filterTags = s.selectedTags,
                        filterUntagged = s.filterUntagged,
                    )
                prefs.copy(
                    serverViewPrefs = prefs.serverViewPrefs + (prefs.activeServerId to entry),
                )
            }
        }
    }

    fun refresh() {
        refreshRequests.update { it + 1 }
    }

    private val torrentAdd =
        TorrentAddController(repository, prefsStore, viewModelScope, application, ::emitStatus)

    val confirmingAdd = torrentAdd.confirmingAdd
    val addConfirmed = torrentAdd.addConfirmed
    val fileSelection = torrentAdd.fileSelection
    val hasPendingSelection: Boolean
        get() = torrentAdd.hasPendingSelection

    fun consumeAddConfirmation() = torrentAdd.consumeAddConfirmation()

    fun addTorrentUrl(
        url: String,
        category: String? = null,
        savePath: String? = null,
        paused: Boolean? = null,
        autoTmm: Boolean? = null,
        serverId: Int? = null,
    ) = torrentAdd.addTorrentUrl(url, category, savePath, paused, autoTmm, serverId)

    fun addTorrentFile(
        bytes: ByteArray,
        category: String? = null,
        savePath: String? = null,
        paused: Boolean? = null,
        autoTmm: Boolean? = null,
        serverId: Int? = null,
    ) = torrentAdd.addTorrentFile(bytes, category, savePath, paused, autoTmm, serverId)

    suspend fun addServerCategories(serverId: Int): Result<List<String>, Throwable> =
        torrentAdd.addServerCategories(serverId)

    suspend fun addPathSuggestions(serverId: Int, path: String): Result<List<String>, Throwable> =
        torrentAdd.addPathSuggestions(serverId, path)

    fun prepareTorrentFileSelection(bytes: ByteArray, serverId: Int? = null): Boolean =
        torrentAdd.prepareTorrentFileSelection(bytes, serverId)

    fun prepareMagnetSelection(url: String, serverId: Int? = null): Boolean =
        torrentAdd.prepareMagnetSelection(url, serverId)

    fun confirmAdd(
        deselected: Set<Int>,
        category: String?,
        savePath: String?,
        paused: Boolean,
        autoTmm: Boolean,
    ) = torrentAdd.confirmAdd(deselected, category, savePath, paused, autoTmm)

    fun cancelFileSelection(onDiscarded: () -> Unit = {}) =
        torrentAdd.cancelFileSelection(onDiscarded)

    fun bulkSetCategory(requested: List<String>, category: String) {
        val repository = displayedRepository ?: return
        val hashes = uiState.value.visibleTargets(requested)
        if (hashes.isEmpty()) return
        launchStatus(
            successMessage =
                getQuantityString(
                    CommonR.plurals.status_bulk_category_set,
                    hashes.size,
                    hashes.size,
                ),
            failureMessage = getString(CommonR.string.status_set_category_failure),
        ) {
            repository.setTorrentCategory(hashes, category)
        }
    }

    fun bulkAddTags(requested: List<String>, tags: List<String>) {
        val repository = displayedRepository ?: return
        val hashes = uiState.value.visibleTargets(requested)
        if (hashes.isEmpty() || tags.isEmpty()) return
        launchStatus(
            successMessage =
                getQuantityString(
                    CommonR.plurals.status_bulk_tags_updated,
                    hashes.size,
                    hashes.size,
                ),
            failureMessage = getString(CommonR.string.status_update_tags_failure),
        ) {
            repository.addTorrentTags(hashes, tags)
        }
    }

    fun bulkRemoveTags(requested: List<String>, tags: List<String>) {
        val repository = displayedRepository ?: return
        val hashes = uiState.value.visibleTargets(requested)
        if (hashes.isEmpty() || tags.isEmpty()) return
        launchStatus(
            successMessage =
                getQuantityString(
                    CommonR.plurals.status_bulk_tags_updated,
                    hashes.size,
                    hashes.size,
                ),
            failureMessage = getString(CommonR.string.status_update_tags_failure),
        ) {
            repository.removeTorrentTags(hashes, tags)
        }
    }

    fun createTag(name: String) {
        launchStatus(
            successMessage = getString(CommonR.string.status_tag_created, name),
            failureMessage = getString(CommonR.string.status_create_tag_failure),
        ) {
            repository.createTags(listOf(name))
        }
    }

    fun deleteTags(tags: List<String>) {
        launchStatus(
            successMessage =
                getQuantityString(CommonR.plurals.status_tags_deleted, tags.size, tags.size),
            failureMessage = getString(CommonR.string.status_delete_tags_failure),
            onSuccess = {
                _uiState.update { it.copy(selectedTags = it.selectedTags - tags.toSet()) }
                persistViewPrefs()
            },
        ) {
            repository.deleteTags(tags)
        }
    }

    /**
     * Creates [name] (with an optional [savePath]) on the server and, once that succeeds, stores
     * its app-local [color].
     */
    fun createCategory(
        name: String,
        savePath: String = "",
        color: Int? = null,
        auto: Boolean = false,
    ) {
        launchStatus(
            successMessage = getString(CommonR.string.status_category_created, name),
            failureMessage = getString(CommonR.string.status_create_category_failure),
            onSuccess = {
                // No color leaves any existing entry alone: colors are kept per name across
                // servers, so another server's category of the same name may own it.
                if (color != null) {
                    prefsStore.updateData { prefs ->
                        prefs.copy(
                            categoryColors = prefs.categoryColors + (name to color),
                            autoCategoryColors =
                                if (auto) prefs.autoCategoryColors + name
                                else prefs.autoCategoryColors - name,
                        )
                    }
                }
            },
        ) {
            repository.createCategory(name, savePath)
        }
    }

    fun deleteCategories(names: List<String>) {
        launchStatus(
            successMessage =
                getQuantityString(
                    CommonR.plurals.status_categories_deleted,
                    names.size,
                    names.size,
                ),
            failureMessage = getString(CommonR.string.status_delete_categories_failure),
        ) {
            repository.deleteCategories(names)
        }
    }

    fun editCategorySavePath(name: String, savePath: String) {
        launchStatus(
            successMessage = getString(CommonR.string.status_category_edited, name),
            failureMessage = getString(CommonR.string.status_edit_category_failure),
        ) {
            repository.editCategory(name, savePath)
        }
    }

    fun removeTorrents(requested: List<String>, deleteFiles: Boolean = false) {
        val repository = displayedRepository ?: return
        val hashes = uiState.value.visibleTargets(requested)
        if (hashes.isEmpty()) return
        launchStatus(
            successMessage =
                getQuantityString(
                    CommonR.plurals.status_torrents_removed,
                    hashes.size,
                    hashes.size,
                ),
            failureMessage = getString(CommonR.string.status_remove_torrents_failure),
        ) {
            repository.removeTorrents(hashes, deleteFiles)
        }
    }

    fun toggleTorrentsState(pause: Boolean, requested: List<String>) {
        val repository = displayedRepository ?: return
        val hashes = uiState.value.visibleTargets(requested)
        if (hashes.isEmpty()) return
        launchStatus(
            successMessage =
                if (pause)
                    getQuantityString(
                        CommonR.plurals.status_torrents_paused,
                        hashes.size,
                        hashes.size,
                    )
                else
                    getQuantityString(
                        CommonR.plurals.status_torrents_resumed,
                        hashes.size,
                        hashes.size,
                    ),
            failureMessage =
                if (pause)
                    getQuantityString(
                        CommonR.plurals.status_pause_torrents_failure,
                        hashes.size,
                        hashes.size,
                    )
                else
                    getQuantityString(
                        CommonR.plurals.status_resume_torrents_failure,
                        hashes.size,
                        hashes.size,
                    ),
        ) {
            repository.toggleTorrentsState(hashes, pause)
        }
    }

    fun setSort(option: SortOption, direction: SortDirection) {
        _uiState.update { it.copy(sortOption = option, sortDirection = direction) }
        persistViewPrefs()
    }

    fun setSearchQuery(query: String) {
        _uiState.update { state -> state.copy(searchQuery = query) }
    }

    fun setCategory(category: String?) {
        _uiState.update { state -> state.copy(selectedCategory = category) }
        persistViewPrefs()
    }

    fun setFilter(filter: StateFilter) {
        _uiState.update { state -> state.copy(selectedFilter = filter) }
        persistViewPrefs()
    }

    fun setTracker(tracker: String?) {
        _uiState.update { state -> state.copy(selectedTracker = tracker) }
        persistViewPrefs()
    }

    fun toggleTag(tag: String) {
        _uiState.update { state ->
            val tags = state.selectedTags.toMutableSet()
            if (tags.contains(tag)) tags.remove(tag) else tags.add(tag)
            state.copy(selectedTags = tags, filterUntagged = false)
        }
        persistViewPrefs()
    }

    fun setFilterUntagged(untagged: Boolean) {
        _uiState.update { it.copy(filterUntagged = untagged, selectedTags = emptySet()) }
        persistViewPrefs()
    }

    fun clearFilters() {
        _uiState.update { state ->
            state.copy(
                selectedCategory = null,
                selectedFilter = StateFilter.ALL,
                selectedTracker = null,
                selectedTags = emptySet(),
                filterUntagged = false,
            )
        }
        persistViewPrefs()
    }

    private suspend fun getQueueingState(repository: QbitRepository) {
        repository.isQueueingEnabled().onOk { enabled ->
            // Don't leave the list stuck on the Queued filter if the server has queueing off
            // (e.g. a filter persisted from a prior session, or queueing toggled off
            // elsewhere).
            val clearFilter = !enabled && _uiState.value.selectedFilter == StateFilter.QUEUED
            _uiState.update {
                it.copy(
                    queueingEnabled = enabled,
                    selectedFilter = if (clearFilter) StateFilter.ALL else it.selectedFilter,
                )
            }
            if (clearFilter) persistViewPrefs()
        }
    }

    private suspend fun syncData() {
        val session = repository.forCurrentClient()
        if (session == null) {
            _uiState.update { it.copy(dataLoading = false, hasError = true) }
            return
        }
        try {
            syncData(session)
        } finally {
            displayedRepository = null
        }
    }

    private suspend fun syncData(repository: QbitRepository) {
        coroutineScope {
            launch { getQueueingState(repository) }
            // Data: keep the last-known list on screen; retry quietly on error. The offline state
            // is
            // driven by the durable error signal below, not by this flow throwing.
            launch {
                repository
                    .observeMainData()
                    .retry {
                        delay(SYNC_RETRY_MS)
                        true
                    }
                    .collectLatest { mainData ->
                        val categories = mainData.categories.keys.sorted()
                        val trackerCounts =
                            withContext(Dispatchers.Default) {
                                trackerFilterCounts(mainData.torrents.values.map { it.tracker })
                            }
                        val tags =
                            (mainData.tags + mainData.torrents.values.flatMap { it.tags })
                                .filter { it.isNotBlank() }
                                .distinct()
                                .sorted()
                        displayedRepository = repository
                        _uiState.update { state ->
                            state.copy(
                                dataLoading = false,
                                data = mainData,
                                hasError = false,
                                error = null,
                                availableCategories = categories,
                                availableTrackers = trackerCounts.keys.toList(),
                                trackerCounts = trackerCounts,
                                availableTags = tags,
                            )
                        }
                        _intent.emit(Unit)
                    }
            }
            // Health: a reliable offline signal. If we already have data, keep showing it and just
            // toast on the transition; only show the full error screen when nothing has loaded yet.
            launch {
                var lastError: Throwable? = null
                repository.observeMainDataError().collect { error ->
                    _uiState.update { state ->
                        when {
                            error == null -> state.copy(hasError = false, error = null)
                            state.data == null ->
                                state.copy(hasError = true, error = error, dataLoading = false)
                            else -> state
                        }
                    }
                    if (error != null && lastError == null && _uiState.value.data != null) {
                        emitStatus(
                            error.friendlyMessage(
                                getString(CommonR.string.status_sync_data_failure),
                            ),
                        )
                    }
                    lastError = error
                }
            }
        }
    }
}

private const val SYNC_RETRY_MS = 5000L
