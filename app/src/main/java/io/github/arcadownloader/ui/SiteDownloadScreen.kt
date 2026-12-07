package io.github.arcadownloader.ui

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.URLUtil
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import io.github.arcadownloader.core.SiteLinks
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONArray
import org.json.JSONTokener
import kotlin.coroutines.resume

/**
 * 지원 사이트가 아닌 주소: 그 페이지를 앱 안에서 열고 "다운로드"/"Download" 라고 쓰인 글씨(링크·버튼)를 찾아 눌러 줌.
 * 눌러서 파일이 내려오면 받아서(ZIP 이면 풀어서) 확인 대기 글로 → 확인 화면에서 평소처럼 저장.
 * 다음 페이지에 또 다운로드 버튼이 있으면(대기 화면 등) 그것도 누름 (자동은 최대 [MAX_AUTO]번, 같은 페이지의 같은 버튼은 한 번).
 * 캡차·로그인 같은 건 사람이 화면에서 직접.
 */
@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun SiteDownloadScreen(vm: MainViewModel, startUrl: String, onDone: (Long) -> Unit, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    var web by remember { mutableStateOf<WebView?>(null) }
    var pageUrl by remember { mutableStateOf(startUrl) }
    var pageTitle by remember { mutableStateOf("") }
    /** 지금 페이지의 다운로드 글씨들 (번호, 글씨, 누를 수 있는지) */
    var found by remember { mutableStateOf<List<Found>>(emptyList()) }
    var auto by remember { mutableStateOf(true) }
    var autoCount by remember { mutableIntStateOf(0) }
    val clicked = remember { mutableSetOf<String>() }
    var status by remember { mutableStateOf("페이지 여는 중…") }
    var progress by remember { mutableStateOf<Pair<Long, Long>?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }

    BackHandler {
        val w = web
        when {
            job != null -> { job?.cancel(); job = null; progress = null; status = "받기를 멈췄어요" }
            w != null && w.canGoBack() -> w.goBack()
            else -> onBack()
        }
    }

    fun click(f: Found) {
        val w = web ?: return
        clicked += "$pageUrl#${f.text}"
        status = "\"${f.text}\" 누름"
        w.evaluateJavascript(
            "(function(){var e=document.querySelector('[data-arca-dl=\"${f.index}\"]');if(!e)return;" +
                "e.scrollIntoView({block:'center'});e.click();})()",
            null,
        )
    }

    fun startDownload(url: String, userAgent: String?, disposition: String?, mime: String?) {
        if (job != null) return
        if (!url.startsWith("http", ignoreCase = true)) {
            status = "이 사이트 파일은 앱에서 바로 받을 수 없어요 (브라우저 안에서 만든 파일)"
            return
        }
        val name = URLUtil.guessFileName(url, disposition, mime)
        val cookie = CookieManager.getInstance().getCookie(url)
        val title = pageTitle.ifBlank { name.substringBeforeLast('.') }
        status = "받는 중: $name"
        progress = 0L to -1L
        job = scope.launch {
            try {
                val id = vm.importFromSite(url, userAgent, pageUrl, cookie, name, mime, title) { d, t -> progress = d to t }
                onDone(id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                status = "받지 못했어요: ${e.message ?: e.javaClass.simpleName}"
            } finally {
                progress = null
                job = null
            }
        }
    }

    // 페이지를 계속 훑어 다운로드 글씨를 찾고, 자동이면 가장 그럴듯한 것을 누름 (대기 시간이 지나야 생기는 버튼도)
    LaunchedEffect(Unit) {
        while (true) {
            delay(1500)
            val w = web ?: continue
            if (job != null) continue
            val list = scan(w)
            found = list
            if (list.isEmpty()) {
                if (progress == null && !status.startsWith("받지") && !status.startsWith("이 사이트")) status = "다운로드 글씨를 찾는 중… (직접 눌러도 돼요)"
                continue
            }
            val best = list.filter { it.enabled && "$pageUrl#${it.text}" !in clicked }.minByOrNull { SiteLinks.rank(it.text) }
            if (auto && best != null && autoCount < MAX_AUTO) {
                autoCount++
                click(best)
            } else if (progress == null && !status.startsWith("\"") && !status.startsWith("받지")) {
                status = "아래에서 누를 버튼을 고르거나 화면에서 직접 눌러요"
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("사이트에서 받기", style = MaterialTheme.typography.titleMedium)
                        Text(pageUrl, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "뒤로") } },
                actions = {
                    Text("자동", style = MaterialTheme.typography.bodySmall)
                    Switch(checked = auto, onCheckedChange = { auto = it; if (it) autoCount = 0 }, modifier = Modifier.padding(end = 8.dp))
                },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(status, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                progress?.let { (d, t) ->
                    if (t > 0) LinearProgressIndicator(progress = { (d.toFloat() / t).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                    else LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    Text(
                        io.github.arcadownloader.core.Sizes.human(d) + if (t > 0) " / " + io.github.arcadownloader.core.Sizes.human(t) else "",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                if (found.isNotEmpty() && progress == null) Row(
                    Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    for (f in found.sortedBy { SiteLinks.rank(it.text) }) {
                        AssistChip(onClick = { click(f) }, enabled = f.enabled, label = { Text(f.text, maxLines = 1) })
                    }
                }
            }
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    WebView(ctx).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.builtInZoomControls = true
                        settings.displayZoomControls = false
                        settings.loadWithOverviewMode = true
                        settings.useWideViewPort = true
                        // 새 창(광고 팝업)은 열지 않음. target=_blank 링크는 이 화면에서 열림
                        settings.setSupportMultipleWindows(false)
                        settings.javaScriptCanOpenWindowsAutomatically = false
                        CookieManager.getInstance().setAcceptCookie(true)
                        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                                val scheme = request.url.scheme?.lowercase()
                                // 앱 열기(intent:, market: 등)는 막음
                                return scheme != "http" && scheme != "https"
                            }

                            override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
                                url?.let { pageUrl = it }
                                found = emptyList()
                            }

                            override fun onPageFinished(view: WebView, url: String?) {
                                url?.let { pageUrl = it }
                                pageTitle = view.title?.takeIf { it.isNotBlank() && !it.startsWith("http") } ?: pageTitle
                            }
                        }
                        setDownloadListener { url, userAgent, disposition, mime, _ ->
                            startDownload(url, userAgent, disposition, mime)
                        }
                        web = this
                        loadUrl(startUrl)
                    }
                },
                onRelease = { it.stopLoading(); it.destroy() },
            )
        }
    }
}

private const val MAX_AUTO = 4

private data class Found(val index: Int, val text: String, val enabled: Boolean)

/** 페이지에서 다운로드 글씨가 있는 링크·버튼을 찾아 data-arca-dl 번호를 붙이고 목록을 돌려줌 */
private suspend fun scan(w: WebView): List<Found> = suspendCancellableCoroutine { cont ->
    w.evaluateJavascript(SCAN_JS) { result ->
        val list = runCatching {
            val json = JSONTokener(result).nextValue() as? String ?: return@runCatching emptyList()
            val arr = JSONArray(json)
            (0 until arr.length()).map { k ->
                val o = arr.getJSONObject(k)
                Found(o.getInt("i"), o.getString("t"), !o.optBoolean("d"))
            }.filter { SiteLinks.isDownloadLabel(it.text) }
        }.getOrDefault(emptyList())
        if (cont.isActive) cont.resume(list)
    }
}

/**
 * 링크·버튼(a, button, input, role=button, onclick)은 글씨에 다운로드/download 가 있으면,
 * span·div 는 글씨가 짧고 그 안에 같은 글씨를 가진 더 안쪽 요소가 없을 때만(가장 안쪽을 누르게).
 * 이미 고른 링크·버튼 안의 것은 뺌. 안 보이는 것도 뺌.
 */
private val SCAN_JS = """
(function(){
  var re=/다운로드|다운 로드|download/i;
  document.querySelectorAll('[data-arca-dl]').forEach(function(e){e.removeAttribute('data-arca-dl');});
  var strong='a,button,input[type=button],input[type=submit],[role=button],[onclick]';
  var els=document.querySelectorAll(strong+',span,div,label,p,li');
  var out=[],n=0,marked=[];
  function textOf(e){return ((e.innerText||e.value||e.title||e.getAttribute('aria-label')||'')+'').replace(/\s+/g,' ').trim();}
  function visible(e){var r=e.getBoundingClientRect();if(r.width<=0||r.height<=0)return false;var s=getComputedStyle(e);return s.visibility!='hidden'&&s.display!='none'&&s.opacity!='0';}
  for(var i=0;i<els.length;i++){
    var e=els[i];var t=textOf(e);
    if(!t||t.length>40||!re.test(t))continue;
    var isStrong=e.matches(strong);
    if(marked.some(function(m){return m.contains(e)||e.contains(m);}))continue;
    if(!isStrong){
      if(t.length>20)continue;
      var inner=false;var kids=e.querySelectorAll('*');
      for(var k=0;k<kids.length;k++){if(re.test(textOf(kids[k]))){inner=true;break;}}
      if(inner)continue;
      if(e.closest(strong))continue;
    }
    if(!visible(e))continue;
    e.setAttribute('data-arca-dl',n);marked.push(e);
    out.push({i:n,t:t,d:!!(e.disabled||e.getAttribute('aria-disabled')=='true')});n++;
  }
  return JSON.stringify(out);
})()
""".trimIndent()
