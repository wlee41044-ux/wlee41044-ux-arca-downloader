package io.github.arcadownloader.ui

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import io.github.arcadownloader.download.Http
import io.github.arcadownloader.source.TeraBoxSession

/** 테라박스 로그인: 앱 안 웹뷰로 로그인하면 쿠키가 남아서 다운로드에 쓰인다 */
@SuppressLint("SetJavaScriptEnabled")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TeraBoxLoginScreen(onDone: () -> Unit) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("테라박스 로그인") },
                navigationIcon = { IconButton(onClick = onDone) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "뒤로") } },
                actions = { TextButton(onClick = onDone) { Text("완료") } },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            Text(
                "화면의 로그인 버튼을 눌러 이메일/비밀번호로 로그인해 주세요. 구글 로그인 버튼은 앱 안 화면에서 막혀 있을 수 있어요. 로그인되면 자동으로 닫혀요.",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.fillMaxWidth().padding(12.dp),
            )
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    WebView(ctx).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.userAgentString = Http.USER_AGENT
                        CookieManager.getInstance().setAcceptCookie(true)
                        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                        var done = false
                        webViewClient = object : WebViewClient() {
                            override fun onPageFinished(view: WebView, url: String?) {
                                CookieManager.getInstance().flush()
                                if (!done && TeraBoxSession.isLoggedIn()) {
                                    done = true
                                    Toast.makeText(ctx, "테라박스 로그인됨", Toast.LENGTH_SHORT).show()
                                    onDone()
                                }
                            }
                        }
                        loadUrl(TeraBoxSession.LOGIN_URL)
                    }
                },
                onRelease = { it.destroy() },
            )
        }
    }
}
