package dev.yashgarg.qbit.data

import com.github.michaelbull.result.get
import dev.yashgarg.qbit.Constants
import dev.yashgarg.qbit.FakeClientManager
import dev.yashgarg.qbit.MainDispatcherRule
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import qbittorrent.QBittorrentClient

@OptIn(ExperimentalCoroutinesApi::class)
class QbitRepositoryTest {
    private lateinit var repository: QbitRepository
    private val clientManager = FakeClientManager()

    @get:Rule val mainDispatcherRule = MainDispatcherRule()

    @Before
    fun setUp() {
        // Integration tests against an in-JVM Ktor MockEngine ([FakeClientManager]) — no real
        // qBittorrent server or env vars needed, so they always run (incl. CI).
        repository = QbitRepository(clientManager)
    }

    @Test
    fun `magnet preview requests a server-side stop at metadata`() = runTest {
        assertTrue(
            repository
                .addTorrentUrl(Constants.magnetUrl, autoTmm = false, stopAfterMetadata = true)
                .isOk,
        )
        val form = clientManager.lastAddBody.orEmpty()
        assertTrue(form.contains("name=stopCondition") || form.contains("name=\"stopCondition\""))
        assertTrue(form.contains("MetadataReceived"))
        assertTrue(
            Regex("name=\"?autoTMM\"?\\r\\n(?:[^\\r\\n]+\\r\\n)*\\r\\nfalse\\r\\n")
                .containsMatchIn(form),
        )
    }

    @Test
    fun `old servers never receive a preview add`() = runTest {
        val old = FakeClientManager("v4.4.5")
        assertTrue(
            QbitRepository(old).addTorrentUrl(Constants.magnetUrl, stopAfterMetadata = true).isErr,
        )
        assertTrue(old.lastAddBody == null)
    }

    @Test
    fun checkClientConnected() = runTest {
        assertTrue(repository.getVersion().isOk)
        assertTrue(repository.getApiVersion().isOk)
    }

    @Test
    fun checkAddTorrentSuccess() = runTest {
        assertTrue(repository.addTorrentUrl(Constants.magnetUrl).isOk)

        val data = repository.observeMainData().first()
        assertTrue(data.torrents.containsKey(Constants.magnetHash))
    }

    @Test
    fun checkRemoveTorrentSuccess() = runTest {
        assertTrue(repository.removeTorrents(listOf(Constants.magnetHash)).isOk)

        val data = repository.observeMainData().first()
        assertFalse(data.torrents.containsKey(Constants.magnetHash))
    }

    @Test
    fun `rss items load as an empty tree before any feed is added`() = runTest {
        val result = repository.getRssItems()
        assertTrue(result.isOk)
        assertTrue(result.get().orEmpty().isEmpty())
    }

    @Test
    fun `adding an rss feed is reflected in the next items fetch`() = runTest {
        assertTrue(repository.addRssFeed("https://example.org/feed.xml").isOk)

        val items = repository.getRssItems().get().orEmpty()
        assertTrue(items.any { it.name == "Test Feed" })
    }

    @Test
    fun `setting an rss rule is reflected in the next rules fetch`() = runTest {
        val rule = qbittorrent.models.RssRule(mustContain = "1080p")
        assertTrue(repository.setRssRule("test-rule", rule).isOk)

        val rules = repository.getRssRules().get().orEmpty()
        assertTrue(rules["test-rule"]?.mustContain == "1080p")
    }

    @Test
    fun `search plugins load with their supported categories`() = runTest {
        val plugin = repository.getSearchPlugins().get().orEmpty().single()

        assertTrue(plugin.enabled)
        assertTrue(plugin.supportedCategories.any { it.id == "movies" })
    }

    @Test
    fun `disabling a search plugin is reflected in the next plugins fetch`() = runTest {
        assertTrue(repository.enableSearchPlugins(listOf("demo"), enabled = false).isOk)

        assertFalse(repository.getSearchPlugins().get().orEmpty().single().enabled)
    }

    @Test
    fun `a started search returns its id and its results can be read back`() = runTest {
        val id = repository.startSearch("ubuntu").get()
        assertTrue(id == 7)

        val page = repository.getSearchResults(id!!).get()
        assertTrue(page?.isRunning == false)
        assertTrue(page?.results?.single()?.fileName == "Demo Torrent")
    }

    @Test
    fun `capability repositories resolve the current client for each call`() = runTest {
        var current: QBittorrentClient? = null
        val clients = ClientResolver { current }
        val search: SearchRepository = SearchRepositoryImpl(clients)
        val rss: RssRepository = RssRepositoryImpl(clients)
        assertTrue(search.getSearchPlugins().isErr)
        assertTrue(rss.getRssItems().isErr)

        val client = requireNotNull(clientManager.checkAndGetClient())
        try {
            current = client
            assertTrue(search.getSearchPlugins().isOk)
            assertTrue(rss.getRssItems().isOk)
            current = null
            assertTrue(search.getSearchPlugins().isErr)
            assertTrue(rss.getRssItems().isErr)
        } finally {
            client.close()
        }
    }
}
