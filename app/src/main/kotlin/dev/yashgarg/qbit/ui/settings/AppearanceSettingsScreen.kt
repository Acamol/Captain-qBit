package dev.yashgarg.qbit.ui.settings

import android.os.Build
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.os.LocaleListCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.yashgarg.qbit.common.R as CommonR
import dev.yashgarg.qbit.data.models.TorrentCardDetail
import dev.yashgarg.qbit.notifications.AppNotificationManager
import dev.yashgarg.qbit.ui.compose.AlertDialog
import dev.yashgarg.qbit.ui.compose.CheckboxRow
import dev.yashgarg.qbit.ui.compose.SelectableRow
import dev.yashgarg.qbit.ui.navigation.AppNavigator
import dev.yashgarg.qbit.ui.server.labelRes
import dev.yashgarg.qbit.utils.LocalizedContext

private val THEME_OPTIONS =
    listOf(
        AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM to CommonR.string.theme_system_default,
        AppCompatDelegate.MODE_NIGHT_NO to CommonR.string.theme_light,
        AppCompatDelegate.MODE_NIGHT_YES to CommonR.string.theme_dark,
    )

@Composable
private fun themeLabel(mode: Int): String =
    stringResource(
        THEME_OPTIONS.firstOrNull { it.first == mode }?.second
            ?: CommonR.string.theme_system_default,
    )

// Per-app language: "" is the system-default locale list. Add a language's tag + label here (and
// to res/xml/locale_config.xml) as translations land.
private val LANGUAGE_OPTIONS =
    listOf(
        "" to CommonR.string.theme_system_default,
        "en" to CommonR.string.language_english,
        "he" to CommonR.string.language_hebrew,
        "ru" to CommonR.string.language_russian,
    )

@Composable
private fun languageLabel(tag: String): String =
    stringResource(
        LANGUAGE_OPTIONS.firstOrNull { it.first == tag }?.second
            ?: CommonR.string.theme_system_default,
    )

@Composable
fun AppearanceSettingsScreen(
    appNavigator: AppNavigator,
    viewModel: SettingsViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val themeMode by viewModel.themeMode.collectAsStateWithLifecycle()
    val dynamicColors by viewModel.dynamicColors.collectAsStateWithLifecycle()
    val compactTorrentList by viewModel.compactTorrentList.collectAsStateWithLifecycle()
    val showServerOverview by viewModel.showServerOverview.collectAsStateWithLifecycle()
    val torrentCardDetails by viewModel.torrentCardDetails.collectAsStateWithLifecycle()

    var showThemeDialog by remember { mutableStateOf(false) }
    var showCardDetailsDialog by remember { mutableStateOf(false) }
    var showLanguageDialog by remember { mutableStateOf(false) }
    // Seeded from the live locale rather than the preference: on API 33+ the two can diverge
    // if the language was changed from the system's per-app language screen.
    var currentLanguageTag by remember {
        mutableStateOf(AppCompatDelegate.getApplicationLocales().toLanguageTags())
    }

    SettingsSubScreen(stringResource(CommonR.string.appearance_section_title), appNavigator) {
        SwitchRow(
            title = stringResource(CommonR.string.compact_torrent_list_label),
            checked = compactTorrentList,
            subtitle = stringResource(CommonR.string.compact_torrent_list_subtitle),
            onChange = viewModel::setCompactTorrentList,
        )
        SwitchRow(
            title = stringResource(CommonR.string.show_server_overview_label),
            checked = showServerOverview,
            subtitle = stringResource(CommonR.string.show_server_overview_subtitle),
            onChange = viewModel::setShowServerOverview,
        )
        val cardDetailLabels =
            TorrentCardDetail.entries.associateWith { stringResource(it.labelRes()) }
        ClickableRow(
            title = stringResource(CommonR.string.torrent_card_details_label),
            subtitle =
                TorrentCardDetail.entries
                    .filter { it in torrentCardDetails }
                    .joinToString(", ") { cardDetailLabels.getValue(it) }
                    .ifEmpty { stringResource(CommonR.string.torrent_card_details_none) },
            onClick = { showCardDetailsDialog = true },
        )
        ClickableRow(
            title = stringResource(CommonR.string.theme_label),
            subtitle = themeLabel(themeMode),
            onClick = { showThemeDialog = true },
        )
        ClickableRow(
            title = stringResource(CommonR.string.language_label),
            subtitle = languageLabel(currentLanguageTag),
            onClick = { showLanguageDialog = true },
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            SwitchRow(
                stringResource(CommonR.string.dynamic_colors_label),
                dynamicColors,
                subtitle = stringResource(CommonR.string.dynamic_colors_subtitle),
            ) {
                viewModel.setDynamicColors(it)
            }
        }
    }

    if (showCardDetailsDialog) {
        AlertDialog(
            onDismissRequest = { showCardDetailsDialog = false },
            title = { Text(stringResource(CommonR.string.torrent_card_details_label)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    TorrentCardDetail.entries.forEach { detail ->
                        CheckboxRow(
                            label = stringResource(detail.labelRes()),
                            checked = detail in torrentCardDetails,
                            onCheckedChange = { viewModel.setTorrentCardDetail(detail, it) },
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showCardDetailsDialog = false }) {
                    Text(stringResource(CommonR.string.ok))
                }
            },
            dismissButton = {
                TextButton(onClick = viewModel::resetTorrentCardDetails) {
                    Text(stringResource(CommonR.string.torrent_card_details_reset))
                }
            },
        )
    }

    if (showThemeDialog) {
        AlertDialog(
            onDismissRequest = { showThemeDialog = false },
            title = { Text(stringResource(CommonR.string.theme_label)) },
            text = {
                Column(Modifier.selectableGroup()) {
                    THEME_OPTIONS.forEach { (mode, labelRes) ->
                        SelectableRow(
                            label = stringResource(labelRes),
                            selected = themeMode == mode,
                            onClick = {
                                viewModel.setThemeMode(mode)
                                showThemeDialog = false
                            },
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showThemeDialog = false }) {
                    Text(stringResource(CommonR.string.cancel))
                }
            },
        )
    }

    if (showLanguageDialog) {
        val selectLanguage: (String) -> Unit = { tag ->
            // Applied here rather than left to MainActivity's observer, so this works even when the
            // stored tag is stale - on API 33+ the system's own per-app language screen can change
            // the locale without this app knowing. The preference is what makes the choice survive
            // a cold start below API 33, where setApplicationLocales keeps it in memory only.
            AppCompatDelegate.setApplicationLocales(
                if (tag.isEmpty()) LocaleListCompat.getEmptyLocaleList()
                else LocaleListCompat.forLanguageTags(tag),
            )
            viewModel.setLanguageTag(tag)
            // Android caches channel names from creation time, so a new locale alone won't
            // retranslate them. Recreating with the same ids updates the names in place.
            AppNotificationManager.createNotificationChannel(LocalizedContext.of(context))
            currentLanguageTag = tag
            showLanguageDialog = false
        }
        AlertDialog(
            onDismissRequest = { showLanguageDialog = false },
            title = { Text(stringResource(CommonR.string.language_label)) },
            text = {
                Column(Modifier.selectableGroup()) {
                    LANGUAGE_OPTIONS.forEach { (tag, labelRes) ->
                        SelectableRow(
                            label = stringResource(labelRes),
                            selected = currentLanguageTag == tag,
                            onClick = { selectLanguage(tag) },
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showLanguageDialog = false }) {
                    Text(stringResource(CommonR.string.cancel))
                }
            },
        )
    }
}
