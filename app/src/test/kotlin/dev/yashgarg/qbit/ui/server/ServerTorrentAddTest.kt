package dev.yashgarg.qbit.ui.server

import android.app.Application
import androidx.datastore.core.DataStore
import androidx.lifecycle.ViewModelStore
import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Ok
import com.github.michaelbull.result.Result
import com.github.michaelbull.result.get
import com.github.michaelbull.result.onErr
import dev.yashgarg.qbit.MainDispatcherRule
import dev.yashgarg.qbit.common.R as CommonR
import dev.yashgarg.qbit.data.QbitRepository
import dev.yashgarg.qbit.data.daos.ConfigDao
import dev.yashgarg.qbit.data.manager.ClientManager
import dev.yashgarg.qbit.data.manager.PendingTorrentIntent
import dev.yashgarg.qbit.data.models.AppPreferences
import io.ktor.client.statement.HttpResponse
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.doSuspendableAnswer
import org.mockito.kotlin.eq
import org.mockito.kotlin.isNull
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.stub
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import qbittorrent.QBittorrentClient
import qbittorrent.QBittorrentException
import qbittorrent.models.TorrentFile

@OptIn(ExperimentalCoroutinesApi::class)
class ServerTorrentAddTest {
    @get:Rule val mainDispatcherRule = MainDispatcherRule()
    private val viewModels = ViewModelStore()
    private val hash = "a".repeat(40)
    private val url = "magnet:?xt=urn:btih:$hash"
    private val addResult = CompletableDeferred<Result<Unit, Throwable>>()
    private val prefs =
        object : DataStore<AppPreferences> {
            override val data = MutableStateFlow(AppPreferences(notifyOnAdded = true))

            override suspend fun updateData(
                transform: suspend (AppPreferences) -> AppPreferences,
            ): AppPreferences = transform(data.value).also { data.value = it }
        }
    private lateinit var marker: String
    private val files =
        listOf(TorrentFile(0, "test", 1, 0f, 1, pieceRange = listOf(0, 0), availability = 1f))
    private val client =
        mock<QbitRepository> {
            onBlocking { getTorrentTags(hash) } doReturn Ok(null)
            onBlocking {
                addTorrentUrl(eq(url), isNull(), isNull(), eq(false), isNull(), any(), eq(true))
            } doSuspendableAnswer
                {
                    marker = it.getArgument(5)
                    addResult.await()
                }

            onBlocking { getTorrentFiles(hash) } doReturn Ok(files)
            onBlocking { setAutoTorrentManagement(hash, false) } doReturn Ok(Unit)
            onBlocking { toggleTorrentsState(eq(listOf(hash)), any()) } doReturn Ok(Unit)
            onBlocking { removeTorrents(listOf(hash), false) } doReturn Ok(Unit)
            onBlocking { deleteTags(any()) } doReturn Ok(Unit)
        }

    private fun completeAdd() {
        client.stub { onBlocking { getTorrentTags(hash) } doReturn Ok(listOf(marker)) }
        addResult.complete(Ok(Unit))
    }

    private fun viewModel(
        repository: QbitRepository = mock {
            onBlocking { forCurrentClient() } doReturn client
        },
    ): ServerViewModel {
        val dao = mock<ConfigDao> { on { getConfigs() } doReturn flowOf(emptyList()) }
        val manager = mock<ClientManager> { on { configStatus } doReturn MutableSharedFlow() }
        val application =
            mock<Application> {
                on {
                    getString(CommonR.string.status_add_torrent_url_failure, *emptyArray<Any>())
                } doReturn "Add failed"
                on {
                    getString(CommonR.string.status_add_torrent_url_success, *emptyArray<Any>())
                } doReturn "Added"
                on {
                    getString(CommonR.string.error_torrent_already_exists, *emptyArray<Any>())
                } doReturn "Already exists"
                on {
                    getString(CommonR.string.status_add_torrent_file_success, *emptyArray<Any>())
                } doReturn "Added"
                on {
                    getString(CommonR.string.preview_metadata_pending, *emptyArray<Any>())
                } doReturn "Metadata pending"
                on { getString(eq(CommonR.string.preview_cleanup_failed), any<String>()) } doReturn
                    "Retry cleanup"
                on {
                    getString(
                        eq(CommonR.string.status_torrent_added_tag_cleanup_failed),
                        any<String>(),
                    )
                } doReturn "Added with a temporary tag"
            }
        return ServerViewModel(repository, prefs, dao, manager, PendingTorrentIntent(), application)
            .also { viewModels.put("server", it) }
    }

    @After
    fun clearViewModel() {
        viewModels.clear()
    }

    @Test
    fun `retry after metadata timeout displays files instead of resuming`() = runTest {
        val model = viewModel()
        client.stub { onBlocking { getTorrentFiles(hash) } doReturn Ok(emptyList()) }
        model.prepareMagnetSelection(url)
        completeAdd()
        advanceUntilIdle()
        assertEquals("Metadata pending", model.fileSelection.value?.error)
        client.stub { onBlocking { getTorrentFiles(hash) } doReturn Ok(files) }
        model.confirmAdd(emptySet(), null, null, paused = false, autoTmm = false)
        runCurrent()
        assertTrue(model.fileSelection.value?.tree?.isNotEmpty() == true)
        verify(client, never()).toggleTorrentsState(any(), any())
    }

    @Test
    fun `offline discard retains the session until removal succeeds`() = runTest {
        val model = viewModel()
        model.prepareMagnetSelection(url)
        completeAdd()
        runCurrent()
        client.stub {
            onBlocking { removeTorrents(listOf(hash), false) }
                .doReturn(Err(IllegalStateException()), Ok(Unit))
        }
        var closed = false
        model.cancelFileSelection { closed = true }
        runCurrent()
        assertFalse(closed)
        assertTrue(model.hasPendingSelection)
        model.cancelFileSelection { closed = true }
        runCurrent()
        assertTrue(closed)
        assertFalse(model.hasPendingSelection)
    }

    @Test
    fun `early confirm cannot start a magnet before the file list is presented`() = runTest {
        val model = viewModel()
        assertTrue(model.prepareMagnetSelection(url))
        model.confirmAdd(emptySet(), null, null, paused = false, autoTmm = false)
        assertFalse(model.addConfirmed.value)
        verify(client, never()).toggleTorrentsState(any(), any())

        completeAdd()
        runCurrent()
        assertFalse(model.addConfirmed.value)
        assertTrue(model.fileSelection.value?.tree?.isNotEmpty() == true)
        model.confirmAdd(emptySet(), null, null, paused = false, autoTmm = false)
        runCurrent()
        assertTrue(model.addConfirmed.value)
        assertFalse(model.confirmingAdd.value)
        verify(client).toggleTorrentsState(listOf(hash), pause = true)
        verify(client).toggleTorrentsState(listOf(hash), pause = false)
        verify(client).setAutoTorrentManagement(hash, false)
    }

    @Test
    fun `closing after confirmation fails discards the owned preview`() = runTest {
        val model = viewModel()
        client.stub {
            onBlocking { setAutoTorrentManagement(hash, false) } doReturn
                Err(IllegalStateException())
        }
        model.prepareMagnetSelection(url)
        completeAdd()
        runCurrent()
        model.confirmAdd(emptySet(), null, null, paused = false, autoTmm = false)
        runCurrent()
        assertEquals("Add failed", model.fileSelection.value?.confirmationError)
        assertFalse(model.addConfirmed.value)
        model.cancelFileSelection()
        runCurrent()
        verify(client).removeTorrents(listOf(hash), false)
        verify(client, never()).toggleTorrentsState(listOf(hash), pause = false)
    }

    @Test
    fun `confirm surfaces an in-flight add failure without reporting success`() = runTest {
        val model = viewModel()
        model.prepareMagnetSelection(url)
        model.confirmAdd(emptySet(), null, null, paused = false, autoTmm = false)
        addResult.complete(Err(IllegalStateException()))
        runCurrent()

        assertFalse(model.addConfirmed.value)
        assertFalse(model.confirmingAdd.value)
        assertEquals("Add failed", model.fileSelection.value?.error)
        verify(client, never()).toggleTorrentsState(any(), any())
    }

    @Test
    fun `cancelling while the add is in flight waits to remove the owned preview`() = runTest {
        val model = viewModel()
        model.prepareMagnetSelection(url)
        assertTrue(prefs.data.value.notifOwnAdds.isNotEmpty())
        model.cancelFileSelection()
        verify(client, never()).removeTorrents(any(), any())

        completeAdd()
        runCurrent()

        verify(client).removeTorrents(listOf(hash), false)
        assertTrue(prefs.data.value.notifOwnAdds.isEmpty())
        verify(client, never()).toggleTorrentsState(any(), any())
    }

    @Test
    fun `persistent marker failure warns without repeating or failing the add`() = runTest {
        val model = viewModel()
        client.stub { onBlocking { deleteTags(any()) } doReturn Err(IllegalStateException()) }
        val status = async { model.status.first() }
        model.prepareMagnetSelection(url)
        completeAdd()
        runCurrent()
        model.confirmAdd(emptySet(), null, null, paused = false, autoTmm = false)
        advanceUntilIdle()

        assertTrue(model.addConfirmed.value)
        assertEquals("Added with a temporary tag", status.await())
        verify(client, times(2)).deleteTags(listOf(marker))
        verify(client).toggleTorrentsState(listOf(hash), pause = false)
    }

    @Test
    fun `preview uses selected server and cleans up its client and own-add marker`() = runTest {
        val ownedClient = mock<QBittorrentClient>()
        val repository =
            mock<QbitRepository> {
                onBlocking { forServer(42) } doReturn (client to ownedClient)
            }
        prefs.data.value =
            AppPreferences(activeServerId = 7, notifyOnAdded = true, notifySkipOwnAdds = true)
        val model = viewModel(repository)

        assertTrue(model.prepareMagnetSelection(url, 42))
        completeAdd()
        runCurrent()
        assertTrue(prefs.data.value.notifOwnAdds.keys.any { it.startsWith("42|") })
        model.cancelFileSelection()
        runCurrent()

        verify(repository).forServer(42)
        verify(repository, never()).forCurrentClient()
        verify(client).removeTorrents(listOf(hash), false)
        verify(ownedClient).close()
        assertTrue(prefs.data.value.notifOwnAdds.isEmpty())
        assertEquals(7, prefs.data.value.activeServerId)
    }

    @Test
    fun `categories use and close the selected server client`() = runTest {
        val ownedClient = mock<QBittorrentClient>()
        client.stub { onBlocking { getCategories() } doReturn Ok(listOf("target")) }
        val repository =
            mock<QbitRepository> {
                onBlocking { forServer(42) } doReturn (client to ownedClient)
            }
        val model = viewModel(repository)

        assertEquals(Ok(listOf("target")), model.addServerCategories(42))
        verify(ownedClient).close()
        verify(repository, never()).forCurrentClient()
    }

    @Test
    fun `plain magnet add checks duplicates on selected server`() = runTest {
        val ownedClient = mock<QBittorrentClient>()
        client.stub { onBlocking { getTorrentTags(hash) } doReturn Ok(listOf("existing")) }
        val repository =
            mock<QbitRepository> {
                onBlocking { forServer(42) } doReturn (client to ownedClient)
            }
        val model = viewModel(repository)

        val status = async { model.status.first() }
        runCurrent()
        model.addTorrentUrl(url, serverId = 42)
        runCurrent()

        assertEquals("Already exists", status.await())
        verify(client, never()).addTorrentUrl(any(), any(), any(), any(), any(), any(), any())
        verify(ownedClient).close()
    }

    @Test
    fun `suggestions use the selected server and include matching sibling directories`() = runTest {
        val ownedClient = mock<QBittorrentClient>()
        val missing =
            QBittorrentException(
                mock<HttpResponse> { on { status } doReturn HttpStatusCode.NotFound },
                "missing",
            )
        client.stub {
            onBlocking { getVersion() } doReturn Ok("v5.0.2")
            onBlocking { getDirectoryContent("/media/mo") } doReturn Err(missing)
            onBlocking { getDirectoryContent("/media/") } doReturn
                Ok(listOf("/media/Music", "/media/Movies", "/media/movies", "/media/Other"))
        }
        val repository =
            mock<QbitRepository> {
                onBlocking { forServer(42) } doReturn (client to ownedClient)
            }
        val model = viewModel(repository)

        assertEquals(
            listOf("/media/Movies", "/media/movies"),
            model.addPathSuggestions(42, "/media/mo").get(),
        )
        verify(ownedClient).close()
        verify(repository, never()).forCurrentClient()
    }

    @Test
    fun `empty path suggests server default without changing the add path`() = runTest {
        val ownedClient = mock<QBittorrentClient>()
        client.stub { onBlocking { getDefaultSavePath() } doReturn Ok("/downloads") }
        val repository =
            mock<QbitRepository> {
                onBlocking { forServer(42) } doReturn (client to ownedClient)
            }
        assertEquals(listOf("/downloads"), viewModel(repository).addPathSuggestions(42, "").get())
        verify(client, never()).getDirectoryContent(any())
        verify(ownedClient).close()
    }

    @Test
    fun `older server reports unsupported suggestions without browsing`() = runTest {
        client.stub { onBlocking { getVersion() } doReturn Ok("v4.6.7") }
        val result = findPathSuggestions(client, "/downloads")
        assertTrue(result.isErr)
        result.onErr { assertTrue(it is PathSuggestionsUnsupported) }
        verify(client, never()).getDirectoryContent(any())
    }

    @Test
    fun `windows path suggestions accept server normalized separators`() = runTest {
        client.stub {
            onBlocking { getVersion() } doReturn Ok("v5.1.0")
            onBlocking { getDirectoryContent("C:\\Media\\Mo") } doReturn Ok(emptyList())
            onBlocking { getDirectoryContent("C:\\Media\\") } doReturn Ok(listOf("C:/Media/Movies"))
        }
        assertEquals(listOf("C:/Media/Movies"), findPathSuggestions(client, "C:\\Media\\Mo").get())
    }

    @Test
    fun `directory connection failures are surfaced`() = runTest {
        client.stub {
            onBlocking { getVersion() } doReturn Ok("v5.1.0")
            onBlocking { getDirectoryContent("/media/") } doReturn
                Err(IllegalStateException("offline"))
        }
        assertTrue(findPathSuggestions(client, "/media/").isErr)
    }
}
