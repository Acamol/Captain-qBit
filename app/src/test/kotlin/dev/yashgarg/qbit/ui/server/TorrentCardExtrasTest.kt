package dev.yashgarg.qbit.ui.server

import dev.yashgarg.qbit.data.models.TorrentCardDetail
import org.junit.Assert.assertEquals
import org.junit.Test
import qbittorrent.models.Torrent

class TorrentCardExtrasTest {

    private fun torrent(
        addedOn: Long = 0L,
        completedOn: Long = 0L,
        seedingTime: Long = 0L,
        tracker: String = "",
        availability: Float = -1f,
    ): Torrent =
        Torrent(
            addedOn = addedOn,
            amountLeft = 0L,
            autoTmm = false,
            availability = availability,
            category = "",
            completed = 0L,
            completedOn = completedOn,
            contentPath = "",
            dlLimit = -1L,
            dlspeed = 0L,
            downloaded = 0f,
            downloadedSession = 0f,
            eta = 0L,
            firstLastPiecePriority = false,
            forceStart = false,
            hash = "hash",
            lastActivity = 0L,
            magnetUri = "",
            maxRatio = -1f,
            maxSeedingTime = -1L,
            name = "name",
            seedsInSwarm = 0,
            leechersInSwarm = 0,
            connectedLeechers = 0,
            connectedSeeds = 0,
            priority = 0,
            progress = 1f,
            ratio = 1f,
            ratioLimit = -1f,
            savePath = "",
            seedingTimeLimit = -1L,
            seenCompleted = 0L,
            sequentialDownload = false,
            size = 1000L,
            state = Torrent.State.UPLOADING,
            superSeeding = false,
            tags = emptyList(),
            timeActive = 0L,
            seedingTime = seedingTime,
            totalSize = 1000L,
            tracker = tracker,
            uploadLimit = -1L,
            uploaded = 0L,
            uploadedSession = 0L,
            uploadSpeed = 0L,
        )

    @Test
    fun `defaults add no extras line`() {
        val defaults = TorrentCardDetail.fromNames(TorrentCardDetail.DEFAULT_NAMES)

        assertEquals(emptyList<TorrentCardDetail>(), cardExtras(torrent(), defaults))
    }

    @Test
    fun `extras skip details the torrent has no value for and keep card order`() {
        val all = TorrentCardDetail.entries.toSet()

        assertEquals(
            listOf(
                TorrentCardDetail.PEERS,
                TorrentCardDetail.RATIO,
                TorrentCardDetail.UPLOADED,
                TorrentCardDetail.DOWNLOADED,
            ),
            cardExtras(torrent(), all),
        )
        assertEquals(
            listOf(
                TorrentCardDetail.SEEDING_TIME,
                TorrentCardDetail.ADDED_ON,
                TorrentCardDetail.COMPLETED_ON,
                TorrentCardDetail.TRACKER,
                TorrentCardDetail.AVAILABILITY,
            ),
            cardExtras(
                torrent(
                    addedOn = 1,
                    completedOn = 2,
                    seedingTime = 3,
                    tracker = "udp://tracker.example:1337",
                    availability = 0f,
                ),
                all -
                    setOf(
                        TorrentCardDetail.PEERS,
                        TorrentCardDetail.RATIO,
                        TorrentCardDetail.UPLOADED,
                        TorrentCardDetail.DOWNLOADED,
                    ),
            ),
        )
    }

    @Test
    fun `unknown stored names are ignored`() {
        assertEquals(
            setOf(TorrentCardDetail.RATIO),
            TorrentCardDetail.fromNames(setOf("RATIO", "FROM_A_NEWER_VERSION")),
        )
    }

    @Test
    fun `durations keep only their two largest units`() {
        assertEquals(59L, 59L.roundedToTwoUnits())
        assertEquals(3_660L, 3_661L.roundedToTwoUnits())
        assertEquals(90_000L, 90_061L.roundedToTwoUnits())
    }
}
