package dev.yashgarg.qbit.data

import qbittorrent.QBittorrentClient

internal class ClientResolver(private val resolve: suspend () -> QBittorrentClient?) {
    suspend fun current(): QBittorrentClient? = resolve()

    suspend fun requireClient(): QBittorrentClient =
        current() ?: throw IllegalStateException("No active qBittorrent client")
}
