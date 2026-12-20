package com.xyrospace.expensetracker.ui.navigation

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.PieChart
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.xyrospace.expensetracker.ui.home.HomeScreen
import com.xyrospace.expensetracker.ui.home.HomeViewModel
import com.xyrospace.expensetracker.ui.reports.ReportsScreen
import com.xyrospace.expensetracker.ui.settings.CategoriesScreen
import com.xyrospace.expensetracker.ui.settings.RecipientRulesScreen
import com.xyrospace.expensetracker.ui.settings.SettingsPage
import com.xyrospace.expensetracker.ui.settings.SettingsScreen
import com.xyrospace.expensetracker.ui.settings.SmsSendersScreen
import com.xyrospace.expensetracker.ui.settings.SubscriptionKeywordsScreen
import com.xyrospace.expensetracker.ui.transactions.TransactionDetailScreen
import com.xyrospace.expensetracker.ui.transactions.TransactionFormScreen
import com.xyrospace.expensetracker.ui.transactions.TransactionHistoryScreen
import kotlinx.coroutines.launch

private val destinations = listOf(
    AppDestination(Routes.HOME, "Home", Icons.Filled.Home),
    AppDestination(Routes.HISTORY, "History", Icons.Filled.History),
    AppDestination(Routes.ADD, "Add", Icons.Filled.Add),
    AppDestination(Routes.REPORTS, "Reports", Icons.Filled.PieChart),
    AppDestination(Routes.SETTINGS, "Settings", Icons.Filled.Settings),
)

@Composable
fun ExpenseTrackerApp(
    transactionToOpen: Long? = null,
    onTransactionOpened: () -> Unit = {},
) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route
    val homeViewModel: HomeViewModel = hiltViewModel()
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    val density = LocalDensity.current
    var barSpace by remember { mutableStateOf(0.dp) }

    fun openTab(route: String) {
        // Tapping the tab that is already open returns to its first screen.
        if (Routes.tabOf(currentRoute) == route && navController.popBackStack(route, inclusive = false)) return
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }

    Scaffold(
        snackbarHost = {
            // The scaffold already keeps it above the system bars, which the bar's height includes.
            val systemBars = with(density) { WindowInsets.navigationBars.getBottom(density).toDp() }
            SnackbarHost(
                snackbarHostState,
                Modifier.padding(bottom = (barSpace - systemBars).coerceAtLeast(0.dp)),
            )
        },
    ) { innerPadding ->
        val direction = LocalLayoutDirection.current
        Box(
            Modifier
                .fillMaxSize()
                .padding(
                    top = innerPadding.calculateTopPadding(),
                    start = innerPadding.calculateStartPadding(direction),
                    end = innerPadding.calculateEndPadding(direction),
                ),
        ) {
            CompositionLocalProvider(LocalBottomBarSpace provides barSpace) {
                Screens(
                    navController = navController,
                    homeViewModel = homeViewModel,
                    showMessage = { message -> scope.launch { snackbarHostState.showSnackbar(message) } },
                )
            }
            val background = MaterialTheme.colorScheme.background
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    // Screens fade out behind the bar instead of showing through below it.
                    .background(Brush.verticalGradient(0f to background.copy(alpha = 0f), 0.4f to background))
                    .onSizeChanged { barSpace = with(density) { it.height.toDp() } }
                    .navigationBarsPadding()
                    .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                FloatingNavigationBar(
                    destinations = destinations,
                    selectedRoute = Routes.tabOf(currentRoute),
                    onSelect = { openTab(it.route) },
                    modifier = Modifier.widthIn(max = 480.dp),
                )
            }
        }
        // Below the screens on purpose: the graph must exist before anything can be opened.
        LaunchedEffect(transactionToOpen) {
            if (transactionToOpen != null) {
                navController.navigate(Routes.transactionEdit(transactionToOpen))
                onTransactionOpened()
            }
        }
    }
}

@Composable
private fun Screens(
    navController: NavHostController,
    homeViewModel: HomeViewModel,
    showMessage: (String) -> Unit,
) {
    // A screen that is sliding away can still be tapped, and must not navigate a second time.
    fun NavBackStackEntry.ifOpen(action: () -> Unit) {
        if (navController.currentBackStackEntry == this) action()
    }

    NavHost(
        navController = navController,
        startDestination = Routes.HOME,
        modifier = Modifier.fillMaxSize(),
        enterTransition = { enter() },
        exitTransition = { exit() },
        popEnterTransition = { enter() },
        popExitTransition = { exit() },
    ) {
        composable(Routes.HOME) { entry ->
            HomeScreen(
                onViewAll = {
                    entry.ifOpen { navController.navigate(Routes.HISTORY) { launchSingleTop = true } }
                },
                viewModel = homeViewModel,
            )
        }
        composable(Routes.HISTORY) { entry ->
            TransactionHistoryScreen(
                onTransactionClick = { id ->
                    entry.ifOpen { navController.navigate(Routes.transactionDetail(id)) }
                },
            )
        }
        composable(Routes.ADD) {
            val navigateToHistory = {
                navController.navigate(Routes.HISTORY) {
                    popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                    launchSingleTop = true
                    restoreState = true
                }
            }
            TransactionFormScreen(
                onNavigateBack = navigateToHistory,
                onSaved = {
                    showMessage("Transaction saved")
                    navigateToHistory()
                },
            )
        }
        composable(
            route = Routes.TRANSACTION_DETAIL,
            arguments = listOf(navArgument("transactionId") { type = NavType.LongType }),
        ) { entry ->
            TransactionDetailScreen(
                onNavigateBack = { entry.ifOpen { navController.popBackStack() } },
                onEdit = { id -> entry.ifOpen { navController.navigate(Routes.transactionEdit(id)) } },
                onDeleted = {
                    showMessage("Transaction deleted")
                    navController.returnToHistory()
                },
            )
        }
        composable(
            route = Routes.TRANSACTION_EDIT,
            arguments = listOf(navArgument("transactionId") { type = NavType.LongType }),
        ) { entry ->
            TransactionFormScreen(
                onNavigateBack = { entry.ifOpen { navController.popBackStack() } },
                onSaved = {
                    showMessage("Changes saved")
                    entry.ifOpen { navController.popBackStack() }
                },
            )
        }
        composable(Routes.REPORTS) {
            ReportsScreen()
        }
        composable(Routes.SETTINGS) { entry ->
            SettingsScreen(
                onOpenPage = { page ->
                    val route = when (page) {
                        SettingsPage.CATEGORIES -> Routes.CATEGORIES
                        SettingsPage.SENDERS -> Routes.SENDERS
                        SettingsPage.RULES -> Routes.RULES
                        SettingsPage.KEYWORDS -> Routes.KEYWORDS
                    }
                    entry.ifOpen { navController.navigate(route) { launchSingleTop = true } }
                },
            )
        }
        composable(Routes.CATEGORIES) { entry ->
            CategoriesScreen(onNavigateBack = { entry.ifOpen { navController.popBackStack() } })
        }
        composable(Routes.SENDERS) { entry ->
            SmsSendersScreen(onNavigateBack = { entry.ifOpen { navController.popBackStack() } })
        }
        composable(Routes.RULES) { entry ->
            RecipientRulesScreen(onNavigateBack = { entry.ifOpen { navController.popBackStack() } })
        }
        composable(Routes.KEYWORDS) { entry ->
            SubscriptionKeywordsScreen(onNavigateBack = { entry.ifOpen { navController.popBackStack() } })
        }
    }
}

private const val TRANSITION_MILLIS = 300

private typealias ScreenChange = AnimatedContentTransitionScope<NavBackStackEntry>

/** Both screens move the same way: left when going forward, right when going back. */
private fun ScreenChange.direction() =
    if (Routes.isForward(initialState.destination.route, targetState.destination.route)) {
        AnimatedContentTransitionScope.SlideDirection.Start
    } else {
        AnimatedContentTransitionScope.SlideDirection.End
    }

private fun ScreenChange.enter() =
    slideIntoContainer(direction(), tween(TRANSITION_MILLIS)) + fadeIn(tween(TRANSITION_MILLIS))

private fun ScreenChange.exit() =
    slideOutOfContainer(direction(), tween(TRANSITION_MILLIS)) + fadeOut(tween(TRANSITION_MILLIS))

private fun NavHostController.returnToHistory() {
    if (!popBackStack(Routes.HISTORY, inclusive = false)) {
        navigate(Routes.HISTORY) { launchSingleTop = true }
    }
}
