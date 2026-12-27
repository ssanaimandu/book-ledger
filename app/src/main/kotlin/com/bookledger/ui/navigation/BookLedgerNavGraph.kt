package com.bookledger.ui.navigation

import android.net.Uri
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material.icons.automirrored.outlined.LibraryBooks
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.bookledger.di.AppContainer
import com.bookledger.di.BookLedgerViewModelFactory
import com.bookledger.ui.detail.BookDetailScreen
import com.bookledger.ui.detail.BookDetailViewModel
import com.bookledger.ui.editor.BookEditorScreen
import com.bookledger.ui.editor.BookEditorViewModel
import com.bookledger.ui.home.HomeScreen
import com.bookledger.ui.home.HomeViewModel
import com.bookledger.ui.scanner.ScannerScreen
import com.bookledger.ui.scanner.ScannerViewModel
import com.bookledger.ui.settings.SettingsScreen
import com.bookledger.ui.settings.SettingsViewModel
import com.bookledger.ui.stats.StatsScreen
import com.bookledger.ui.stats.StatsViewModel

private object Routes {
    const val HOME = "home"
    const val STATS = "stats"
    const val SETTINGS = "settings"
    const val SCANNER = "scanner"
    const val EDITOR = "editor?bookId={bookId}&isbn={isbn}"
    const val DETAIL = "detail/{bookId}"

    fun editor(bookId: Long? = null, isbn: String? = null): String {
        val params = buildList {
            if (bookId != null) add("bookId=$bookId")
            if (!isbn.isNullOrBlank()) add("isbn=${Uri.encode(isbn)}")
        }
        return if (params.isEmpty()) "editor" else "editor?${params.joinToString("&")}"
    }

    fun detail(bookId: Long): String = "detail/$bookId"
}

private data class TopTab(
    val route: String,
    val label: String,
    val icon: ImageVector
)

private val topTabs = listOf(
    TopTab(Routes.HOME, "서재", Icons.AutoMirrored.Outlined.LibraryBooks),
    TopTab(Routes.STATS, "통계", Icons.Outlined.BarChart),
    TopTab(Routes.SETTINGS, "설정", Icons.Outlined.Settings)
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BookLedgerAppRoot(appContainer: AppContainer) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route
    val isTopLevel = currentRoute in topTabs.map { it.route }
    val snackbarHostState = remember { SnackbarHostState() }

    Scaffold(
        topBar = {
            if (isTopLevel) {
                val title = when (currentRoute) {
                    Routes.HOME -> "BookLedger"
                    Routes.STATS -> "독서 통계"
                    Routes.SETTINGS -> "설정"
                    else -> "BookLedger"
                }
                TopAppBar(
                    title = {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.headlineMedium
                        )
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surface
                    )
                )
            }
        },
        bottomBar = {
            if (isTopLevel) {
                NavigationBar(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    tonalElevation = 0.dp
                ) {
                    topTabs.forEach { tab ->
                        NavigationBarItem(
                            selected = currentRoute == tab.route,
                            onClick = {
                                if (currentRoute != tab.route) {
                                    navController.navigate(tab.route) {
                                        popUpTo(Routes.HOME) { saveState = true }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                }
                            },
                            icon = { Icon(tab.icon, contentDescription = tab.label) },
                            label = { Text(tab.label, style = MaterialTheme.typography.labelMedium) }
                        )
                    }
                }
            }
        },
        floatingActionButton = {
            if (currentRoute == Routes.HOME) {
                FloatingActionButton(
                    onClick = { navController.navigate(Routes.SCANNER) },
                    shape = RoundedCornerShape(20.dp),
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                ) {
                    Icon(Icons.Outlined.Add, contentDescription = "도서 등록")
                }
            }
        },
        snackbarHost = {
            if (isTopLevel) SnackbarHost(snackbarHostState)
        }
    ) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = Routes.HOME,
            modifier = if (isTopLevel) Modifier.padding(innerPadding) else Modifier
        ) {
            composable(Routes.HOME) {
                val vm: HomeViewModel = viewModel(factory = BookLedgerViewModelFactory(appContainer))
                HomeScreen(
                    viewModel = vm,
                    snackbarHostState = snackbarHostState,
                    onBookClick = { bookId -> navController.navigate(Routes.detail(bookId)) },
                    onScanClick = { navController.navigate(Routes.SCANNER) },
                    onManualAddClick = { navController.navigate(Routes.editor()) }
                )
            }

            composable(Routes.STATS) {
                val vm: StatsViewModel = viewModel(factory = BookLedgerViewModelFactory(appContainer))
                StatsScreen(viewModel = vm)
            }

            composable(Routes.SETTINGS) {
                val vm: SettingsViewModel = viewModel(factory = BookLedgerViewModelFactory(appContainer))
                SettingsScreen(
                    viewModel = vm,
                    snackbarHostState = snackbarHostState
                )
            }

            composable(Routes.SCANNER) {
                val vm: ScannerViewModel = viewModel(factory = BookLedgerViewModelFactory(appContainer))
                ScannerScreen(
                    viewModel = vm,
                    onClose = { navController.popBackStack() },
                    onManualEntry = { isbn ->
                        navController.navigate(Routes.editor(isbn = isbn)) {
                            popUpTo(Routes.SCANNER) { inclusive = true }
                        }
                    },
                    onOpenDetail = { bookId ->
                        navController.navigate(Routes.detail(bookId)) {
                            popUpTo(Routes.SCANNER) { inclusive = true }
                        }
                    }
                )
            }

            composable(
                route = Routes.EDITOR,
                arguments = listOf(
                    navArgument("bookId") {
                        type = NavType.LongType
                        defaultValue = -1L
                    },
                    navArgument("isbn") {
                        type = NavType.StringType
                        nullable = true
                        defaultValue = null
                    }
                )
            ) { entry ->
                val rawBookId = entry.arguments?.getLong("bookId") ?: -1L
                val bookId = rawBookId.takeIf { it > 0L }
                val isbn = entry.arguments?.getString("isbn")
                val vm: BookEditorViewModel = viewModel(
                    factory = BookLedgerViewModelFactory(
                        container = appContainer,
                        bookId = bookId,
                        prefillIsbn = isbn
                    )
                )
                BookEditorScreen(
                    viewModel = vm,
                    onBack = { navController.popBackStack() },
                    onSaved = { savedBookId ->
                        if (bookId != null) {
                            navController.popBackStack()
                        } else {
                            navController.navigate(Routes.detail(savedBookId)) {
                                popUpTo(Routes.HOME) { inclusive = false }
                            }
                        }
                    },
                    onOpenExisting = { existingId ->
                        navController.navigate(Routes.detail(existingId)) {
                            popUpTo(Routes.HOME) { inclusive = false }
                        }
                    }
                )
            }

            composable(
                route = Routes.DETAIL,
                arguments = listOf(
                    navArgument("bookId") { type = NavType.LongType }
                )
            ) { entry ->
                val bookId = entry.arguments?.getLong("bookId") ?: return@composable
                val vm: BookDetailViewModel = viewModel(
                    factory = BookLedgerViewModelFactory(
                        container = appContainer,
                        bookId = bookId
                    )
                )
                BookDetailScreen(
                    viewModel = vm,
                    onBack = { navController.popBackStack() },
                    onEditBook = { id -> navController.navigate(Routes.editor(bookId = id)) }
                )
            }
        }
    }
}
