package io.github.arcadownloader.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.arcadownloader.drive.DriveApi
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
    const val ARCHIVE = "archive/{archiveId}"
    fun archive(id: Long) = "archive/$id"
}

@Composable
fun AppNav(vm: MainViewModel) {
    val nav = rememberNavController()
    val archiveVm: ArchiveViewModel = viewModel()
    val pending by vm.pendingRoute.collectAsStateWithLifecycle()
    LaunchedEffect(pending) {
        pending?.let { route ->
            vm.pendingRoute.value = null
            nav.navigate(route) { launchSingleTop = true }
        }
    }

    NavHost(navController = nav, startDestination = Routes.HOME) {
        composable(Routes.HOME) {
            HomeScreen(
                vm,
                archiveVm,
                onOpenSettings = { nav.navigate(Routes.SETTINGS) },
                onOpenReview = { nav.navigate(Routes.review(it)) },
                onOpenArchive = { nav.navigate(Routes.archive(it)) },
            )
        }
        composable(
            Routes.REVIEW,
            arguments = listOf(navArgument("postId") { type = NavType.LongType }),
        ) { entry ->
            ReviewScreen(vm, entry.arguments?.getLong("postId") ?: -1, onBack = { nav.popBackStack() })
        }
        composable(
            Routes.ARCHIVE,
            arguments = listOf(navArgument("archiveId") { type = NavType.LongType }),
        ) { entry ->
            val context = LocalContext.current
            ArchiveDetailScreen(
                archiveVm,
                entry.arguments?.getLong("archiveId") ?: -1,
                onBack = { nav.popBackStack() },
                onOpenAccounts = { nav.navigate(Routes.ACCOUNTS) },
                onOpenImage = { post, image ->
                    val id = image.driveFileId
                    if (id != null) openDriveUrl(context, DriveApi.fileUrl(id), post.accountEmail)
                    else if (post.driveFolderId != null) openDriveUrl(context, DriveApi.folderUrl(post.driveFolderId), post.accountEmail)
                },
            )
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
