package dev.yashgarg.qbit.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SharedTorrentLinkTest {
    @Test
    fun `extracts magnet and torrent URLs from shared text`() {
        val magnet = "magnet:?xt=urn:btih:abc123&dn=Example"
        val torrent = "https://example.com/file.torrent?token=abc"
        assertEquals(magnet, extractSharedTorrentLink(magnet))
        assertEquals(torrent, extractSharedTorrentLink("Example torrent\n$torrent"))
        assertEquals(magnet, extractSharedTorrentLink("Download <$magnet>"))
        val reordered = "magnet:?dn=Example&xt=urn:btih:abc123"
        assertEquals(reordered, extractSharedTorrentLink(reordered))
    }

    @Test
    fun `rejects missing and unsupported shared text`() {
        assertNull(extractSharedTorrentLink(null))
        assertNull(extractSharedTorrentLink(""))
        assertNull(extractSharedTorrentLink("Nothing to download"))
        assertNull(extractSharedTorrentLink("ftp://example.com/file.torrent"))
        assertNull(extractSharedTorrentLink("magnet:?dn=Example"))
    }
}
