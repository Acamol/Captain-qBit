package dev.yashgarg.qbit.data

import com.github.michaelbull.result.Result
import com.github.michaelbull.result.coroutines.runSuspendCatching
import qbittorrent.QBittorrentClient
import qbittorrent.SEARCH_CATEGORY_ALL
import qbittorrent.SEARCH_PLUGINS_ENABLED
import qbittorrent.deleteSearch
import qbittorrent.enableSearchPlugins
import qbittorrent.getSearchPlugins
import qbittorrent.getSearchResults
import qbittorrent.installSearchPlugins
import qbittorrent.models.SearchPlugin
import qbittorrent.models.SearchResultsPage
import qbittorrent.startSearch
import qbittorrent.stopSearch
import qbittorrent.uninstallSearchPlugins
import qbittorrent.updateSearchPlugins

interface SearchRepository {
    suspend fun getSearchPlugins(): Result<List<SearchPlugin>, Throwable>

    suspend fun startSearch(
        pattern: String,
        plugins: List<String> = listOf(SEARCH_PLUGINS_ENABLED),
        category: String = SEARCH_CATEGORY_ALL,
    ): Result<Int, Throwable>

    suspend fun getSearchResults(
        id: Int,
        limit: Int = 0,
        offset: Int = 0,
    ): Result<SearchResultsPage, Throwable>

    suspend fun stopSearch(id: Int): Result<Unit, Throwable>

    suspend fun deleteSearch(id: Int): Result<Unit, Throwable>

    suspend fun enableSearchPlugins(names: List<String>, enabled: Boolean): Result<Unit, Throwable>

    suspend fun installSearchPlugins(sources: List<String>): Result<Unit, Throwable>

    suspend fun uninstallSearchPlugins(names: List<String>): Result<Unit, Throwable>

    suspend fun updateSearchPlugins(): Result<Unit, Throwable>
}

internal class SearchRepositoryImpl(private val clients: ClientResolver) : SearchRepository {
    private suspend fun client(): QBittorrentClient = clients.requireClient()

    override suspend fun getSearchPlugins(): Result<List<SearchPlugin>, Throwable> =
        runSuspendCatching {
            client().getSearchPlugins()
        }

    override suspend fun startSearch(
        pattern: String,
        plugins: List<String>,
        category: String,
    ): Result<Int, Throwable> = runSuspendCatching {
        client().startSearch(pattern, plugins, category)
    }

    override suspend fun getSearchResults(
        id: Int,
        limit: Int,
        offset: Int,
    ): Result<SearchResultsPage, Throwable> = runSuspendCatching {
        client().getSearchResults(id, limit, offset)
    }

    override suspend fun stopSearch(id: Int): Result<Unit, Throwable> = runSuspendCatching {
        client().stopSearch(id)
    }

    override suspend fun deleteSearch(id: Int): Result<Unit, Throwable> = runSuspendCatching {
        client().deleteSearch(id)
    }

    override suspend fun enableSearchPlugins(
        names: List<String>,
        enabled: Boolean,
    ): Result<Unit, Throwable> = runSuspendCatching { client().enableSearchPlugins(names, enabled) }

    override suspend fun installSearchPlugins(sources: List<String>): Result<Unit, Throwable> =
        runSuspendCatching {
            client().installSearchPlugins(sources)
        }

    override suspend fun uninstallSearchPlugins(names: List<String>): Result<Unit, Throwable> =
        runSuspendCatching {
            client().uninstallSearchPlugins(names)
        }

    override suspend fun updateSearchPlugins(): Result<Unit, Throwable> = runSuspendCatching {
        client().updateSearchPlugins()
    }
}
