package io.github.arcadownloader.ui

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.compose.BackHandler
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import io.github.arcadownloader.source.ArcaSession

/** 아카라이브 로그인: 앱 안 웹뷰로 로그인하면 쿠키가 남아서, 막힌 글(451)을 그 계정으로 연다 */
@SuppressLint("SetJavaScriptEnabled")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ArcaLoginScreen(onDone: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val app = context.applicationContext
    var web by remember { mutableStateOf<WebView?>(null) }
    var loggedIn by remember { mutableStateOf(ArcaSession.isLoggedIn(app)) }

    /** 페이지를 보고 로그인했는지 확인 */
    fun check(w: WebView, then: (String) -> Unit = {}) = w.evaluateJavascript(ArcaSession.CHECK_JS) { raw ->
        val state = raw.orEmpty().trim('"')
        if (state == "in" && !loggedIn) Toast.makeText(app, "아카라이브 로그인됨", Toast.LENGTH_SHORT).show()
        if (state == "in") { loggedIn = true; ArcaSession.setLoggedIn(app, true) }
        if (state == "out") { loggedIn = false; ArcaSession.setLoggedIn(app, false) }
        then(state)
    }

    fun finish() {
        val w = web ?: return onDone()
        CookieManager.getInstance().flush()
        check(w) { state ->
            // 페이지 모양이 바뀌어 알 수 없으면 사용자가 [완료]를 눌렀으니 로그인한 것으로 봄 (안 됐으면 막힌 글에서 다시 안내)
            if (state == "?") ArcaSession.setLoggedIn(app, true)
            onDone()
        }
    }
    BackHandler { web?.takeIf { it.canGoBack() }?.goBack() ?: onDone() }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("아카라이브 로그인") },
                navigationIcon = { IconButton(onClick = onDone) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "뒤로") } },
                actions = { TextButton(onClick = ::finish) { Text("완료") } },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            Text(
                if (loggedIn) "로그인됐어요. 막힌 글은 이 계정의 '국가 및 지역' 설정대로 열려요 (오른쪽 위 프로필 → 설정). " +
                    "크롬에서 이 계정으로 VPN 없이 잘 보이던 글이면 그대로 [완료]를 누르면 돼요."
                else "평소 쓰는 아카라이브 아이디로 로그인해 주세요. 비밀번호는 앱이 저장하지 않고, 로그인 상태만 이 폰에 남아요.",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.fillMaxWidth().padding(12.dp),
            )
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    WebView(ctx).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        web = this
                        CookieManager.getInstance().setAcceptCookie(true)
                        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                                // 구글은 앱 안 웹뷰 로그인을 막아 둠
                                if (request.isForMainFrame && request.url.host?.endsWith("accounts.google.com") == true) {
                                    Toast.makeText(ctx, "구글 로그인은 앱 안에서 막혀 있어요. 아이디·비밀번호로 로그인해 주세요", Toast.LENGTH_LONG).show()
                                    return true
                                }
                                return request.url.scheme != "https" && request.url.scheme != "http"
                            }

                            // 로그인 주소가 바뀌었으면 첫 화면으로
                            override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, errorResponse: WebResourceResponse) {
                                if (request.isForMainFrame && errorResponse.statusCode in listOf(404, 410) && request.url.toString().startsWith(ArcaSession.LOGIN_URL)) {
                                    view.loadUrl(ArcaSession.HOME_URL)
                                }
                            }

                            override fun onPageFinished(view: WebView, url: String?) {
                                CookieManager.getInstance().flush()
                                if (url?.startsWith(ArcaSession.HOME_URL) == true) check(view)
                            }
                        }
                        loadUrl(if (loggedIn) ArcaSession.HOME_URL else ArcaSession.LOGIN_URL)
                    }
                },
                onRelease = { it.destroy() },
            )
        }
    }
}
