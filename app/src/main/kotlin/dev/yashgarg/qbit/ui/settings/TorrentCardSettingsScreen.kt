package dev.yashgarg.qbit.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.yashgarg.qbit.common.R as CommonR
import dev.yashgarg.qbit.data.models.TorrentCardDetail
import dev.yashgarg.qbit.ui.navigation.AppNavigator
import dev.yashgarg.qbit.ui.server.TorrentCardPreview
import dev.yashgarg.qbit.ui.server.labelRes

/** Which details every torrent card shows, with a sample card that follows the choices. */
@Composable
fun TorrentCardSettingsScreen(
    appNavigator: AppNavigator,
    viewModel: SettingsViewModel = hiltViewModel(),
) {
    val details by viewModel.torrentCardDetails.collectAsStateWithLifecycle()
    val compact by viewModel.compactTorrentList.collectAsStateWithLifecycle()
    val (mainDetails, extraDetails) = TorrentCardDetail.entries.partition { it.shownByDefault }

    SettingsSubScreen(
        title = stringResource(CommonR.string.torrent_card_details_label),
        appNavigator = appNavigator,
        actions = {
            TextButton(onClick = viewModel::resetTorrentCardDetails) {
                Text(stringResource(CommonR.string.torrent_card_details_reset))
            }
        },
        header = {
            Column(Modifier.background(MaterialTheme.colorScheme.surface)) {
                TorrentCardPreview(
                    details,
                    compact,
                    Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
                HorizontalDivider(Modifier.padding(top = 8.dp))
            }
        },
    ) {
        SectionHeader(stringResource(CommonR.string.torrent_card_details_main_section))
        mainDetails.forEach { DetailSwitch(it, details, viewModel) }
        SectionHeader(stringResource(CommonR.string.torrent_card_details_extra_section))
        if (compact) {
            Text(
                stringResource(CommonR.string.torrent_card_details_compact_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 24.dp, end = 24.dp, bottom = 8.dp),
            )
        }
        extraDetails.forEach { DetailSwitch(it, details, viewModel) }
    }
}

@Composable
private fun DetailSwitch(
    detail: TorrentCardDetail,
    details: Set<TorrentCardDetail>,
    viewModel: SettingsViewModel,
) {
    SwitchRow(
        title = stringResource(detail.labelRes()),
        checked = detail in details,
        onChange = { viewModel.setTorrentCardDetail(detail, it) },
    )
}
