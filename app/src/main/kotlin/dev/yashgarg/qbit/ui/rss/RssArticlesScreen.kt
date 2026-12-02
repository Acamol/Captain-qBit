package dev.yashgarg.qbit.ui.rss

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MediumTopAppBar
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.yashgarg.qbit.common.R as CommonR
import dev.yashgarg.qbit.ui.dialogs.AddTorrentScreen
import dev.yashgarg.qbit.ui.navigation.AppNavigator
import dev.yashgarg.qbit.ui.navigation.NavCommand
import dev.yashgarg.qbit.ui.server.ServerViewModel
import dev.yashgarg.qbit.ui.server.TooltipIconButton
import dev.yashgarg.qbit.utils.torrentFileName
import java.io.File
import java.time.Instant
import java.time.format.DateTimeFormatter
import qbittorrent.models.RssArticle
import qbittorrent.models.RssFeed
import qbittorrent.models.RssFolder
import qbittorrent.models.RssItem

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RssArticlesScreen(
    appNavigator: AppNavigator,
    viewModel: RssViewModel = hiltViewModel(),
    serverViewModel: ServerViewModel = hiltViewModel(),
) {
    val itemPath = viewModel.itemPath.orEmpty()
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val addTorrentPrefs by serverViewModel.addTorrentPrefs.collectAsStateWithLifecycle()
    val feed = remember(uiState.items, itemPath) { findFeed(uiState.items, itemPath) }
    val snackbarHostState = remember { SnackbarHostState() }
    val context = LocalContext.current
    var pendingAdd by remember { mutableStateOf<PendingAdd?>(null) }
    var fetchingArticle by remember { mutableStateOf<RssArticle?>(null) }
    var searchOpen by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }

    LaunchedEffect(Unit) { viewModel.status.collect { snackbarHostState.showSnackbar(it) } }
    LaunchedEffect(serverViewModel) {
        serverViewModel.status.collect { snackbarHostState.showSnackbar(it) }
    }

    Scaffold(
        topBar = {
            MediumTopAppBar(
                title = {
                    Text(
                        feed?.name ?: stringResource(CommonR.string.articles_title),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = { appNavigator.navigate(NavCommand.Back) }) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription =
                                stringResource(CommonR.string.content_description_back),
                        )
                    }
                },
                actions = {
                    TooltipIconButton(
                        label =
                            stringResource(
                                if (searchOpen) CommonR.string.content_description_close_search
                                else CommonR.string.content_description_search,
                            ),
                        icon = if (searchOpen) Icons.Filled.Close else Icons.Filled.Search,
                        onClick = {
                            searchOpen = !searchOpen
                            if (!searchOpen) query = ""
                        },
                        position = TooltipAnchorPosition.Below,
                    )
                    TooltipIconButton(
                        label = stringResource(CommonR.string.refresh_action),
                        icon = Icons.Filled.Refresh,
                        onClick = { viewModel.refreshItem(itemPath) },
                        position = TooltipAnchorPosition.Below,
                    )
                    TooltipIconButton(
                        label = stringResource(CommonR.string.mark_all_as_read),
                        icon = Icons.Filled.DoneAll,
                        onClick = { viewModel.markAsRead(itemPath) },
                        position = TooltipAnchorPosition.Below,
                    )
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (fetchingArticle != null) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(Modifier.size(20.dp))
                    Spacer(Modifier.width(12.dp))
                    Text(stringResource(CommonR.string.fetching_torrent_file))
                }
            }
            if (searchOpen) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                    placeholder = {
                        Text(stringResource(CommonR.string.search_articles_placeholder))
                    },
                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                    trailingIcon = {
                        if (query.isNotEmpty()) {
                            IconButton(onClick = { query = "" }) {
                                Icon(
                                    Icons.Filled.Close,
                                    contentDescription =
                                        stringResource(CommonR.string.content_description_clear),
                                )
                            }
                        }
                    },
                    singleLine = true,
                )
            }
            val filtered =
                remember(feed, query) {
                    if (feed == null) emptyList()
                    else
                        (if (query.isBlank()) feed.articles
                            else feed.articles.filter { matchesQuery(it.title, query) })
                            .sortedByDescending { parseArticleDate(it.date) ?: Instant.MIN }
                }
            PullToRefreshBox(
                isRefreshing = uiState.itemsLoad == RssLoad.Refreshing,
                onRefresh = { viewModel.refreshItem(itemPath) },
                modifier = Modifier.fillMaxSize(),
            ) {
                when {
                    feed == null && uiState.itemsLoad == RssLoad.Loading ->
                        CircularProgressIndicator(Modifier.align(Alignment.Center))
                    feed == null ->
                        RssLoadError(
                            (uiState.itemsLoad as? RssLoad.Failed)?.message
                                ?: stringResource(CommonR.string.status_rss_load_failure),
                            viewModel::refreshItems,
                            Modifier.align(Alignment.Center),
                        )
                    feed.articles.isEmpty() ->
                        Box(Modifier.fillMaxSize()) {
                            Text(
                                stringResource(CommonR.string.no_articles_yet),
                                Modifier.align(Alignment.Center)
                                    .fillMaxWidth()
                                    .padding(horizontal = 32.dp),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                            )
                        }
                    filtered.isEmpty() ->
                        Box(Modifier.fillMaxSize()) {
                            Text(
                                stringResource(CommonR.string.no_matching_articles),
                                Modifier.align(Alignment.Center)
                                    .fillMaxWidth()
                                    .padding(horizontal = 32.dp),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                            )
                        }
                    else ->
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(vertical = 4.dp),
                        ) {
                            items(filtered, key = { it.id }) { article ->
                                val alreadyAdded =
                                    article.magnetHash()?.let {
                                        it in uiState.existingTorrentHashes
                                    } == true
                                ArticleRow(
                                    article = article,
                                    alreadyAdded = alreadyAdded,
                                    addEnabled = fetchingArticle == null,
                                    onOpen = {
                                        viewModel.markAsRead(itemPath, article.id)
                                        if (article.link.isNotBlank()) {
                                            context.startActivity(
                                                Intent(Intent.ACTION_VIEW, article.link.toUri()),
                                            )
                                        }
                                    },
                                    onAddTorrent =
                                        if (!article.torrentURL.isNullOrBlank() && !alreadyAdded) {
                                            {
                                                val url = requireNotNull(article.torrentURL)
                                                if (url.startsWith("magnet:")) {
                                                    pendingAdd =
                                                        PendingAdd(
                                                            prefillUrl = url,
                                                            prefillFileUri = null,
                                                        )
                                                } else {
                                                    fetchingArticle = article
                                                    viewModel.fetchTorrentBytes(url) { bytes ->
                                                        fetchingArticle = null
                                                        if (bytes != null) {
                                                            val file =
                                                                cachedTorrentFile(
                                                                    context,
                                                                    article.title,
                                                                )
                                                            file.writeBytes(bytes)
                                                            pendingAdd =
                                                                PendingAdd(
                                                                    prefillUrl = null,
                                                                    prefillFileUri =
                                                                        Uri.fromFile(file)
                                                                            .toString(),
                                                                )
                                                        }
                                                    }
                                                }
                                            }
                                        } else null,
                                )
                            }
                        }
                }
            }
        }
    }

    pendingAdd?.let { pending ->
        AddTorrentScreen(
            viewModel = serverViewModel,
            defaultAutoTmm = addTorrentPrefs.addTorrentAutoTmm,
            defaultPaused = addTorrentPrefs.addTorrentPaused,
            defaultCategory = addTorrentPrefs.addTorrentCategory,
            prefillUrl = pending.prefillUrl,
            prefillFileUri = pending.prefillFileUri,
            onDismiss = { pendingAdd = null },
        )
    }
}

private data class PendingAdd(val prefillUrl: String?, val prefillFileUri: String?)

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ArticleRow(
    article: RssArticle,
    alreadyAdded: Boolean,
    addEnabled: Boolean,
    onOpen: () -> Unit,
    onAddTorrent: (() -> Unit)?,
) {
    Row(
        modifier =
            Modifier.fillMaxWidth()
                .combinedClickable(onClick = onOpen)
                .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                article.title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = if (article.isRead) FontWeight.Normal else FontWeight.Medium,
                color =
                    if (article.isRead) MaterialTheme.colorScheme.onSurfaceVariant
                    else MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.size(2.dp))
            Text(
                article.date,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        when {
            onAddTorrent != null ->
                IconButton(onClick = onAddTorrent, enabled = addEnabled) {
                    Icon(
                        Icons.Filled.Download,
                        contentDescription =
                            stringResource(CommonR.string.content_description_add_torrent),
                    )
                }
            alreadyAdded ->
                Icon(
                    Icons.Filled.CheckCircle,
                    contentDescription =
                        stringResource(CommonR.string.content_description_already_added),
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(12.dp).size(24.dp),
                )
        }
    }
    HorizontalDivider(
        modifier = Modifier.padding(horizontal = 16.dp),
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
    )
}

/**
 * Articles carry their source feed's `pubDate`, an RFC-822 string (e.g. "Thu, 01 Jan 2026 12:00:00
 * +0000") per the RSS spec. Malformed/missing dates return null so callers can fall back without
 * crashing.
 */
private fun parseArticleDate(date: String): Instant? = runCatching {
    Instant.from(DateTimeFormatter.RFC_1123_DATE_TIME.parse(date))
}
    .getOrNull()

/**
 * AND-of-words, order-independent, case-insensitive - the same semantics as a single line of an RSS
 * rule's "Must contain" field (words are ANDed; only OR-across-lines doesn't apply to a single-line
 * search box).
 */
internal fun matchesQuery(title: String, query: String): Boolean {
    val words = query.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
    return words.all { title.contains(it, ignoreCase = true) }
}

private fun findFeed(items: List<RssItem>, path: String): RssFeed? {
    items.forEach { item ->
        when (item) {
            is RssFeed -> if (item.path == path) return item
            is RssFolder ->
                findFeed(item.children, path)?.let {
                    return it
                }
        }
    }
    return null
}

// The article's .torrent is fetched here and handed to AddTorrentScreen as a file:// URI, which
// shows the file's own name as "Selected file" - there is no DISPLAY_NAME for that scheme. Naming
// the file after the article means the user sees the article title there instead of a random temp
// name. The name is also stable, so re-adding the same article reuses one cache entry.
private fun cachedTorrentFile(context: Context, articleTitle: String): File {
    val dir = File(context.cacheDir, "rss-torrents").apply { mkdirs() }
    return File(dir, "${torrentFileName(articleTitle)}.torrent")
}
