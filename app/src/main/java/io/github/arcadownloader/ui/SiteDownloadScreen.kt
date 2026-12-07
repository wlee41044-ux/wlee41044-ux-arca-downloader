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
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONArray
import org.json.JSONTokener
import kotlin.coroutines.resume

/**
 * 지원 사이트가 아닌 주소: 그 페이지를 앱 안에서 열고 "다운로드"/"Download" 라고 쓰인 글씨(링크·버튼)를 찾아 눌러 줌.
 * 눌러서 파일이 내려오면 대기열에 넣고(백그라운드에서 받음, 여러 개 가능) 다 받으면(ZIP 이면 풀어서) 확인 대기 글 → 평소처럼 저장.
 * 다음 페이지에 또 다운로드 버튼이 있으면(대기 화면 등) 그것도 누름 (자동은 최대 [MAX_AUTO]번, 같은 페이지의 같은 버튼은 한 번).
 * 캡차·로그인 같은 건 사람이 화면에서 직접.
 */
@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun SiteDownloadScreen(startUrl: String, onBack: () -> Unit) {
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
    val app = io.github.arcadownloader.ArcaApp.from(androidx.compose.ui.platform.LocalContext.current)
    /** 이 화면에서 대기열에 넣은 수 */
    var queued by remember { mutableIntStateOf(0) }
    val queuedUrls = remember { mutableSetOf<String>() }

    BackHandler {
        val w = web
        when {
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

    /** 잡은 파일 → 대기열 (받기는 다운로드 탭의 다른 링크처럼 백그라운드에서, 화면을 나가도 계속) */
    /** 브라우저 안에서 만든 파일을 꺼내 둔 것 → 대기열 */
    fun queueLocal(file: java.io.File, name: String) {
        val title = pageTitle.ifBlank { name.substringBeforeLast('.') }
        scope.launch {
            io.github.arcadownloader.download.SiteJobs.enqueue(
                app, io.github.arcadownloader.download.SiteJobs.Job(file.path, null, pageUrl, null, name, title, local = file.path),
            )
            queued++
            status = "대기열에 넣었어요: $name (${io.github.arcadownloader.core.Sizes.human(file.length())})"
        }
    }
    val bridge = remember {
        BlobBridge(java.io.File(app.filesDir, "site-blobs"),
            onProgress = { bytes -> scope.launch { status = "브라우저가 만든 파일 꺼내는 중… ${io.github.arcadownloader.core.Sizes.human(bytes)}" } },
            onDone = { f, name -> scope.launch { queueLocal(f, name) } },
            onFail = { msg -> scope.launch { status = "파일을 꺼내지 못했어요: $msg" } },
        )
    }

    fun startDownload(url: String, userAgent: String?, disposition: String?, mime: String?) {
        if (url.startsWith("data:", ignoreCase = true)) {
            // data: 주소는 내용이 주소 안에 있음 → 바로 풀어서
            if (url in queuedUrls) return
            queuedUrls += url
            scope.launch {
                val r = runCatching { bridge.saveDataUrl(url, mime) }
                r.getOrNull()?.let { (f, name) -> queueLocal(f, name) } ?: run { status = "파일을 꺼내지 못했어요: ${r.exceptionOrNull()?.message}" }
            }
            return
        }
        if (url.startsWith("blob:", ignoreCase = true)) {
            // blob: 은 그 페이지 안에서만 읽힘 → 페이지 JS 로 읽어 조금씩 앱으로 넘김
            if (url in queuedUrls) return
            queuedUrls += url
            val w = web ?: return
            status = "브라우저가 만든 파일 꺼내는 중…"
            w.evaluateJavascript(bridge.fetchJs(url, mime), null)
            return
        }
        if (!url.startsWith("http", ignoreCase = true)) {
            status = "이 주소는 받을 수 없어요"
            return
        }
        val key = url.substringBefore('#')
        if (key in queuedUrls) { status = "이미 대기열에 넣은 파일이에요"; return }
        queuedUrls += key
        val name = URLUtil.guessFileName(url, disposition, mime)
        val cookie = CookieManager.getInstance().getCookie(url)
        val title = pageTitle.ifBlank { name.substringBeforeLast('.') }
        scope.launch {
            io.github.arcadownloader.download.SiteJobs.enqueue(app, io.github.arcadownloader.download.SiteJobs.Job(url, userAgent, pageUrl, cookie, name, title))
            queued++
            status = "대기열에 넣었어요: $name — 백그라운드에서 받아요 (다른 것도 더 눌러도 돼요)"
        }
    }

    // 페이지를 계속 훑어 다운로드 글씨를 찾고, 자동이면 가장 그럴듯한 것을 누름 (대기 시간이 지나야 생기는 버튼도)
    LaunchedEffect(Unit) {
        while (true) {
            delay(1500)
            val w = web ?: continue
            val list = scan(w)
            found = list
            if (list.isEmpty()) {
                if (!status.startsWith("대기열") && !status.startsWith("이미") && !status.startsWith("이 사이트")) status = "다운로드 글씨를 찾는 중… (직접 눌러도 돼요)"
                continue
            }
            val best = list.filter { it.enabled && "$pageUrl#${it.text}" !in clicked }.minByOrNull { SiteLinks.rank(it.text) }
            if (auto && best != null && autoCount < MAX_AUTO) {
                autoCount++
                click(best)
            } else if (!status.startsWith("\"") && !status.startsWith("대기열") && !status.startsWith("이미")) {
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
                if (queued > 0) Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("이 화면에서 ${queued}개 대기열에 넣음", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                    androidx.compose.material3.TextButton(onClick = onBack) { Text("다운로드 탭에서 보기") }
                }
                if (found.isNotEmpty()) Row(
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
                                view.evaluateJavascript(HOOK_JS, null)
                            }
                        }
                        addJavascriptInterface(bridge, BlobBridge.NAME)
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
    w.evaluateJavascript(HOOK_JS, null)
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

/**
 * 페이지가 만든 파일(blob)을 잡아 두는 고리: createObjectURL 로 만든 Blob 을 기억하고, revoke 는 2분 늦춤
 * (누르자마자 지워 버리는 사이트), <a download="이름"> 의 이름도 기억.
 */
private val HOOK_JS = """
(function(){
  if(window.__arcaHook)return;window.__arcaHook=1;window.__arcaBlobs={};
  try{
    var c=URL.createObjectURL.bind(URL);
    URL.createObjectURL=function(o){var u=c(o);try{if(o instanceof Blob)window.__arcaBlobs[u]=o;}catch(e){}return u;};
    var r=URL.revokeObjectURL.bind(URL);
    URL.revokeObjectURL=function(u){setTimeout(function(){r(u);delete window.__arcaBlobs[u];},120000);};
    var ac=HTMLAnchorElement.prototype.click;
    HTMLAnchorElement.prototype.click=function(){try{if(this.download)window.__arcaName=this.download;}catch(e){}return ac.apply(this,arguments);};
    document.addEventListener('click',function(e){var a=e.target&&e.target.closest&&e.target.closest('a[download]');if(a)window.__arcaName=a.getAttribute('download')||'';},true);
  }catch(e){}
})()
""".trimIndent()

/**
 * 페이지 JS 가 blob 을 512KB 씩 base64 로 넘기면 앱 파일에 이어 씀. 우리가 연 번호(토큰)로 온 것만 받음.
 * (JavascriptInterface 는 웹뷰 쪽 스레드에서 불림)
 */
private class BlobBridge(
    private val dir: java.io.File,
    private val onProgress: (Long) -> Unit,
    private val onDone: (java.io.File, String) -> Unit,
    private val onFail: (String) -> Unit,
) {
    private class Open(val file: java.io.File, val out: java.io.OutputStream, var name: String, val mimeHint: String?, var bytes: Long = 0)
    private val open = java.util.concurrent.ConcurrentHashMap<String, Open>()

    fun fetchJs(url: String, mime: String?): String {
        val id = java.util.UUID.randomUUID().toString().replace("-", "")
        dir.mkdirs()
        val f = java.io.File(dir, id)
        open[id] = Open(f, f.outputStream().buffered(), "", mime)
        val u = org.json.JSONObject.quote(url)
        val q = org.json.JSONObject.quote(id)
        return """
(async function(){var B=window.$NAME;try{
  var b=(window.__arcaBlobs||{})[$u];if(!b){var r=await fetch($u);b=await r.blob();}
  B.begin($q,(window.__arcaName||'')+'',b.type||'');
  var CH=524288;
  for(var o=0;o<b.size;o+=CH){var buf=new Uint8Array(await b.slice(o,o+CH).arrayBuffer());var s='';
    for(var i=0;i<buf.length;i+=8192){s+=String.fromCharCode.apply(null,buf.subarray(i,i+8192));}
    if(!B.chunk($q,btoa(s)))return;}
  B.end($q);
}catch(e){B.fail($q,''+e);}})()
""".trimIndent()
    }

    @android.webkit.JavascriptInterface
    fun begin(id: String, name: String, type: String) {
        val o = open[id] ?: return
        val mime = type.ifBlank { o.mimeHint }
        val base = name.trim().ifBlank { "download" }.replace(Regex("[\\\\/:*?\"<>|]"), "_").take(100)
        val ext = mime?.let { android.webkit.MimeTypeMap.getSingleton().getExtensionFromMimeType(it) }
        o.name = if (base.contains('.') || ext == null) base else "$base.$ext"
    }

    @android.webkit.JavascriptInterface
    fun chunk(id: String, b64: String): Boolean {
        val o = open[id] ?: return false
        return try {
            val bytes = android.util.Base64.decode(b64, android.util.Base64.DEFAULT)
            o.out.write(bytes)
            o.bytes += bytes.size
            onProgress(o.bytes)
            true
        } catch (e: Exception) {
            fail(id, e.message ?: "쓰기 실패")
            false
        }
    }

    @android.webkit.JavascriptInterface
    fun end(id: String) {
        val o = open.remove(id) ?: return
        runCatching { o.out.close() }
        if (o.bytes == 0L) { o.file.delete(); onFail("빈 파일"); return }
        onDone(o.file, o.name.ifBlank { "download" })
    }

    @android.webkit.JavascriptInterface
    fun fail(id: String, message: String) {
        val o = open.remove(id) ?: return
        runCatching { o.out.close() }
        o.file.delete()
        onFail(message)
    }

    /** data:[mime][;base64],내용 → 파일 */
    suspend fun saveDataUrl(url: String, mimeHint: String?): Pair<java.io.File, String> = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val comma = url.indexOf(',')
        if (comma < 0) throw java.io.IOException("잘못된 주소")
        val meta = url.substring(5, comma)
        val payload = url.substring(comma + 1)
        val bytes = if (meta.endsWith(";base64", ignoreCase = true)) android.util.Base64.decode(payload, android.util.Base64.DEFAULT)
        else java.net.URLDecoder.decode(payload, "UTF-8").toByteArray()
        val mime = meta.substringBefore(';').ifBlank { mimeHint }
        val ext = mime?.let { android.webkit.MimeTypeMap.getSingleton().getExtensionFromMimeType(it) }
        dir.mkdirs()
        val f = java.io.File(dir, java.util.UUID.randomUUID().toString().replace("-", ""))
        f.writeBytes(bytes)
        f to (if (ext != null) "download.$ext" else "download")
    }

    companion object {
        const val NAME = "ArcaBlob"
    }
}
