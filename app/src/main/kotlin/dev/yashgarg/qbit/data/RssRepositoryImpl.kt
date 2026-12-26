package dev.yashgarg.qbit.data

import com.github.michaelbull.result.Result
import com.github.michaelbull.result.coroutines.runSuspendCatching
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import qbittorrent.*
import qbittorrent.models.RssItem
import qbittorrent.models.RssRule

internal class RssRepositoryImpl(private val clients: ClientResolver) : RssRepository {
    private suspend fun client(): QBittorrentClient = clients.requireClient()

    /** Whether the server fetches RSS feeds at all - distinct from per-rule auto-downloading. */
    override suspend fun getRssProcessingEnabled(): Result<Boolean, Throwable> {
        return runSuspendCatching { client().getRssProcessingEnabled() }
    }

    override suspend fun setRssProcessingEnabled(enabled: Boolean): Result<Unit, Throwable> {
        return runSuspendCatching { client().setRssProcessingEnabled(enabled) }
    }

    /** Whether matching RSS rules auto-download torrents - distinct from fetching the feeds. */
    override suspend fun getRssAutoDownloadingEnabled(): Result<Boolean, Throwable> {
        return runSuspendCatching { client().getRssAutoDownloadingEnabled() }
    }

    override suspend fun setRssAutoDownloadingEnabled(enabled: Boolean): Result<Unit, Throwable> {
        return runSuspendCatching { client().setRssAutoDownloadingEnabled(enabled) }
    }

    override suspend fun getRssItems(): Result<List<RssItem>, Throwable> {
        return runSuspendCatching { client().getRssItems() }
    }

    override suspend fun addRssFolder(path: String): Result<Unit, Throwable> {
        return runSuspendCatching { client().addRssFolder(path) }
    }

    override suspend fun addRssFeed(url: String, path: String?): Result<Unit, Throwable> {
        return runSuspendCatching { client().addRssFeed(url, path) }
    }

    override suspend fun removeRssItem(itemPath: String): Result<Unit, Throwable> {
        return runSuspendCatching { client().removeRssItem(itemPath) }
    }

    override suspend fun moveRssItem(itemPath: String, destPath: String): Result<Unit, Throwable> {
        return runSuspendCatching { client().moveRssItem(itemPath, destPath) }
    }

    override suspend fun markRssItemAsRead(
        itemPath: String,
        articleId: String?,
    ): Result<Unit, Throwable> {
        return runSuspendCatching { client().markRssItemAsRead(itemPath, articleId) }
    }

    override suspend fun refreshRssItem(itemPath: String): Result<Unit, Throwable> {
        return runSuspendCatching { client().refreshRssItem(itemPath) }
    }

    override suspend fun getRssRules(): Result<Map<String, RssRule>, Throwable> {
        return runSuspendCatching { client().getRssRules() }
    }

    override suspend fun setRssRule(ruleName: String, rule: RssRule): Result<Unit, Throwable> {
        return runSuspendCatching { client().setRssRule(ruleName, rule) }
    }

    override suspend fun renameRssRule(
        ruleName: String,
        newRuleName: String,
    ): Result<Unit, Throwable> {
        return runSuspendCatching { client().renameRssRule(ruleName, newRuleName) }
    }

    override suspend fun removeRssRule(ruleName: String): Result<Unit, Throwable> {
        return runSuspendCatching { client().removeRssRule(ruleName) }
    }

    override suspend fun getRssMatchingArticles(
        ruleName: String,
    ): Result<Map<String, List<String>>, Throwable> {
        return runSuspendCatching { client().getRssMatchingArticles(ruleName) }
    }

    /** Minutes between automatic RSS refreshes - a single global setting, not per-feed. */
    override suspend fun getRssRefreshInterval(): Result<Int, Throwable> {
        return runSuspendCatching { client().getRssRefreshIntervalMinutes() }
    }

    override suspend fun setRssRefreshInterval(minutes: Int): Result<Unit, Throwable> {
        return runSuspendCatching {
            client().setPreferences(buildJsonObject { put("rss_refresh_interval", minutes) })
        }
    }

    /** Maximum number of articles qBittorrent keeps per RSS feed - a single global setting. */
    override suspend fun getRssMaxArticlesPerFeed(): Result<Int, Throwable> {
        return runSuspendCatching { client().getRssMaxArticlesPerFeed() }
    }

    override suspend fun setRssMaxArticlesPerFeed(count: Int): Result<Unit, Throwable> {
        return runSuspendCatching {
            client().setPreferences(buildJsonObject { put("rss_max_articles_per_feed", count) })
        }
    }
}
