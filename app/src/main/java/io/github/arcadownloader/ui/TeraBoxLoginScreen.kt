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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
    var desktop by remember { mutableStateOf(true) }
    var web by remember { mutableStateOf<WebView?>(null) }
    var googleBlocked by remember { mutableStateOf(false) }
    var pasting by remember { mutableStateOf(false) }
    val context = androidx.compose.ui.platform.LocalContext.current
    fun setMode(w: WebView, pc: Boolean) {
        w.settings.userAgentString = if (pc) TeraBoxSession.DESKTOP_UA else Http.USER_AGENT
        w.settings.useWideViewPort = pc
        w.settings.loadWithOverviewMode = pc
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("테라박스 로그인") },
                navigationIcon = { IconButton(onClick = onDone) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "뒤로") } },
                actions = {
                    TextButton(onClick = {
                        desktop = !desktop
                        web?.let { setMode(it, desktop); it.loadUrl(TeraBoxSession.LOGIN_URL) }
                    }) { Text(if (desktop) "모바일 화면" else "PC 화면") }
                    TextButton(onClick = onDone) { Text("완료") }
                },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            Text(
                "이메일/비밀번호로 로그인해 주세요. 로그인 창이 안 보이면 오른쪽 위 '로그인'(모바일 화면은 왼쪽 위 ≡ 메뉴)을 누르세요. " +
                    "화면이 작으면 두 손가락으로 확대할 수 있어요. 구글 로그인은 앱 안 화면에서 막혀 있을 수 있어요. 로그인되면 자동으로 닫혀요.",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 12.dp),
            )
            TextButton(onClick = { pasting = true }, modifier = Modifier.padding(horizontal = 4.dp)) {
                Text("구글 계정이면: 로그인 쿠키 직접 넣기")
            }
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    WebView(ctx).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.builtInZoomControls = true
                        settings.displayZoomControls = false
                        setMode(this, desktop)
                        web = this
                        CookieManager.getInstance().setAcceptCookie(true)
                        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                        var done = false
                        webViewClient = object : WebViewClient() {
                            // 구글은 앱 안 웹뷰 로그인을 막아 둠 → 들어가지 말고 다른 방법 안내
                            override fun shouldOverrideUrlLoading(view: WebView, request: android.webkit.WebResourceRequest): Boolean {
                                if (request.isForMainFrame && request.url.host?.endsWith("accounts.google.com") == true) {
                                    googleBlocked = true
                                    return true
                                }
                                return false
                            }

                            override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
                                if (url?.let { android.net.Uri.parse(it).host }?.endsWith("accounts.google.com") == true) {
                                    view.stopLoading()
                                    if (view.canGoBack()) view.goBack() else view.loadUrl(TeraBoxSession.LOGIN_URL)
                                    googleBlocked = true
                                }
                            }

                            // /login 주소가 없으면 첫 화면으로
                            override fun onReceivedHttpError(
                                view: WebView,
                                request: android.webkit.WebResourceRequest,
                                errorResponse: android.webkit.WebResourceResponse,
                            ) {
                                if (request.isForMainFrame && errorResponse.statusCode >= 400 &&
                                    request.url.toString().startsWith(TeraBoxSession.LOGIN_URL)
                                ) view.loadUrl(TeraBoxSession.HOME_URL)
                            }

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

    if (googleBlocked) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { googleBlocked = false },
            title = { Text("구글 로그인은 여기서 안 돼요") },
            text = {
                Text(
                    "구글이 앱 안 화면에서의 로그인을 막아 두었어요. 다음 중 하나로 해 주세요.\n\n" +
                        "1) 테라박스 앱 → 내 계정에서 이메일/비밀번호를 설정한 뒤, 이 화면에서 이메일로 로그인\n\n" +
                        "2) PC 크롬에서 terabox.com 에 구글로 로그인 → F12 → Application(애플리케이션) → Cookies → " +
                        "https://www.terabox.com → ndus 값을 복사해서 [쿠키 직접 넣기]에 붙여넣기",
                )
            },
            confirmButton = { TextButton(onClick = { googleBlocked = false; pasting = true }) { Text("쿠키 직접 넣기") } },
            dismissButton = { TextButton(onClick = { googleBlocked = false }) { Text("닫기") } },
        )
    }
    if (pasting) {
        TextInputDialog(
            title = "로그인 쿠키(ndus) 넣기",
            initial = "",
            label = "ndus 값",
            hint = "PC 크롬에서 테라박스에 로그인 → F12 → Application → Cookies → https://www.terabox.com → ndus 의 Value 를 복사. " +
                "이 값은 비밀번호와 같으니 다른 사람에게 보여 주지 마세요. 이 폰에만 저장돼요.",
            confirm = "넣기",
            onDismiss = { pasting = false },
            onConfirm = { v ->
                pasting = false
                if (TeraBoxSession.setNdus(v)) {
                    Toast.makeText(context, "테라박스 로그인됨", Toast.LENGTH_SHORT).show()
                    onDone()
                } else {
                    Toast.makeText(context, "ndus 값이 올바르지 않아요", Toast.LENGTH_LONG).show()
                }
            },
        )
    }
}
