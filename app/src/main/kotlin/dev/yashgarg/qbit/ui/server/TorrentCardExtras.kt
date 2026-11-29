package dev.yashgarg.qbit.ui.server

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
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

/**
 * The chosen extra details as "label: value" items under the card's speeds. An item never breaks
 * across lines; in compact mode they're cut to one line.
 */
@Composable
internal fun TorrentCardExtras(
    torrent: Torrent,
    details: Set<TorrentCardDetail>,
    compact: Boolean,
) {
    val extras = cardExtras(torrent, details)
    if (extras.isEmpty()) return
    val texts = extras.map { extraText(torrent, it).replace(' ', '\u00A0') }
    Text(
        texts.joinToString("\u00A0· "),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = if (compact) 1 else Int.MAX_VALUE,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.padding(top = if (compact) 4.dp else 8.dp),
    )
}

@Composable
private fun extraText(torrent: Torrent, detail: TorrentCardDetail): String {
    if (detail == TorrentCardDetail.PEERS) {
        return stringResource(
            CommonR.string.torrent_card_peers_value,
            torrent.connectedSeeds,
            torrent.seedsInSwarm,
            torrent.connectedLeechers,
            torrent.leechersInSwarm,
        )
    }
    val value =
        when (detail) {
            TorrentCardDetail.RATIO ->
                if (torrent.ratio >= MAX_RATIO) "∞"
                else String.format(Locale.ROOT, "%.2f", torrent.ratio).isolateLtr()
            TorrentCardDetail.UPLOADED -> torrent.uploaded.toHumanReadable()
            TorrentCardDetail.DOWNLOADED -> torrent.downloaded.toLong().toHumanReadable()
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
    return stringResource(
        CommonR.string.torrent_card_detail_value,
        stringResource(detail.labelRes()),
        value,
    )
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
