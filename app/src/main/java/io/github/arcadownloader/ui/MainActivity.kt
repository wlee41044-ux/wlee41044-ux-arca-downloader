package io.github.arcadownloader.ui

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import io.github.arcadownloader.download.Notifications

class MainActivity : ComponentActivity() {
    private val vm: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        vm.onAppStart()
        handleIntent(intent)
        setContent {
            AppTheme { AppNav(vm) }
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
