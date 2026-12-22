package qbittorrent.internal

import io.ktor.client.HttpClient
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.flow.transform
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import qbittorrent.QBittorrentClient
import qbittorrent.models.TorrentPeers

internal class PeerSyncRegistry(
    private val http: HttpClient,
    private val config: QBittorrentClient.Config,
    private val scope: CoroutineScope,
) {
    private class Entry(val sync: TorrentPeersSync, var subscribers: Int = 0)

    private val mutex = Mutex()
    private val entries = mutableMapOf<String, Entry>()

    fun observe(hash: String): Flow<TorrentPeers> = flow {
        val key = hash.lowercase()
        val entry = mutex.withLock {
            entries
                .getOrPut(key) { Entry(TorrentPeersSync(key, http, config, scope)) }
                .also {
                    it.subscribers++
                }
        }
        try {
            emitAll(
                entry.sync
                    .observeData()
                    .takeWhile { (_, error) -> error?.response?.status != HttpStatusCode.NotFound }
                    .transform { (peers, error) ->
                        error?.let { throw it }
                        peers?.let { emit(it) }
                    },
            )
        } finally {
            withContext(NonCancellable) {
                mutex.withLock {
                    entry.subscribers--
                    if (entry.subscribers == 0) {
                        entries.remove(key)
                        entry.sync.close()
                    }
                }
            }
        }
    }
}
