package dev.yashgarg.qbit.ui.version

import android.content.Intent
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.yashgarg.qbit.BuildConfig
import dev.yashgarg.qbit.R
import dev.yashgarg.qbit.common.R as CommonR
import dev.yashgarg.qbit.ui.navigation.AppNavigator
import dev.yashgarg.qbit.ui.navigation.NavCommand
import dev.yashgarg.qbit.ui.whatsnew.ChangelogAssets
import dev.yashgarg.qbit.ui.whatsnew.WhatsNewDialog
import dev.yashgarg.qbit.utils.GitHubIssueLink

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VersionScreen(appNavigator: AppNavigator, viewModel: VersionViewModel = hiltViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(CommonR.string.about)) },
                navigationIcon = {
                    IconButton(onClick = { appNavigator.navigate(NavCommand.Back) }) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription =
                                stringResource(CommonR.string.content_description_back),
                        )
                    }
                },
            )
        },
    ) { padding ->
        AboutView(state, Modifier.padding(padding))
    }
}

@Composable
fun AboutView(state: VersionState, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val secondary = colorResource(R.color.grey)
    val accent = colorResource(R.color.md_theme_dark_seed)

    // Load this build's release notes once; the "What's New" link only appears when notes exist.
    var whatsNewEntries by remember { mutableStateOf<List<String>>(emptyList()) }
    var showWhatsNew by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        whatsNewEntries = ChangelogAssets.read(context, BuildConfig.VERSION_CODE)
    }

    fun open(url: String) = context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))

    Column(
        modifier = modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(16.dp))
        Image(
            painter = painterResource(R.mipmap.ic_launcher_foreground),
            contentDescription = null,
            modifier = Modifier.size(112.dp),
        )
        Text(
            text = stringResource(CommonR.string.app_name),
            style = TextStyle(fontSize = 24.sp, fontWeight = FontWeight.Bold),
        )
        Text(
            text =
                stringResource(
                    CommonR.string.version_name_code,
                    BuildConfig.VERSION_NAME,
                    BuildConfig.VERSION_CODE,
                ),
            modifier = Modifier.padding(top = 4.dp),
            style = TextStyle(fontSize = 14.sp, color = secondary),
        )

        if (!state.loading) {
            Spacer(Modifier.height(24.dp))
            state.serverVersion?.let {
                Text(
                    text = stringResource(CommonR.string.qbittorrent_version_label, it),
                    style = TextStyle(fontSize = 14.sp, color = secondary),
                )
            }
            state.apiVersion?.let {
                Text(
                    text = stringResource(CommonR.string.web_api_version_label, it),
                    modifier = Modifier.padding(top = 2.dp),
                    style = TextStyle(fontSize = 14.sp, color = secondary),
                )
            }
        }

        Spacer(Modifier.height(28.dp))
        Text(
            text = stringResource(CommonR.string.about_attribution_message),
            textAlign = TextAlign.Center,
            style = TextStyle(fontSize = 14.sp, color = secondary),
        )
        Text(
            text = stringResource(CommonR.string.translators_message),
            modifier = Modifier.padding(top = 4.dp),
            textAlign = TextAlign.Center,
            style = TextStyle(fontSize = 14.sp, color = secondary),
        )
        Text(
            text = stringResource(CommonR.string.license_message),
            modifier = Modifier.padding(top = 4.dp),
            textAlign = TextAlign.Center,
            style = TextStyle(fontSize = 14.sp, color = secondary),
        )

        Spacer(Modifier.height(24.dp))
        val linkStyle =
            TextStyle(fontSize = 16.sp, color = accent, fontWeight = FontWeight.SemiBold)
        if (whatsNewEntries.isNotEmpty()) {
            Text(
                text = stringResource(CommonR.string.whats_new_link_label),
                modifier = Modifier.padding(vertical = 8.dp).clickable { showWhatsNew = true },
                style = linkStyle,
            )
        }
        Text(
            text = stringResource(CommonR.string.source_code_link_label),
            modifier =
                Modifier.padding(vertical = 8.dp).clickable {
                    open("https://github.com/Acamol/Captain-qBit")
                },
            style = linkStyle,
        )
        Text(
            text = stringResource(CommonR.string.report_issue_link_label),
            modifier = Modifier.padding(vertical = 8.dp).clickable { open(GitHubIssueLink.url()) },
            style = linkStyle,
        )
        Text(
            text = stringResource(CommonR.string.support_kofi_link_label),
            modifier =
                Modifier.padding(vertical = 8.dp).clickable { open("https://ko-fi.com/acamol") },
            style = linkStyle,
        )
    }

    if (showWhatsNew) {
        WhatsNewDialog(
            versionName = BuildConfig.VERSION_NAME,
            entries = whatsNewEntries,
            onDismiss = { showWhatsNew = false },
        )
    }
}
