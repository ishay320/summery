package com.ishay.summery.ui.app

import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.ui.unit.dp
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.TaskAlt
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.util.Consumer
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import androidx.navigation.navDeepLink
import com.ishay.summery.R
import com.ishay.summery.ui.detail.DetailScreen
import com.ishay.summery.ui.library.LibraryScreen
import com.ishay.summery.ui.settings.SettingsScreen
import com.ishay.summery.ui.tasks.TasksQuickAction
import com.ishay.summery.ui.tasks.TasksScreen
import kotlinx.coroutines.flow.StateFlow

object Routes {
    const val LIBRARY = "library"
    const val TASKS = "tasks"
    const val DETAIL = "detail/{id}"
    const val SETTINGS = "settings"
    const val ARG_ID = "id"

    fun detail(id: Long): String = "detail/$id"
}

private tailrec fun Context.findActivity(): ComponentActivity? = when (this) {
    is ComponentActivity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

@Composable
fun AppNavHost(
    quickAction: StateFlow<TasksQuickAction?>,
    onQuickActionHandled: () -> Unit,
    navController: NavHostController = rememberNavController(),
) {
    val activity = LocalContext.current.findActivity()

    // Notification taps arrive as onNewIntent (singleTop); NavController only reads the launch intent itself.
    DisposableEffect(navController, activity) {
        val listener = Consumer<Intent> { navController.handleDeepLink(it) }
        activity?.addOnNewIntentListener(listener)
        onDispose { activity?.removeOnNewIntentListener(listener) }
    }

    val pendingQuickAction by quickAction.collectAsStateWithLifecycle()
    LaunchedEffect(pendingQuickAction) {
        if (pendingQuickAction != null) navController.navigateToTab(Routes.TASKS)
    }

    val firstRun: FirstRunViewModel = hiltViewModel()
    val showFirstRun by firstRun.show.collectAsStateWithLifecycle()
    val route = navController.currentBackStackEntryAsState().value?.destination?.route

    Scaffold(
        // The bar pads itself for navigation insets; screens keep handling the status bar as before.
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        bottomBar = {
            if (route == Routes.LIBRARY || route == Routes.TASKS) {
                MainBottomBar(route = route, onSelect = navController::navigateToTab)
            }
        },
    ) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = Routes.LIBRARY,
            modifier = Modifier.padding(innerPadding).consumeWindowInsets(innerPadding),
        ) {
            composable(Routes.LIBRARY) {
                LibraryScreen(
                    onOpenRecording = { navController.navigate(Routes.detail(it)) },
                    onOpenSettings = { navController.navigate(Routes.SETTINGS) },
                )
            }
            composable(Routes.TASKS) {
                TasksScreen(
                    onOpenSettings = { navController.navigate(Routes.SETTINGS) },
                    quickAction = pendingQuickAction,
                    onQuickActionHandled = onQuickActionHandled,
                )
            }
            composable(
                route = Routes.DETAIL,
                arguments = listOf(navArgument(Routes.ARG_ID) { type = NavType.LongType }),
                deepLinks = listOf(navDeepLink { uriPattern = "summery://recording/{${Routes.ARG_ID}}" }),
            ) { entry ->
                val id = entry.arguments?.getLong(Routes.ARG_ID) ?: return@composable
                DetailScreen(
                    recordingId = id,
                    onBack = { navController.navigateUp() },
                    onOpenRecording = { navController.navigate(Routes.detail(it)) },
                )
            }
            composable(Routes.SETTINGS) {
                SettingsScreen(onBack = { navController.navigateUp() })
            }
        }
    }

    if (showFirstRun && route == Routes.LIBRARY) {
        FirstRunSheet(onFinished = firstRun::finish)
    }
}

private fun NavHostController.navigateToTab(route: String) {
    navigate(route) {
        popUpTo(Routes.LIBRARY) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}

@Composable
private fun MainBottomBar(route: String?, onSelect: (String) -> Unit) {
    // Shorter than the 80dp default and without labels, to leave the height to the lists above. The height includes the system inset.
    val inset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    NavigationBar(modifier = Modifier.height(52.dp + inset)) {
        NavigationBarItem(
            selected = route == Routes.LIBRARY,
            onClick = { onSelect(Routes.LIBRARY) },
            icon = { Icon(Icons.AutoMirrored.Filled.List, contentDescription = stringResource(R.string.taskshell_nav_library)) },
        )
        NavigationBarItem(
            selected = route == Routes.TASKS,
            onClick = { onSelect(Routes.TASKS) },
            icon = { Icon(Icons.Filled.TaskAlt, contentDescription = stringResource(R.string.taskshell_nav_tasks)) },
        )
    }
}
