package dev.yashgarg.qbit.ui.navigation

import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.RssFeed
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import dev.yashgarg.qbit.common.R as CommonR
import dev.yashgarg.qbit.ui.config.ConfigScreen
import dev.yashgarg.qbit.ui.home.HomeScreen
import dev.yashgarg.qbit.ui.rss.RssArticlesScreen
import dev.yashgarg.qbit.ui.rss.RssRuleEditorScreen
import dev.yashgarg.qbit.ui.rss.RssScreen
import dev.yashgarg.qbit.ui.search.SearchScreen
import dev.yashgarg.qbit.ui.search.plugins.SearchPluginsScreen
import dev.yashgarg.qbit.ui.server.ServerOverviewScreen
import dev.yashgarg.qbit.ui.server.ServerScreen
import dev.yashgarg.qbit.ui.server.ServerViewModel
import dev.yashgarg.qbit.ui.serverlist.ServerListScreen
import dev.yashgarg.qbit.ui.settings.AppearanceSettingsScreen
import dev.yashgarg.qbit.ui.settings.BackupSettingsScreen
import dev.yashgarg.qbit.ui.settings.NotificationSettingsScreen
import dev.yashgarg.qbit.ui.settings.PrivacySettingsScreen
import dev.yashgarg.qbit.ui.settings.SettingsScreen
import dev.yashgarg.qbit.ui.settings.SettingsViewModel
import dev.yashgarg.qbit.ui.settings.SpeedLimitsScreen
import dev.yashgarg.qbit.ui.settings.SyncSettingsScreen
import dev.yashgarg.qbit.ui.settings.TorrentCardSettingsScreen
import dev.yashgarg.qbit.ui.torrent.TorrentDetailsScreen
import dev.yashgarg.qbit.ui.version.VersionScreen

/**
 * A Material3 [Scaffold]/[androidx.compose.material3.ModalDrawerSheet] with no `topBar`/`bottomBar`
 * of its own defaults to reserving [WindowInsets.safeDrawing]'s edge insets anyway - a real problem
 * whenever a sibling or parent component (the outer [QbitNavHost] Scaffold's own bottomBar, or a
 * screen's own topBar) already reserves that same edge, since the space then gets double-counted.
 * Use this to opt out of the redundant side(s); see each call site for which edge(s) actually need
 * it - zeroing an edge nothing else protects (e.g. a drawer's top inset) reintroduces a real gap.
 */
val NoWindowInsets = WindowInsets(0, 0, 0, 0)

/**
 * The app's Compose-navigation host. Every destination is a native composable; still-decoupled
 * callers (e.g. MainActivity, DialogFragments) drive navigation via [AppNavigator] rather than
 * reaching this [NavController] directly.
 */
@Composable
fun QbitNavHost(
    appNavigator: AppNavigator,
    onExitDoubleBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val navController = rememberNavController()

    androidx.compose.runtime.LaunchedEffect(navController) {
        // Caught (rather than left to propagate) so one bad command can't silently kill this
        // collector for the rest of the composition's lifetime - every later command would
        // otherwise go unprocessed with nothing in logcat to explain why.
        appNavigator.commands.collect { command ->
            try {
                navController.execute(command)
            } catch (e: Exception) {
                Log.e("QbitNavHost", "Failed to execute nav command: $command", e)
            }
        }
    }

    // Root back handling: NavHost pops the back stack automatically; only at an effective root do
    // we take over for the "press back twice to exit" behavior. HOME is the root on first run, and
    // Server once a server is configured (OpenServerAsRoot pops HOME). The RSS and Settings tabs
    // are pushed above Server rather than replacing it, so back there pops to the torrent list -
    // exiting from them would strand the user, and only Server is a genuine exit point.
    val backStackEntry by navController.currentBackStackEntryAsState()
    val route = backStackEntry?.destination?.route
    val topLevelRoutes = TOP_LEVEL_DESTINATIONS.map { it.route }.toSet()
    val atRoot = route == Routes.HOME || route == Routes.SERVER
    BackHandler(enabled = atRoot) { onExitDoubleBack() }

    // The NavHost default is a ~700ms crossfade, which feels sluggish. A quick fade-through
    // instead: the old screen fades out before the new one fades in, so the two never overlap.
    val fadeOutSpec = tween<Float>(durationMillis = FADE_THROUGH_MS)
    val fadeInSpec = tween<Float>(durationMillis = FADE_THROUGH_MS, delayMillis = FADE_THROUGH_MS)
    // The bar keeps showing the tab it was on while it animates away.
    var lastTopLevelRoute by rememberSaveable { mutableStateOf<String?>(null) }
    if (route in topLevelRoutes) SideEffect { lastTopLevelRoute = route }
    val barRoute = if (route in topLevelRoutes) route else lastTopLevelRoute
    Scaffold(
        modifier = modifier,
        // No topBar here - each destination's own nested Scaffold already handles the status-bar
        // inset via its own topBar. See NoWindowInsets kdoc.
        contentWindowInsets = NoWindowInsets,
        // Animated rather than toggled, so moving between a tab and a page opened from it neither
        // pops the bar in nor jumps the content by its height.
        bottomBar = {
            AnimatedVisibility(
                visible = route in topLevelRoutes,
                enter =
                    expandVertically(tween(FADE_THROUGH_MS * 2), expandFrom = Alignment.Top) +
                        fadeIn(fadeInSpec),
                exit =
                    shrinkVertically(tween(FADE_THROUGH_MS * 2), shrinkTowards = Alignment.Top) +
                        fadeOut(fadeOutSpec),
            ) {
                QbitBottomNavigationBar(navController, barRoute)
            }
        },
    ) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = Routes.HOME,
            modifier = Modifier.padding(innerPadding).consumeWindowInsets(innerPadding),
            enterTransition = { fadeIn(fadeInSpec) },
            exitTransition = { fadeOut(fadeOutSpec) },
            popEnterTransition = { fadeIn(fadeInSpec) },
            popExitTransition = { fadeOut(fadeOutSpec) },
            // Predictive back (the back gesture, and on Android 16 the back button too) otherwise
            // uses its own default, which shrinks the page away.
            predictivePopEnterTransition = { fadeIn(fadeInSpec) },
            predictivePopExitTransition = { fadeOut(fadeOutSpec) },
        ) {
            composable(Routes.HOME) { HomeScreen(appNavigator = appNavigator) }
            composable(Routes.SERVERS) { ServerListScreen(appNavigator = appNavigator) }
            composable(Routes.SERVER) { ServerScreen(appNavigator = appNavigator) }
            composable(Routes.SETTINGS) { SettingsScreen(appNavigator = appNavigator) }
            composable(Routes.VERSION) { VersionScreen(appNavigator = appNavigator) }
            composable(Routes.SERVER_OVERVIEW) { entry ->
                val selectedTab by
                    entry.savedStateHandle.getStateFlow(SERVER_TAB, 0).collectAsStateWithLifecycle()
                ServerOverviewScreen(
                    appNavigator = appNavigator,
                    selectedTab = selectedTab,
                    onTabSelected = { entry.savedStateHandle[SERVER_TAB] = it },
                    viewModel =
                        hiltViewModel<ServerViewModel>(
                            remember(entry) { navController.getBackStackEntry(Routes.SERVER) },
                        ),
                )
            }
            // Read the limits afresh for each visit rather than reusing an earlier page's values.
            composable(Routes.SPEED_LIMITS) { SpeedLimitsScreen(appNavigator = appNavigator) }
            composable(Routes.PRIVACY_SETTINGS) { entry ->
                PrivacySettingsScreen(
                    appNavigator = appNavigator,
                    viewModel = settingsViewModel(navController, entry),
                )
            }
            composable(Routes.NOTIFICATION_SETTINGS) { entry ->
                NotificationSettingsScreen(
                    appNavigator = appNavigator,
                    viewModel = settingsViewModel(navController, entry),
                )
            }
            composable(Routes.APPEARANCE_SETTINGS) { entry ->
                AppearanceSettingsScreen(
                    appNavigator = appNavigator,
                    viewModel = settingsViewModel(navController, entry),
                )
            }
            composable(Routes.TORRENT_CARD_SETTINGS) { entry ->
                TorrentCardSettingsScreen(
                    appNavigator = appNavigator,
                    viewModel = settingsViewModel(navController, entry),
                )
            }
            composable(Routes.SYNC_SETTINGS) { entry ->
                SyncSettingsScreen(
                    appNavigator = appNavigator,
                    viewModel = settingsViewModel(navController, entry),
                )
            }
            composable(Routes.BACKUP_SETTINGS) { BackupSettingsScreen(appNavigator = appNavigator) }
            composable(Routes.RSS) { RssScreen(appNavigator = appNavigator) }
            composable(Routes.SEARCH) { SearchScreen(appNavigator = appNavigator) }
            composable(Routes.SEARCH_PLUGINS) { SearchPluginsScreen(appNavigator = appNavigator) }

            composable(
                route = Routes.RSS_ARTICLES_PATTERN,
                arguments =
                    listOf(navArgument(Routes.ARG_RSS_ITEM_PATH) { type = NavType.StringType }),
            ) {
                // itemPath reaches RssViewModel via the destination's SavedStateHandle.
                RssArticlesScreen(appNavigator = appNavigator)
            }

            composable(
                route = Routes.RSS_RULE_EDITOR_PATTERN,
                arguments =
                    listOf(
                        navArgument(Routes.ARG_RSS_RULE_NAME) {
                            type = NavType.StringType
                            nullable = true
                            defaultValue = null
                        },
                    ),
            ) {
                // ruleName (null = new rule) reaches RssViewModel via the destination's
                // SavedStateHandle.
                RssRuleEditorScreen(appNavigator = appNavigator)
            }

            composable(
                route = Routes.CONFIG_PATTERN,
                arguments =
                    listOf(
                        navArgument(Routes.ARG_SERVER_ID) {
                            type = NavType.IntType
                            defaultValue = -1
                        },
                    ),
            ) {
                // serverId reaches ConfigViewModel via the destination's SavedStateHandle.
                ConfigScreen(appNavigator = appNavigator)
            }

            composable(
                route = Routes.TORRENT_DETAILS_PATTERN,
                arguments =
                    listOf(navArgument(Routes.ARG_TORRENT_HASH) { type = NavType.StringType }),
            ) {
                // torrentHash reaches TorrentDetailsViewModel via the destination's
                // SavedStateHandle.
                TorrentDetailsScreen(appNavigator = appNavigator)
            }
        }
    }
}

/**
 * The Settings screen's view model, shared with the pages for this app's own settings opened from
 * it. Falls back to the page's own if Settings isn't beneath it.
 */
@Composable
private fun settingsViewModel(navController: NavController, entry: NavBackStackEntry) =
    hiltViewModel<SettingsViewModel>(
        remember(entry) {
            runCatching { navController.getBackStackEntry(Routes.SETTINGS) }.getOrDefault(entry)
        },
    )

private const val FADE_THROUGH_MS = 90
private const val SERVER_TAB = "serverTab"

private data class TopLevelDestination(val route: String, val label: Int, val icon: ImageVector)

private val TOP_LEVEL_DESTINATIONS =
    listOf(
        TopLevelDestination(
            Routes.SERVER,
            CommonR.string.torrents_title,
            Icons.AutoMirrored.Filled.List,
        ),
        TopLevelDestination(Routes.RSS, CommonR.string.rss_title, Icons.Filled.RssFeed),
        TopLevelDestination(
            Routes.SERVER_OVERVIEW,
            CommonR.string.server_destination_label,
            Icons.Filled.Storage,
        ),
        TopLevelDestination(Routes.SETTINGS, CommonR.string.settings_label, Icons.Filled.Settings),
    )

@Composable
private fun QbitBottomNavigationBar(navController: NavController, currentRoute: String?) {
    NavigationBar {
        TOP_LEVEL_DESTINATIONS.forEach { destination ->
            NavigationBarItem(
                selected = currentRoute == destination.route,
                onClick = {
                    navController.openTopLevel(destination.route)
                },
                icon = { Icon(destination.icon, contentDescription = null) },
                label = {
                    Text(
                        stringResource(destination.label),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
            )
        }
    }
}

private fun NavController.openTopLevel(route: String) {
    navigate(route) {
        popUpTo(Routes.SERVER) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}

private fun NavController.execute(command: NavCommand) {
    when (command) {
        is NavCommand.OpenConfig -> navigate(Routes.config(command.serverId))
        NavCommand.OpenServerAsRoot ->
            navigate(Routes.SERVER) {
                popUpTo(Routes.HOME) { inclusive = true }
                launchSingleTop = true
            }
        NavCommand.LeaveHome -> {
            if (runCatching { getBackStackEntry(Routes.HOME) }.isSuccess) {
                execute(NavCommand.OpenServerAsRoot)
            }
        }
        NavCommand.PopToServer -> {
            // popBackStack(SERVER, inclusive = false) returns false both when SERVER isn't in the
            // back stack AND when we're already sitting on it (nothing above it to pop) — the
            // latter must not fall through to navigate(SERVER), which would push a redundant new
            // instance and wipe out any state (e.g. an add-torrent dialog just opened by this same
            // intent) that the current instance holds.
            if (currentDestination?.route != Routes.SERVER) {
                if (!popBackStack(Routes.SERVER, inclusive = false)) navigate(Routes.SERVER)
            }
        }
        is NavCommand.OpenTorrent -> navigate(Routes.torrentDetails(command.hash))
        NavCommand.OpenServerList -> navigate(Routes.SERVERS)
        NavCommand.OpenVersion -> navigate(Routes.VERSION)
        NavCommand.OpenServerOverview -> {
            openTopLevel(Routes.SERVER_OVERVIEW)
            getBackStackEntry(Routes.SERVER_OVERVIEW).savedStateHandle[SERVER_TAB] = 0
        }
        NavCommand.OpenSpeedLimits -> navigate(Routes.SPEED_LIMITS)
        NavCommand.OpenPrivacySettings -> navigate(Routes.PRIVACY_SETTINGS)
        NavCommand.OpenNotificationSettings -> navigate(Routes.NOTIFICATION_SETTINGS)
        NavCommand.OpenAppearanceSettings -> navigate(Routes.APPEARANCE_SETTINGS)
        NavCommand.OpenTorrentCardSettings -> navigate(Routes.TORRENT_CARD_SETTINGS)
        NavCommand.OpenSyncSettings -> navigate(Routes.SYNC_SETTINGS)
        NavCommand.OpenBackupSettings -> navigate(Routes.BACKUP_SETTINGS)
        NavCommand.OpenSearch -> navigate(Routes.SEARCH)
        NavCommand.OpenSearchPlugins -> navigate(Routes.SEARCH_PLUGINS)
        NavCommand.OpenRss -> openTopLevel(Routes.RSS)
        is NavCommand.OpenRssArticles -> navigate(Routes.rssArticles(command.itemPath))
        is NavCommand.OpenRssRuleEditor -> navigate(Routes.rssRuleEditor(command.ruleName))
        NavCommand.Back -> {
            if (!navigateUp()) popBackStack()
        }
    }
}
