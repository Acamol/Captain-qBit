package dev.yashgarg.qbit.ui.compose

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeUp
import dev.yashgarg.qbit.data.models.ContentTreeItem
import org.junit.Rule
import org.junit.Test
import qbittorrent.models.RssFeed
import qbittorrent.models.RssFolder
import qbittorrent.models.TorrentFile

class TreeLabelsTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun fileAndFolderNamesRemainVisibleWithProgressAndCheckboxes() {
        val file = fileNode(1, "movie.mkv", "Movies/movie.mkv")
        val folder =
            ContentTreeItem(
                id = 0,
                name = "Movies",
                path = "Movies",
                children = listOf(file),
                size = 100,
                progress = 50,
            )
        compose.setContent {
            MaterialTheme {
                TorrentContentTreeView(nodes = listOf(folder), onToggleDownload = {})
            }
        }

        compose.onNodeWithText("Movies").assertIsDisplayed()
        compose.onNodeWithContentDescription("Expand folder").performClick()
        compose.onNodeWithText("movie.mkv").assertIsDisplayed()
    }

    @Test
    fun fileNamesRemainVisibleWithoutDownloadCheckboxes() {
        val file = fileNode(1, "movie.mkv")
        compose.setContent {
            MaterialTheme {
                TorrentContentTreeView(nodes = listOf(file), onFileClick = {})
            }
        }

        compose.onNodeWithText("movie.mkv").assertIsDisplayed()
    }

    @Test
    fun rssFolderAndFeedNamesRemainVisible() {
        val feed =
            RssFeed(
                name = "Linux releases",
                path = "News\\Linux releases",
                uid = "feed",
                url = "https://example.com/feed",
                title = "Linux releases",
                lastBuildDate = null,
                isLoading = false,
                hasError = false,
                articles = emptyList(),
            )
        val folder = RssFolder(name = "News", path = "News", children = listOf(feed))
        compose.setContent {
            MaterialTheme {
                RssFeedTreeView(nodes = listOf(folder), onFeedClick = {})
            }
        }

        compose.onNodeWithText("News").assertIsDisplayed()
        compose.onNodeWithContentDescription("Expand folder").performClick()
        compose.onNodeWithText("Linux releases").assertIsDisplayed()
    }

    @Test
    fun deeplyNestedFileRemainsReachableByHorizontalScrolling() {
        var node = fileNode(100, "deep.mkv")
        repeat(20) { depth ->
            node =
                ContentTreeItem(
                    id = depth,
                    name = "Folder $depth",
                    path = "Folder $depth",
                    children = listOf(node),
                    size = 100,
                    progress = 50,
                )
        }
        val root = node
        compose.setContent {
            MaterialTheme {
                TorrentContentTreeView(
                    nodes = listOf(root),
                    onToggleDownload = {},
                    filterKey = "deep",
                )
            }
        }

        compose.onRoot().performTouchInput { swipeUp() }
        compose.onRoot().performTouchInput { swipeLeft() }
        compose.onNodeWithText("deep.mkv").assertIsDisplayed()
    }

    private fun fileNode(id: Int, name: String, path: String = name) =
        ContentTreeItem(
            id = id,
            name = name,
            path = path,
            item =
                TorrentFile(
                    name = path,
                    size = 100,
                    progress = 0.5f,
                    priority = 1,
                    pieceRange = listOf(0, 1),
                    availability = 1f,
                ),
            size = 100,
            progress = 50,
        )
}
