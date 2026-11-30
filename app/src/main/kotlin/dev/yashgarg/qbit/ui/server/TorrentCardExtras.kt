package dev.yashgarg.qbit.ui.server

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Balance
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Event
import androidx.compose.material.icons.filled.EventAvailable
import androidx.compose.material.icons.filled.Grass
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.PieChart
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import dev.yashgarg.qbit.common.R as CommonR
import dev.yashgarg.qbit.data.models.TorrentCardDetail
import dev.yashgarg.qbit.utils.isolateLtr
import dev.yashgarg.qbit.utils.toHumanReadable
import dev.yashgarg.qbit.utils.toTime
import java.net.URI
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import qbittorrent.models.Torrent

// Shown in the card's own layout rather than in the line of extras.
private val LAYOUT_DETAILS =
    setOf(
        TorrentCardDetail.CATEGORY,
        TorrentCardDetail.TAGS,
        TorrentCardDetail.REMAINING,
        TorrentCardDetail.ETA,
    )

// qBittorrent reports an unbounded ratio (nothing downloaded yet) as this.
private const val MAX_RATIO = 9999f

/** The chosen extras that have a value for [torrent], in card order. */
internal fun cardExtras(
    torrent: Torrent,
    details: Set<TorrentCardDetail>,
): List<TorrentCardDetail> =
    TorrentCardDetail.entries.filter { detail ->
        detail in details &&
            detail !in LAYOUT_DETAILS &&
            when (detail) {
                TorrentCardDetail.SEEDING_TIME -> torrent.seedingTime > 0
                TorrentCardDetail.ADDED_ON -> torrent.addedOn > 0
                TorrentCardDetail.COMPLETED_ON -> torrent.completedOn > 0
                TorrentCardDetail.TRACKER -> torrent.tracker.isNotBlank()
                TorrentCardDetail.AVAILABILITY -> torrent.availability >= 0f
                else -> true
            }
    }

/** Drops the smallest units of a duration in seconds, so it reads as at most two units. */
internal fun Long.roundedToTwoUnits(): Long =
    when {
        this >= 86_400 -> this - this % 3_600
        this >= 3_600 -> this - this % 60
        else -> this
    }

private data class ExtraCell(val label: String, val icon: ImageVector, val value: String)

/**
 * The chosen extra details under the card's speeds: a grid of small labelled stats, three to a row.
 * In compact mode they're a single line of icon + value, dropping whatever doesn't fit.
 */
@Composable
internal fun TorrentCardExtras(
    torrent: Torrent,
    details: Set<TorrentCardDetail>,
    compact: Boolean,
) {
    val cells = cardExtras(torrent, details).flatMap { extraCells(torrent, it) }
    if (cells.isEmpty()) return
    if (compact) {
        CompactExtras(cells, Modifier.fillMaxWidth().padding(top = 6.dp))
        return
    }
    Column(
        Modifier.fillMaxWidth().padding(top = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        cells.chunked(EXTRAS_PER_ROW).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                row.forEach { ExtraStat(it, Modifier.weight(1f)) }
                repeat(EXTRAS_PER_ROW - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

private const val EXTRAS_PER_ROW = 3

@Composable
private fun ExtraStat(cell: ExtraCell, modifier: Modifier = Modifier) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column(
        modifier.semantics(mergeDescendants = true) {},
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                cell.icon,
                contentDescription = null,
                tint = muted,
                modifier = Modifier.size(12.dp),
            )
            Text(
                cell.label,
                style = MaterialTheme.typography.labelSmall,
                color = muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            cell.value,
            style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Icon + value items in one line; items that don't fit whole are left out. */
@Composable
private fun CompactExtras(cells: List<ExtraCell>, modifier: Modifier = Modifier) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Layout(
        modifier = modifier,
        content = {
            cells.forEach { cell ->
                Row(
                    Modifier.semantics(mergeDescendants = true) {},
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        cell.icon,
                        contentDescription = cell.label,
                        tint = muted,
                        modifier = Modifier.size(14.dp),
                    )
                    Text(
                        cell.value,
                        style = MaterialTheme.typography.labelMedium,
                        color = muted,
                        maxLines = 1,
                    )
                }
            }
        },
    ) { measurables, constraints ->
        val gap = 12.dp.roundToPx()
        val loose = constraints.copy(minWidth = 0, maxWidth = Constraints.Infinity)
        val placeables = measurables.map { it.measure(loose) }
        val shown = mutableListOf<Placeable>()
        var used = 0
        for (placeable in placeables) {
            val needed = if (shown.isEmpty()) placeable.width else used + gap + placeable.width
            if (needed > constraints.maxWidth) break
            shown += placeable
            used = needed
        }
        val height = shown.maxOfOrNull { it.height } ?: 0
        layout(constraints.maxWidth, height) {
            var x = 0
            shown.forEach {
                it.placeRelative(x, (height - it.height) / 2)
                x += it.width + gap
            }
        }
    }
}

@Composable
private fun extraCells(torrent: Torrent, detail: TorrentCardDetail): List<ExtraCell> {
    if (detail == TorrentCardDetail.PEERS) {
        return listOf(
            ExtraCell(
                stringResource(CommonR.string.seeds),
                Icons.Filled.Grass,
                stringResource(
                    CommonR.string.torrent_card_connected_value,
                    torrent.connectedSeeds,
                    torrent.seedsInSwarm,
                ),
            ),
            ExtraCell(
                stringResource(CommonR.string.peers),
                Icons.Filled.People,
                stringResource(
                    CommonR.string.torrent_card_connected_value,
                    torrent.connectedLeechers,
                    torrent.leechersInSwarm,
                ),
            ),
        )
    }
    val value =
        when (detail) {
            TorrentCardDetail.RATIO ->
                if (torrent.ratio >= MAX_RATIO) "∞"
                else String.format(Locale.ROOT, "%.2f", torrent.ratio).isolateLtr()
            TorrentCardDetail.UPLOADED -> torrent.uploaded.toHumanReadable().isolateLtr()
            TorrentCardDetail.DOWNLOADED ->
                torrent.downloaded.toLong().toHumanReadable().isolateLtr()
            TorrentCardDetail.SEEDING_TIME -> torrent.seedingTime.roundedToTwoUnits().toTime()
            TorrentCardDetail.ADDED_ON -> shortDate(torrent.addedOn)
            TorrentCardDetail.COMPLETED_ON -> shortDate(torrent.completedOn)
            TorrentCardDetail.TRACKER ->
                (runCatching { URI(torrent.tracker).host }.getOrNull() ?: torrent.tracker)
                    .isolateLtr()
            TorrentCardDetail.AVAILABILITY ->
                String.format(Locale.ROOT, "%.2f", torrent.availability).isolateLtr()
            else -> ""
        }
    return listOf(ExtraCell(stringResource(detail.labelRes()), detail.icon(), value))
}

private fun TorrentCardDetail.icon(): ImageVector =
    when (this) {
        TorrentCardDetail.RATIO -> Icons.Filled.Balance
        TorrentCardDetail.UPLOADED -> Icons.Filled.Upload
        TorrentCardDetail.DOWNLOADED -> Icons.Filled.Download
        TorrentCardDetail.SEEDING_TIME -> Icons.Filled.Timer
        TorrentCardDetail.ADDED_ON -> Icons.Filled.Event
        TorrentCardDetail.COMPLETED_ON -> Icons.Filled.EventAvailable
        TorrentCardDetail.TRACKER -> Icons.Filled.Dns
        TorrentCardDetail.AVAILABILITY -> Icons.Filled.PieChart
        else -> Icons.Filled.People
    }

@Composable
private fun shortDate(epochSeconds: Long): String {
    val locale = LocalConfiguration.current.locales[0]
    return DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
        .withLocale(locale)
        .format(Instant.ofEpochSecond(epochSeconds).atZone(ZoneId.systemDefault()))
}

/** The detail's name, as listed in the settings and labelling its value on the card. */
internal fun TorrentCardDetail.labelRes(): Int =
    when (this) {
        TorrentCardDetail.CATEGORY -> CommonR.string.card_detail_category
        TorrentCardDetail.TAGS -> CommonR.string.card_detail_tags
        TorrentCardDetail.REMAINING -> CommonR.string.card_detail_remaining
        TorrentCardDetail.ETA -> CommonR.string.card_detail_eta
        TorrentCardDetail.PEERS -> CommonR.string.card_detail_peers
        TorrentCardDetail.RATIO -> CommonR.string.card_detail_ratio
        TorrentCardDetail.UPLOADED -> CommonR.string.card_detail_uploaded
        TorrentCardDetail.DOWNLOADED -> CommonR.string.card_detail_downloaded
        TorrentCardDetail.SEEDING_TIME -> CommonR.string.card_detail_seeding_time
        TorrentCardDetail.ADDED_ON -> CommonR.string.card_detail_added_on
        TorrentCardDetail.COMPLETED_ON -> CommonR.string.card_detail_completed_on
        TorrentCardDetail.TRACKER -> CommonR.string.card_detail_tracker
        TorrentCardDetail.AVAILABILITY -> CommonR.string.card_detail_availability
    }
