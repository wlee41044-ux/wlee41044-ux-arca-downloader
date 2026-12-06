package io.github.arcadownloader.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController

object Routes {
    const val HOME = "home"
    const val SETTINGS = "settings"
}

@Composable
fun AppNav(vm: MainViewModel) {
    val nav = rememberNavController()
    val pending by vm.pendingRoute.collectAsStateWithLifecycle()
    LaunchedEffect(pending) {
        pending?.let { route ->
            vm.pendingRoute.value = null
            nav.navigate(route) { launchSingleTop = true }
        }
    }

    NavHost(navController = nav, startDestination = Routes.HOME) {
        composable(Routes.HOME) {
            MainScreen(vm, onOpenSettings = { nav.navigate(Routes.SETTINGS) })
        }
        composable(Routes.SETTINGS) {
            SettingsScreen(vm, onBack = { nav.popBackStack() })
        }
    }

    UpdateDialogHost(vm)
}
