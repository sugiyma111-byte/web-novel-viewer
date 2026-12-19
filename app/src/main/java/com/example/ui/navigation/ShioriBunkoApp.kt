package com.example.ui.navigation

import android.net.Uri
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.AutoStories
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.example.data.ai.AiApiSettings
import com.example.di.AppContainer
import com.example.ui.browser.BrowserScreen
import com.example.ui.browser.BrowserViewModel
import com.example.ui.detail.NovelDetailScreen
import com.example.ui.detail.NovelDetailViewModel
import com.example.ui.library.LibraryScreen
import com.example.ui.library.LibraryViewModel
import com.example.ui.reader.ReaderScreen
import com.example.ui.reader.ReaderViewModel
import com.example.ui.recommend.RecommendationScreen
import com.example.ui.recommend.RecommendationViewModel
import com.example.ui.settings.SettingsScreen
import com.example.ui.settings.SettingsViewModel

object Routes {
    const val LIBRARY = "library"
    const val RECOMMEND = "recommend"
    const val BROWSER = "browser"
    const val SETTINGS = "settings"
    const val DETAIL = "detail/{novelId}"
    const val READER = "reader/{novelId}/{episodeNumber}"

    fun detail(novelId: Long): String = "detail/$novelId"
    fun reader(novelId: Long, episodeNumber: Int): String = "reader/$novelId/$episodeNumber"
}

private data class TopLevelTab(
    val route: String,
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector
)

private val baseTopLevelTabs = listOf(
    TopLevelTab(Routes.LIBRARY, "本棚", Icons.Rounded.AutoStories, Icons.Outlined.AutoStories),
    TopLevelTab(Routes.BROWSER, "探す", Icons.Rounded.Explore, Icons.Outlined.Explore),
    TopLevelTab(Routes.SETTINGS, "設定", Icons.Rounded.Settings, Icons.Outlined.Settings)
)

private val recommendTopLevelTab = TopLevelTab(
    Routes.RECOMMEND,
    "おすすめ",
    Icons.Rounded.AutoAwesome,
    Icons.Outlined.AutoAwesome
)

@Composable
fun ShioriBunkoApp(
    container: AppContainer,
    sharedText: String?,
    onSharedTextConsumed: () -> Unit,
    notificationTargetNovelId: Long? = null,
    openLibraryFromNotification: Boolean = false,
    onNotificationTargetConsumed: () -> Unit = {}
) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route

    val aiSettings by container.aiSettingsRepository.settingsFlow
        .collectAsStateWithLifecycle(initialValue = AiApiSettings())
    val isAiFeatureEnabled = aiSettings.isFeatureEnabled
    val visibleTopLevelTabs = if (isAiFeatureEnabled) {
        listOf(
            baseTopLevelTabs[0],
            recommendTopLevelTab,
            baseTopLevelTabs[1],
            baseTopLevelTabs[2]
        )
    } else {
        baseTopLevelTabs
    }

    val libraryViewModel: LibraryViewModel = viewModel(
        factory = LibraryViewModel.factory(container.novelRepository)
    )
    val recommendationViewModel: RecommendationViewModel = viewModel(
        factory = RecommendationViewModel.factory(
            novelRepository = container.novelRepository,
            recommendationRepository = container.recommendationRepository
        )
    )
    val browserViewModel: BrowserViewModel = viewModel(
        factory = BrowserViewModel.factory(container.novelRepository)
    )
    val settingsViewModel: SettingsViewModel = viewModel(
        factory = SettingsViewModel.factory(
            novelRepository = container.novelRepository,
            preferencesRepository = container.preferencesRepository,
            aiSettingsRepository = container.aiSettingsRepository,
            recommendationRepository = container.recommendationRepository,
            updateNotificationSettingsRepository = container.updateNotificationSettingsRepository,
            onSyncUpdateSchedule = container::syncUpdateCheckSchedule,
            onShowUpdatesNotification = container::showUpdatesNotification
        )
    )

    var browserTargetUrl by rememberSaveable { mutableStateOf<String?>(null) }
    var browserNavTrigger by rememberSaveable { mutableIntStateOf(0) }
    var focusAiSettingsToken by rememberSaveable { mutableIntStateOf(0) }

    // If AI feature is turned off while on the Recommend route, return safely to Library
    LaunchedEffect(isAiFeatureEnabled, currentRoute) {
        if (!isAiFeatureEnabled && currentRoute == Routes.RECOMMEND) {
            navController.navigate(Routes.LIBRARY) {
                popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                launchSingleTop = true
                restoreState = true
            }
        }
    }

    LaunchedEffect(sharedText) {
        if (!sharedText.isNullOrBlank()) {
            libraryViewModel.onSharedTextReceived(sharedText)
            onSharedTextConsumed()
            navController.navigate(Routes.LIBRARY) {
                popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                launchSingleTop = true
                restoreState = true
            }
        }
    }

    LaunchedEffect(notificationTargetNovelId, openLibraryFromNotification) {
        if (notificationTargetNovelId != null && notificationTargetNovelId > 0L) {
            onNotificationTargetConsumed()
            navController.navigate(Routes.detail(notificationTargetNovelId)) {
                launchSingleTop = true
            }
        } else if (openLibraryFromNotification) {
            onNotificationTargetConsumed()
            navController.navigate(Routes.LIBRARY) {
                popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                launchSingleTop = true
                restoreState = true
            }
        }
    }

    val showTopLevelNavigation = currentRoute == Routes.LIBRARY ||
        (isAiFeatureEnabled && currentRoute == Routes.RECOMMEND) ||
        currentRoute == Routes.BROWSER ||
        currentRoute == Routes.SETTINGS

    fun navigateToTab(route: String) {
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    fun openUrlInBrowser(url: String) {
        browserTargetUrl = url
        browserNavTrigger++
        navigateToTab(Routes.BROWSER)
    }

    fun openAiSettings() {
        focusAiSettingsToken++
        navigateToTab(Routes.SETTINGS)
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useNavigationRail = maxWidth >= 600.dp

        if (useNavigationRail) {
            Row(modifier = Modifier.fillMaxSize()) {
                if (showTopLevelNavigation) {
                    NavigationRail(
                        containerColor = MaterialTheme.colorScheme.surface
                    ) {
                        visibleTopLevelTabs.forEach { tab ->
                            val selected = currentRoute == tab.route
                            NavigationRailItem(
                                selected = selected,
                                onClick = { navigateToTab(tab.route) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = tab.label
                                    )
                                },
                                label = { Text(tab.label) },
                                modifier = Modifier.testTag("nav_tab_${tab.route}")
                            )
                        }
                    }
                }
                ShioriNavHost(
                    navController = navController,
                    container = container,
                    libraryViewModel = libraryViewModel,
                    recommendationViewModel = recommendationViewModel,
                    browserViewModel = browserViewModel,
                    settingsViewModel = settingsViewModel,
                    browserTargetUrl = browserTargetUrl,
                    browserNavTrigger = browserNavTrigger,
                    focusAiSettingsToken = focusAiSettingsToken,
                    onOpenBrowser = { navigateToTab(Routes.BROWSER) },
                    onOpenUrlInBrowser = ::openUrlInBrowser,
                    onOpenAiSettings = ::openAiSettings,
                    modifier = Modifier.weight(1f)
                )
            }
        } else {
            Scaffold(
                containerColor = MaterialTheme.colorScheme.background,
                contentWindowInsets = WindowInsets(0, 0, 0, 0),
                bottomBar = {
                    if (showTopLevelNavigation) {
                        NavigationBar(
                            containerColor = MaterialTheme.colorScheme.surface,
                            tonalElevation = 2.dp
                        ) {
                            visibleTopLevelTabs.forEach { tab ->
                                val selected = currentRoute == tab.route
                                NavigationBarItem(
                                    selected = selected,
                                    onClick = { navigateToTab(tab.route) },
                                    icon = {
                                        Icon(
                                            imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                            contentDescription = tab.label
                                        )
                                    },
                                    label = { Text(tab.label) },
                                    modifier = Modifier.testTag("nav_tab_${tab.route}")
                                )
                            }
                        }
                    }
                }
            ) { innerPadding ->
                ShioriNavHost(
                    navController = navController,
                    container = container,
                    libraryViewModel = libraryViewModel,
                    recommendationViewModel = recommendationViewModel,
                    browserViewModel = browserViewModel,
                    settingsViewModel = settingsViewModel,
                    browserTargetUrl = browserTargetUrl,
                    browserNavTrigger = browserNavTrigger,
                    focusAiSettingsToken = focusAiSettingsToken,
                    onOpenBrowser = { navigateToTab(Routes.BROWSER) },
                    onOpenUrlInBrowser = ::openUrlInBrowser,
                    onOpenAiSettings = ::openAiSettings,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                )
            }
        }
    }
}

@Composable
private fun ShioriNavHost(
    navController: androidx.navigation.NavHostController,
    container: AppContainer,
    libraryViewModel: LibraryViewModel,
    recommendationViewModel: RecommendationViewModel,
    browserViewModel: BrowserViewModel,
    settingsViewModel: SettingsViewModel,
    browserTargetUrl: String?,
    browserNavTrigger: Int,
    focusAiSettingsToken: Int,
    onOpenBrowser: () -> Unit,
    onOpenUrlInBrowser: (String) -> Unit,
    onOpenAiSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    NavHost(
        navController = navController,
        startDestination = Routes.LIBRARY,
        modifier = modifier
    ) {
        composable(Routes.LIBRARY) {
            LibraryScreen(
                viewModel = libraryViewModel,
                onOpenNovelDetail = { novelId ->
                    navController.navigate(Routes.detail(novelId))
                },
                onOpenReader = { novelId, epNum ->
                    navController.navigate(Routes.reader(novelId, epNum))
                },
                onOpenBrowser = onOpenBrowser
            )
        }

        composable(Routes.RECOMMEND) {
            RecommendationScreen(
                viewModel = recommendationViewModel,
                onOpenAiSettings = onOpenAiSettings,
                onOpenUrlInBrowser = onOpenUrlInBrowser,
                onOpenNovelDetail = { novelId ->
                    navController.navigate(Routes.detail(novelId))
                }
            )
        }

        composable(Routes.BROWSER) {
            BrowserScreen(
                viewModel = browserViewModel,
                initialUrl = browserTargetUrl,
                navigationTrigger = browserNavTrigger,
                onOpenNovelDetail = { novelId ->
                    navController.navigate(Routes.detail(novelId))
                }
            )
        }

        composable(Routes.SETTINGS) {
            SettingsScreen(
                viewModel = settingsViewModel,
                focusAiSettingsToken = focusAiSettingsToken
            )
        }

        composable(
            route = Routes.DETAIL,
            arguments = listOf(navArgument("novelId") { type = NavType.LongType })
        ) { entry ->
            val novelId = entry.arguments?.getLong("novelId") ?: return@composable
            val detailViewModel: NovelDetailViewModel = viewModel(
                key = "detail_$novelId",
                factory = NovelDetailViewModel.factory(novelId, container.novelRepository)
            )
            NovelDetailScreen(
                viewModel = detailViewModel,
                onNavigateBack = { navController.popBackStack() },
                onOpenReader = { id, epNum ->
                    navController.navigate(Routes.reader(id, epNum))
                },
                onOpenInBrowser = onOpenUrlInBrowser
            )
        }

        composable(
            route = Routes.READER,
            arguments = listOf(
                navArgument("novelId") { type = NavType.LongType },
                navArgument("episodeNumber") { type = NavType.IntType }
            )
        ) { entry ->
            val novelId = entry.arguments?.getLong("novelId") ?: return@composable
            val episodeNumber = entry.arguments?.getInt("episodeNumber") ?: 1
            val readerViewModel: ReaderViewModel = viewModel(
                key = "reader_${novelId}_$episodeNumber",
                factory = ReaderViewModel.factory(
                    novelId = novelId,
                    episodeNumber = episodeNumber,
                    repository = container.novelRepository,
                    preferencesRepository = container.preferencesRepository
                )
            )
            ReaderScreen(
                viewModel = readerViewModel,
                onNavigateBack = { navController.popBackStack() },
                onOpenInBrowser = onOpenUrlInBrowser
            )
        }
    }
}
