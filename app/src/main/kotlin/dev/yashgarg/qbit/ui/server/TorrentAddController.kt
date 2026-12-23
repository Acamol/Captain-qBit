package dev.yashgarg.qbit.ui.server

import android.app.Application
import androidx.datastore.core.DataStore
import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Ok
import com.github.michaelbull.result.Result
import com.github.michaelbull.result.andThen
import com.github.michaelbull.result.coroutines.runSuspendCatching
import com.github.michaelbull.result.get
import com.github.michaelbull.result.map
import com.github.michaelbull.result.onErr
import com.github.michaelbull.result.onOk
import dev.yashgarg.qbit.common.R as CommonR
import dev.yashgarg.qbit.data.MetadataStopUnsupported
import dev.yashgarg.qbit.data.QbitRepository
import dev.yashgarg.qbit.data.models.AppPreferences
import dev.yashgarg.qbit.data.models.ContentTreeItem
import dev.yashgarg.qbit.data.models.OwnAdds
import dev.yashgarg.qbit.data.models.OwnAdds.registered
import dev.yashgarg.qbit.utils.LocalizedContext
import dev.yashgarg.qbit.utils.TorrentDownloader
import dev.yashgarg.qbit.utils.TorrentFileParser
import dev.yashgarg.qbit.utils.TransformUtil
import dev.yashgarg.qbit.utils.friendlyMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import qbittorrent.QBittorrentClient
import qbittorrent.models.TorrentFile

internal class TorrentAddController(
    private val repository: QbitRepository,
    private val prefsStore: DataStore<AppPreferences>,
    private val scope: CoroutineScope,
    private val application: Application,
    private val emitStatus: suspend (String) -> Unit,
) {
    private fun getString(id: Int, vararg args: Any): String =
        LocalizedContext.of(application).getString(id, *args)

    private fun Throwable.friendlyMessage(fallback: String): String =
        friendlyMessage({ getString(it) }, fallback)

    fun addTorrentUrl(
        url: String,
        category: String? = null,
        savePath: String? = null,
        paused: Boolean? = null,
        autoTmm: Boolean? = null,
        serverId: Int? = null,
    ) {
        launchAddStatus(
            successMessage = getString(CommonR.string.status_add_torrent_url_success),
            failureMessage = getString(CommonR.string.status_add_torrent_url_failure),
        ) {
            withAddRepository(serverId) { target ->
                val magnetHash = TorrentFileParser.magnetHash(url)
                if (magnetHash != null) {
                    target
                        .getTorrentTags(magnetHash)
                        .onErr {
                            return@withAddRepository Err(it)
                        }
                        .onOk {
                            if (it != null) return@withAddRepository Err(TorrentAlreadyPresent())
                        }
                }
                if (magnetHash == null && skipOwnAddsActive()) {
                    // A plain .torrent link has no hash to read off the URL, so fetch it here to
                    // learn
                    // the hash, then upload those bytes (a single fetch, so single-use links
                    // survive).
                    // If the phone can't fetch or parse it, fall through to a normal server-side
                    // add;
                    // that add simply isn't suppressed.
                    val bytes = withContext(Dispatchers.IO) { TorrentDownloader.fetch(url) }
                    val parsed = bytes?.let(TorrentFileParser::parse)
                    if (bytes != null && parsed != null) {
                        val ownKey = rememberOwnAdd(parsed.hash, serverId)
                        return@withAddRepository target
                            .addTorrentFile(bytes, category, savePath, paused, autoTmm)
                            .onErr { forgetOwnAdd(ownKey) }
                    }
                }
                val ownKey = rememberOwnAdd(magnetHash, serverId)
                target.addTorrentUrl(url, category, savePath, paused, autoTmm).onErr {
                    forgetOwnAdd(ownKey)
                }
            }
        }
    }

    private suspend fun <T> withAddRepository(
        serverId: Int?,
        action: suspend (QbitRepository) -> Result<T, Throwable>,
    ): Result<T, Throwable> = runSuspendCatching {
        if (serverId == null) action(repository)
        else {
            val (target, client) = repository.forServer(serverId)
            try {
                action(target)
            } finally {
                client.close()
            }
        }
    }
        .andThen { it }

    private fun launchAddStatus(
        successMessage: String,
        failureMessage: String,
        action: suspend () -> Result<Unit, Throwable>,
    ) {
        scope.launch {
            action()
                .onOk { emitStatus(successMessage) }
                .onErr {
                    emitStatus(
                        if (it is TorrentAlreadyPresent)
                            getString(CommonR.string.error_torrent_already_exists)
                        else it.friendlyMessage(failureMessage),
                    )
                }
        }
    }

    suspend fun addServerCategories(serverId: Int): Result<List<String>, Throwable> =
        withAddRepository(serverId) { it.getCategories() }

    suspend fun addPathSuggestions(serverId: Int, path: String): Result<List<String>, Throwable> =
        withAddRepository(serverId) { target -> findPathSuggestions(target, path) }

    /**
     * Records a torrent this app is about to add so the "torrent added" alert skips it. Done before
     * the add request, since the background worker could otherwise poll in between. A no-op unless
     * that alert is on, so nothing accumulates for users who don't use it.
     */
    private suspend fun rememberOwnAdd(hash: String?, serverId: Int? = null): String? {
        if (hash == null) return null
        var recorded: String? = null
        val now = System.currentTimeMillis()
        prefsStore.updateData {
            if (!it.notifyOnAdded || !it.notifySkipOwnAdds) return@updateData it
            val key = OwnAdds.key(serverId ?: it.activeServerId, hash)
            recorded = key
            it.copy(notifOwnAdds = it.notifOwnAdds.registered(key, now))
        }
        return recorded
    }

    private suspend fun skipOwnAddsActive(): Boolean =
        prefsStore.data.first().let { it.notifyOnAdded && it.notifySkipOwnAdds }

    /** Undoes [rememberOwnAdd] when the add request failed, so it can't suppress a later alert. */
    private suspend fun forgetOwnAdd(key: String?) {
        if (key == null) return
        prefsStore.updateData { it.copy(notifOwnAdds = it.notifOwnAdds - key) }
    }

    fun addTorrentFile(
        bytes: ByteArray,
        category: String? = null,
        savePath: String? = null,
        paused: Boolean? = null,
        autoTmm: Boolean? = null,
        serverId: Int? = null,
    ) {
        launchAddStatus(
            successMessage = getString(CommonR.string.status_add_torrent_file_success),
            failureMessage = getString(CommonR.string.status_add_torrent_file_failure),
        ) {
            withAddRepository(serverId) { target ->
                val hash = TorrentFileParser.parse(bytes)?.hash
                if (hash != null) {
                    target
                        .getTorrentTags(hash)
                        .onErr {
                            return@withAddRepository Err(it)
                        }
                        .onOk {
                            if (it != null) return@withAddRepository Err(TorrentAlreadyPresent())
                        }
                }
                val ownKey = rememberOwnAdd(hash, serverId)
                target.addTorrentFile(bytes, category, savePath, paused, autoTmm).onErr {
                    forgetOwnAdd(ownKey)
                }
            }
        }
    }

    // ---- Add-time file selection -------------------------------------------------------------
    // The add API can't take file selections up front. The add screen's Files tab "prepares" a
    // source (parsing a .torrent locally, or adding a magnet and polling for metadata),
    // and confirmAdd() then applies options + "do not download" priorities and starts the
    // torrent unless the user chose paused.

    private var pendingSource: PendingSource? = null
    private var metadataJob: Job? = null
    // A confirm/cancel must wait for the in-flight add, not cancel it or assume it succeeded.
    private val torrentAddMutex = Mutex()
    private val _confirmingAdd = MutableStateFlow(false)
    val confirmingAdd = _confirmingAdd.asStateFlow()
    private val _addConfirmed = MutableStateFlow(false)
    val addConfirmed = _addConfirmed.asStateFlow()

    fun consumeAddConfirmation() {
        _addConfirmed.value = false
    }

    private val _fileSelection = MutableStateFlow<FileSelectionUiState?>(null)
    /** Non-null while a prepared source's tree (or its loading state) should be showing. */
    val fileSelection = _fileSelection.asStateFlow()

    /** True when confirmAdd() will consume a prepared source instead of doing a plain add. */
    val hasPendingSelection: Boolean
        get() = pendingSource != null

    /**
     * Parses a `.torrent` locally and exposes its tree — nothing is sent to the server until
     * [confirmAdd]. Returns false when the file can't be parsed (v2-only or invalid).
     */
    fun prepareTorrentFileSelection(bytes: ByteArray, serverId: Int? = null): Boolean {
        if (_confirmingAdd.value) return false
        val parsed = TorrentFileParser.parse(bytes) ?: return false
        if (pendingSource != null) return false
        val synthetic =
            parsed.files.mapIndexed { i, file ->
                TorrentFile(
                    index = i,
                    name = file.path,
                    size = file.size,
                    progress = 0f,
                    priority = 1,
                    pieceRange = emptyList(),
                    availability = 0f,
                )
            }
        pendingSource = PendingSource.TorrentBytes(bytes, parsed, serverId)
        _fileSelection.value =
            FileSelectionUiState(parsed.name, TransformUtil.transformFilesToTree(synthetic, 0))
        return true
    }

    /**
     * Asks the server to stop at metadata before showing the magnet's file list. Safe to call
     * repeatedly with the same URL. Returns false for links without a v1 infohash.
     */
    fun prepareMagnetSelection(url: String, serverId: Int? = null): Boolean {
        if (_confirmingAdd.value) return false
        val hash = TorrentFileParser.magnetHash(url) ?: return false
        val source =
            when (val previous = pendingSource) {
                null -> PendingSource.Magnet(url, hash, serverId)
                is PendingSource.Magnet -> {
                    if (previous.url != url || previous.serverId != serverId) return false
                    if (_fileSelection.value?.error == null) return true
                    previous
                }
                else -> return false
            }
        pendingSource = source
        _fileSelection.value = FileSelectionUiState(magnetDisplayName(url), null)

        metadataJob = scope.launch {
            val added = torrentAddMutex.withLock {
                if (pendingSource !== source) return@launch
                addPendingTorrent(source, AddTorrentOptions(), paused = false)
            }
            val session = added.get()
            if (session == null) {
                added.onErr {
                    showMetadataError(source, addFailure(it, source))
                    // No POST was made; ordinary Add remains available on older servers.
                    if (it is MetadataStopUnsupported && pendingSource === source) {
                        source.ownedClient?.close()
                        source.ownedClient = null
                        pendingSource = null
                    }
                }
                return@launch
            }
            val files = awaitTorrentFiles(session, METADATA_MAX_ATTEMPTS, METADATA_POLL_MS)
            if (pendingSource !== source || _confirmingAdd.value) return@launch
            if (files == null) {
                showMetadataError(source, getString(CommonR.string.preview_metadata_pending))
            } else {
                _fileSelection.update {
                    it?.copy(tree = TransformUtil.transformFilesToTree(files, 0))
                }
            }
        }
        return true
    }

    /**
     * Commits a prepared source with the add screen's options. [deselected] holds the file indices
     * NOT to download.
     */
    fun confirmAdd(
        deselected: Set<Int>,
        category: String?,
        savePath: String?,
        paused: Boolean,
        autoTmm: Boolean,
    ) {
        val source = pendingSource ?: return
        if (_confirmingAdd.value) return
        if (source is PendingSource.Magnet && _fileSelection.value?.tree == null) {
            prepareMagnetSelection(source.url, source.serverId)
            return
        }
        _confirmingAdd.value = true
        _fileSelection.update { it?.copy(confirmationError = null) }

        scope.launch {
            try {
                val options = AddTorrentOptions(category, savePath, autoTmm)
                val result = torrentAddMutex.withLock {
                    metadataJob?.cancel()
                    metadataJob = null
                    finishPendingAdd(source, deselected, options, paused)
                }
                result
                    .onOk {
                        clearFileSelection()
                        _addConfirmed.value = true
                        emitStatus(it)
                    }
                    .onErr {
                        _fileSelection.update { selection ->
                            selection?.copy(confirmationError = addFailure(it, source))
                        }
                    }
            } finally {
                _confirmingAdd.value = false
            }
        }
    }

    private suspend fun addPendingTorrent(
        source: PendingSource,
        options: AddTorrentOptions,
        paused: Boolean,
    ): Result<TorrentAddSession, Throwable> {
        val session =
            source.session
                ?: run {
                    val bound =
                        if (source.serverId == null) {
                            repository.forCurrentClient()
                                ?: return Err(IllegalStateException("No active qBittorrent client"))
                        } else {
                            val target =
                                runSuspendCatching { repository.forServer(source.serverId) }
                                    .onErr {
                                        return Err(it)
                                    }
                                    .get()
                                    ?: return Err(
                                        IllegalStateException(
                                            "Cannot create selected server client",
                                        ),
                                    )
                            source.ownedClient = target.second
                            target.first
                        }
                    TorrentAddSession(bound, source.hash).also { source.session = it }
                }
        return session
            .add { tag ->
                val ownKey = rememberOwnAdd(source.hash, source.serverId)
                val result =
                    when (source) {
                        is PendingSource.Magnet -> {
                            session.repository.addTorrentUrl(
                                source.url,
                                options.category,
                                options.savePath,
                                paused,
                                options.autoTmm,
                                tag,
                                stopAfterMetadata = !paused,
                            )
                        }
                        is PendingSource.TorrentBytes ->
                            session.repository.addTorrentFile(
                                source.bytes,
                                options.category,
                                options.savePath,
                                paused,
                                options.autoTmm,
                                tag,
                            )
                    }
                result.onOk { source.ownAddKey = ownKey }.onErr { forgetOwnAdd(ownKey) }
            }
            .map { session }
    }

    private suspend fun finishPendingAdd(
        source: PendingSource,
        deselected: Set<Int>,
        options: AddTorrentOptions,
        paused: Boolean,
    ): Result<String, Throwable> {
        // The POST may have succeeded even if the first ownership lookup failed.
        val hadSession = source.session != null
        return addPendingTorrent(source, options, paused = true).andThen { session ->
            session.stop().onErr {
                return Err(it)
            }
            if (hadSession) {
                applyAddOptions(session, options).onErr {
                    return Err(it)
                }
            }
            val ids =
                if (deselected.isEmpty()) emptyList()
                else
                    when (source) {
                        is PendingSource.Magnet -> deselected.toList()
                        is PendingSource.TorrentBytes -> {
                            val files =
                                awaitTorrentFiles(session, FILE_POLL_ATTEMPTS, FILE_POLL_MS)
                                    ?: return Err(FileSelectionNotApplied())
                            mapDeselectedToServer(source.parsed, deselected, files).takeIf {
                                it.distinct().size == deselected.size
                            } ?: return Err(FileSelectionNotApplied())
                        }
                    }
            session.applySelectionAndStart(ids, paused).onErr {
                return Err(it)
            }
            session.releaseMarker().onErr {
                return Ok(
                    getString(
                        CommonR.string.status_torrent_added_tag_cleanup_failed,
                        session.marker,
                    ),
                )
            }
            Ok(getString(CommonR.string.status_add_torrent_file_success))
        }
    }

    private suspend fun applyAddOptions(
        session: TorrentAddSession,
        options: AddTorrentOptions,
    ): Result<Unit, Throwable> {
        val client = session.repository
        val hash = session.hash
        if (options.autoTmm == false) {
            client.setAutoTorrentManagement(hash, false).onErr {
                return Err(it)
            }
        }
        options.category?.let {
            client.setTorrentCategory(listOf(hash), it).onErr { error ->
                return Err(error)
            }
        }
        if (options.autoTmm == true) return client.setAutoTorrentManagement(hash, true)
        options.savePath?.let {
            return client.setTorrentLocation(hash, it)
        }
        return Ok(Unit)
    }

    /** Cleans up a preview only if the session proved it created the torrent. */
    fun cancelFileSelection(onDiscarded: () -> Unit = {}) {
        if (_confirmingAdd.value) return
        val source = pendingSource
        if (source == null) {
            clearFileSelection()
            onDiscarded()
            return
        }
        val job = metadataJob
        metadataJob = null
        _confirmingAdd.value = true
        scope.launch {
            val result =
                try {
                    torrentAddMutex.withLock {
                        job?.cancel()
                        source.session?.discard { forgetOwnAdd(source.ownAddKey) } ?: Ok(Unit)
                    }
                } finally {
                    _confirmingAdd.value = false
                }
            result
                .onOk {
                    clearFileSelection()
                    onDiscarded()
                }
                .onErr { error ->
                    _fileSelection.update {
                        it?.copy(
                            confirmationError =
                                getString(
                                    CommonR.string.preview_cleanup_failed,
                                    addFailure(error, source),
                                ),
                        )
                    }
                }
        }
    }

    private fun clearFileSelection() {
        pendingSource?.ownedClient?.close()
        pendingSource = null
        _fileSelection.value = null
    }

    private fun showMetadataError(source: PendingSource, message: String) {
        if (pendingSource === source) _fileSelection.update { it?.copy(error = message) }
    }

    private fun addFailure(error: Throwable, source: PendingSource): String =
        when (error) {
            is MetadataStopUnsupported -> getString(CommonR.string.preview_metadata_unsupported)
            is TorrentAlreadyPresent -> getString(CommonR.string.error_torrent_already_exists)
            is FileSelectionNotApplied -> getString(CommonR.string.status_file_selection_failed)
            else ->
                error.friendlyMessage(
                    getString(
                        if (source is PendingSource.Magnet)
                            CommonR.string.status_add_torrent_url_failure
                        else CommonR.string.status_add_torrent_file_failure,
                    ),
                )
        }

    private suspend fun awaitTorrentFiles(
        session: TorrentAddSession,
        attempts: Int,
        interval: Long,
    ): List<TorrentFile>? {
        repeat(attempts) {
            val files = session.repository.getTorrentFiles(session.hash).get()
            if (!files.isNullOrEmpty()) return files
            delay(interval)
        }
        return null
    }

    // Prefer exact names, but allow a server content layout to add or remove a root folder.
    private fun mapDeselectedToServer(
        parsed: TorrentFileParser.ParsedTorrent,
        deselected: Set<Int>,
        server: List<TorrentFile>,
    ): List<Int> = deselected.mapNotNull { i ->
        val path = parsed.files.getOrNull(i)?.path ?: return@mapNotNull null
        val withoutRoot = path.removePrefix("${parsed.name}/")
        val file =
            server.singleOrNull { it.name == path }
                ?: server.singleOrNull { it.name == withoutRoot || it.name.endsWith("/$path") }
        file?.index
    }

    private fun magnetDisplayName(url: String): String {
        val encoded = Regex("[?&]dn=([^&]+)").find(url)?.groupValues?.get(1) ?: return ""
        return try {
            java.net.URLDecoder.decode(encoded.replace("+", "%20"), "UTF-8")
        } catch (e: Exception) {
            ""
        }
    }
}

/** Tree + name shown by the add-time file selection dialog; [tree] is null while metadata loads. */
data class FileSelectionUiState(
    val torrentName: String,
    val tree: List<ContentTreeItem>?,
    val error: String? = null,
    val confirmationError: String? = null,
)

private sealed class PendingSource(val hash: String, val serverId: Int?) {
    var ownAddKey: String? = null
    var session: TorrentAddSession? = null
    var ownedClient: QBittorrentClient? = null

    class TorrentBytes(
        val bytes: ByteArray,
        val parsed: TorrentFileParser.ParsedTorrent,
        serverId: Int?,
    ) : PendingSource(parsed.hash, serverId)

    class Magnet(val url: String, hash: String, serverId: Int?) : PendingSource(hash, serverId)
}

private data class AddTorrentOptions(
    val category: String? = null,
    val savePath: String? = null,
    val autoTmm: Boolean? = null,
)

private const val METADATA_POLL_MS = 1500L
private const val METADATA_MAX_ATTEMPTS = 80
private const val FILE_POLL_ATTEMPTS = 20
private const val FILE_POLL_MS = 500L
