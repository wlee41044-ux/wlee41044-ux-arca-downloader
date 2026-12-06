package io.github.arcadownloader.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.navArgument
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController

object Routes {
    const val HOME = "home"
    const val SETTINGS = "settings"
    const val ACCOUNTS = "accounts"
    const val REVIEW = "review/{postId}"
    fun review(postId: Long) = "review/$postId"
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
            MainScreen(
                vm,
                onOpenSettings = { nav.navigate(Routes.SETTINGS) },
                onOpenReview = { nav.navigate(Routes.review(it)) },
            )
        }
        composable(
            Routes.REVIEW,
            arguments = listOf(navArgument("postId") { type = NavType.LongType }),
        ) { entry ->
            ReviewScreen(vm, entry.arguments?.getLong("postId") ?: -1, onBack = { nav.popBackStack() })
        }
        composable(Routes.SETTINGS) {
            SettingsScreen(vm, onBack = { nav.popBackStack() }, onOpenAccounts = { nav.navigate(Routes.ACCOUNTS) })
        }
        composable(Routes.ACCOUNTS) {
            AccountsScreen(onBack = { nav.popBackStack() })
        }
    }

    UpdateDialogHost(vm)
}
