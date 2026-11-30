package dev.yashgarg.qbit.ui.server

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import dev.yashgarg.qbit.common.R as CommonR
import dev.yashgarg.qbit.data.models.TorrentCardDetail
import qbittorrent.models.Torrent

private const val GIB = 1L shl 30
private const val MIB = 1L shl 20

// A downloading torrent with a value for every detail, so each choice shows on the preview.
private val SAMPLE_TORRENT =
    Torrent(
        addedOn = 1_717_200_000L,
        amountLeft = (GIB * 33) / 10,
        autoTmm = false,
        availability = 1.42f,
        category = "",
        completed = (GIB * 25) / 10,
        completedOn = 1_717_290_000L,
        contentPath = "",
        dlLimit = -1L,
        dlspeed = 12L * MIB,
        downloaded = (GIB * 25 / 10).toFloat(),
        downloadedSession = 0f,
        eta = 290L,
        firstLastPiecePriority = false,
        forceStart = false,
        hash = "preview",
        lastActivity = 0L,
        magnetUri = "",
        maxRatio = -1f,
        maxSeedingTime = -1L,
        name = "",
        seedsInSwarm = 312,
        leechersInSwarm = 48,
        connectedLeechers = 9,
        connectedSeeds = 57,
        priority = 0,
        progress = 0.43f,
        ratio = 0.27f,
        ratioLimit = -1f,
        savePath = "",
        seedingTimeLimit = -1L,
        seenCompleted = 0L,
        sequentialDownload = false,
        size = (GIB * 58) / 10,
        state = Torrent.State.DOWNLOADING,
        superSeeding = false,
        tags = emptyList(),
        timeActive = 0L,
        seedingTime = 5_400L,
        totalSize = (GIB * 58) / 10,
        tracker = "https://tracker.example.com/announce",
        uploadLimit = -1L,
        uploaded = 690L * MIB,
        uploadedSession = 0L,
        uploadSpeed = 820L * 1024,
    )

/** A sample torrent card showing [details], for previewing the choice in settings. */
@Composable
fun TorrentCardPreview(
    details: Set<TorrentCardDetail>,
    compact: Boolean,
    modifier: Modifier = Modifier,
) {
    val sample =
        SAMPLE_TORRENT.copy(
            name = stringResource(CommonR.string.torrent_card_preview_name),
            category = stringResource(CommonR.string.card_detail_category),
            tags = listOf(stringResource(CommonR.string.torrent_card_preview_tag)),
        )
    TorrentRow(
        torrent = sample,
        categoryColors = emptyMap(),
        selected = false,
        selectionActive = false,
        onClick = {},
        onLongClick = {},
        modifier = modifier.clearAndSetSemantics {},
        compact = compact,
        details = details,
    )
}
