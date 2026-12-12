package io.github.arcadownloader.ui

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.windowInsetsPadding
import io.github.arcadownloader.download.Notifications

class MainActivity : ComponentActivity() {
    private val vm: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        vm.onAppStart()
        handleIntent(intent)
        setContent {
            AppTheme {
                // 가로 모드에서 카메라 구멍 쪽으로 화면이 들어가 버튼이 가려지지 않게 (재요청: 버튼을 못 누름)
                androidx.compose.foundation.layout.Box(
                    androidx.compose.ui.Modifier.fillMaxSize()
                        .background(androidx.compose.material3.MaterialTheme.colorScheme.background)
                        .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal)),
                ) { AppNav(vm) }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        if (intent?.getBooleanExtra(Notifications.EXTRA_SHOW_UPDATE, false) == true) {
            vm.showUpdateDialog.value = true
            intent.removeExtra(Notifications.EXTRA_SHOW_UPDATE)
        }
        intent?.getStringExtra(EXTRA_ROUTE)?.let {
            vm.pendingRoute.value = it
            intent.removeExtra(EXTRA_ROUTE)
        }
    }

    companion object {
        /** 알림에서 특정 화면으로 바로 열 때 쓰는 경로 */
        const val EXTRA_ROUTE = "route"
    }
}
