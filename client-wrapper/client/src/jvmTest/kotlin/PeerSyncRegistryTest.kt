package qbittorrent

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.headersOf
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.hours
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

class PeerSyncRegistryTest {
    @Test
    fun `collectors share a case insensitive sync until the last collector leaves`() = runBlocking {
        val requests = AtomicInteger()
        val engine = MockEngine { request ->
            assertEquals("abcd", request.url.parameters["hash"])
            requests.incrementAndGet()
            respond(
                """{"rid":1,"full_update":true,"peers":{}}""",
                headers =
                    headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
            )
        }
        val client =
            QBittorrentClient(
                "http://qbt",
                apiKey = "test",
                syncInterval = 1.hours,
                httpClient = HttpClient(engine),
            )
        try {
            withTimeout(5_000) {
                val firstReceived = CompletableDeferred<Unit>()
                val first = launch {
                    client.observeTorrentPeers("ABCD").collect {
                        firstReceived.complete(Unit)
                        awaitCancellation()
                    }
                }
                firstReceived.await()
                val secondReceived = CompletableDeferred<Unit>()
                val second = launch {
                    client.observeTorrentPeers("abcd").collect {
                        secondReceived.complete(Unit)
                        awaitCancellation()
                    }
                }
                secondReceived.await()
                assertEquals(1, requests.get())

                first.cancelAndJoin()
                assertEquals(1, client.observeTorrentPeers("AbCd").first().rid)
                assertEquals(1, requests.get())
                second.cancelAndJoin()

                assertEquals(1, client.observeTorrentPeers("abcd").first().rid)
                assertEquals(2, requests.get())
            }
        } finally {
            client.close()
        }
    }
}
