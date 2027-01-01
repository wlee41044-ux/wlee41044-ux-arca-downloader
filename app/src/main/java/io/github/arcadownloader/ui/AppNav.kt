package io.github.arcadownloader.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.arcadownloader.viewer.BookReader
import io.github.arcadownloader.viewer.DiscPlayer
import io.github.arcadownloader.viewer.ViewerViewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.navArgument
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp

object Routes {
    const val HOME = "home"
    const val SETTINGS = "settings"
    const val ACCOUNTS = "accounts"
    const val TERABOX_LOGIN = "terabox-login"
    const val ARCA_LOGIN = "arca-login"
    const val REVIEW = "review/{postId}"
    fun review(postId: Long) = "review/$postId"
    const val ARCHIVE = "archive/{archiveId}"
    fun archive(id: Long) = "archive/$id"
    const val READ = "read/{archiveId}"
    fun read(id: Long) = "read/$id"
    const val DISC = "disc/{archiveId}"
    fun disc(id: Long) = "disc/$id"
    const val SITE = "site?url={url}"
    fun site(url: String) = "site?url=" + android.net.Uri.encode(url)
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

    val entry by nav.currentBackStackEntryAsState()
    androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.fillMaxSize()) {
    NavHost(navController = nav, startDestination = Routes.HOME) {
        composable(Routes.HOME) {
            HomeScreen(
                vm,
                archiveVm,
                onOpenSettings = { nav.navigate(Routes.SETTINGS) },
                onOpenReview = { nav.navigate(Routes.review(it)) },
                onOpenArchive = { nav.navigate(Routes.archive(it)) },
                onReadArchive = { nav.navigate(Routes.read(it)) },
                onPlayArchive = { nav.navigate(Routes.disc(it)) },
                onOpenSite = { nav.navigate(Routes.site(it)) },
            )
        }
        composable(
            Routes.SITE,
            arguments = listOf(navArgument("url") { type = NavType.StringType; defaultValue = "" }),
        ) { entry ->
            SiteDownloadScreen(entry.arguments?.getString("url").orEmpty(), onBack = { nav.popBackStack() })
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
            ArchiveDetailScreen(
                archiveVm,
                viewModel<ViewerViewModel>(),
                entry.arguments?.getLong("archiveId") ?: -1,
                onBack = { nav.popBackStack() },
                onOpenAccounts = { nav.navigate(Routes.ACCOUNTS) },
            )
        }
        composable(
            Routes.READ,
            arguments = listOf(navArgument("archiveId") { type = NavType.LongType }),
        ) { entry ->
            BookReader(
                archiveVm,
                viewModel<ViewerViewModel>(),
                entry.arguments?.getLong("archiveId") ?: -1,
                onClose = { nav.popBackStack() },
            )
        }
        composable(
            Routes.DISC,
            arguments = listOf(navArgument("archiveId") { type = NavType.LongType }),
        ) { entry ->
            DiscPlayer(
                archiveVm,
                viewModel<ViewerViewModel>(),
                entry.arguments?.getLong("archiveId") ?: -1,
                onClose = { nav.popBackStack() },
            )
        }
        composable(Routes.SETTINGS) {
            SettingsScreen(
                vm,
                onBack = { nav.popBackStack() },
                onOpenAccounts = { nav.navigate(Routes.ACCOUNTS) },
                onTeraBoxLogin = { nav.navigate(Routes.TERABOX_LOGIN) },
                onArcaLogin = { nav.navigate(Routes.ARCA_LOGIN) },
            )
        }
        composable(Routes.TERABOX_LOGIN) {
            TeraBoxLoginScreen(onDone = { if (nav.currentDestination?.route == Routes.TERABOX_LOGIN) nav.popBackStack() })
        }
        composable(Routes.ARCA_LOGIN) {
            ArcaLoginScreen(onDone = { if (nav.currentDestination?.route == Routes.ARCA_LOGIN) nav.popBackStack() })
        }
        composable(Routes.ACCOUNTS) {
            AccountsScreen(onBack = { nav.popBackStack() })
        }
    }

    UpdateDialogHost(vm)
    // 사이트 탭이 열려 있으면 다른 화면 아래에 막대 (누르면 그 탭으로)
    if (entry?.destination?.route == Routes.HOME || entry?.destination?.route == Routes.REVIEW) {
        SiteTabBar(
            onOpen = { nav.navigate(Routes.site("")) { launchSingleTop = true } },
            modifier = androidx.compose.ui.Modifier.align(androidx.compose.ui.Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 64.dp),
        )
    }
    }
}

