package dev.yashgarg.qbit.data

import com.github.michaelbull.result.Result
import qbittorrent.models.RssItem
import qbittorrent.models.RssRule

interface RssRepository {
    suspend fun getRssProcessingEnabled(): Result<Boolean, Throwable>

    suspend fun setRssProcessingEnabled(enabled: Boolean): Result<Unit, Throwable>

    suspend fun getRssAutoDownloadingEnabled(): Result<Boolean, Throwable>

    suspend fun setRssAutoDownloadingEnabled(enabled: Boolean): Result<Unit, Throwable>

    suspend fun getRssItems(): Result<List<RssItem>, Throwable>

    suspend fun addRssFolder(path: String): Result<Unit, Throwable>

    suspend fun addRssFeed(url: String, path: String? = null): Result<Unit, Throwable>

    suspend fun removeRssItem(itemPath: String): Result<Unit, Throwable>

    suspend fun moveRssItem(itemPath: String, destPath: String): Result<Unit, Throwable>

    suspend fun markRssItemAsRead(
        itemPath: String,
        articleId: String? = null,
    ): Result<Unit, Throwable>

    suspend fun refreshRssItem(itemPath: String): Result<Unit, Throwable>

    suspend fun getRssRules(): Result<Map<String, RssRule>, Throwable>

    suspend fun setRssRule(ruleName: String, rule: RssRule): Result<Unit, Throwable>

    suspend fun renameRssRule(ruleName: String, newRuleName: String): Result<Unit, Throwable>

    suspend fun removeRssRule(ruleName: String): Result<Unit, Throwable>

    suspend fun getRssMatchingArticles(
        ruleName: String,
    ): Result<Map<String, List<String>>, Throwable>

    suspend fun getRssRefreshInterval(): Result<Int, Throwable>

    suspend fun setRssRefreshInterval(minutes: Int): Result<Unit, Throwable>

    suspend fun getRssMaxArticlesPerFeed(): Result<Int, Throwable>

    suspend fun setRssMaxArticlesPerFeed(count: Int): Result<Unit, Throwable>
}
