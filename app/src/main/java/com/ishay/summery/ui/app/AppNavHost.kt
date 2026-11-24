package com.ishay.summery.ui.app

import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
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
import com.ishay.summery.ui.detail.DetailScreen
import com.ishay.summery.ui.library.LibraryScreen
import com.ishay.summery.ui.settings.SettingsScreen

object Routes {
    const val LIBRARY = "library"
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
fun AppNavHost(navController: NavHostController = rememberNavController()) {
    val activity = LocalContext.current.findActivity()

    // Notification taps arrive as onNewIntent (singleTop); NavController only reads the launch intent itself.
    DisposableEffect(navController, activity) {
        val listener = Consumer<Intent> { navController.handleDeepLink(it) }
        activity?.addOnNewIntentListener(listener)
        onDispose { activity?.removeOnNewIntentListener(listener) }
    }

    NavHost(navController = navController, startDestination = Routes.LIBRARY) {
        composable(Routes.LIBRARY) {
            LibraryScreen(
                onOpenRecording = { navController.navigate(Routes.detail(it)) },
                onOpenSettings = { navController.navigate(Routes.SETTINGS) },
            )
        }
        composable(
            route = Routes.DETAIL,
            arguments = listOf(navArgument(Routes.ARG_ID) { type = NavType.LongType }),
            deepLinks = listOf(navDeepLink { uriPattern = "summery://recording/{${Routes.ARG_ID}}" }),
        ) { entry ->
            val id = entry.arguments?.getLong(Routes.ARG_ID) ?: return@composable
            DetailScreen(recordingId = id, onBack = { navController.navigateUp() })
        }
        composable(Routes.SETTINGS) {
            SettingsScreen(onBack = { navController.navigateUp() })
        }
    }

    val firstRun: FirstRunViewModel = hiltViewModel()
    val showFirstRun by firstRun.show.collectAsStateWithLifecycle()
    val route = navController.currentBackStackEntryAsState().value?.destination?.route
    if (showFirstRun && route == Routes.LIBRARY) {
        FirstRunSheet(onFinished = firstRun::finish)
    }
}
