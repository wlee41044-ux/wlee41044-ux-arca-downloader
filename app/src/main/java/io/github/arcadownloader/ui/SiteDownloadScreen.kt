package io.github.arcadownloader.ui

import android.annotation.SuppressLint
import android.content.Context
import android.content.MutableContextWrapper
import android.webkit.CookieManager
import android.webkit.URLUtil
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import io.github.arcadownloader.ArcaApp
import io.github.arcadownloader.core.SiteLinks
import io.github.arcadownloader.core.Sizes
import io.github.arcadownloader.data.PostEntity
import io.github.arcadownloader.data.PostStatus
import io.github.arcadownloader.download.ProgressTracker
import io.github.arcadownloader.download.SiteJobs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONArray
import org.json.JSONTokener
import kotlin.coroutines.resume

/**
 * 사이트 탭: 웹 화면과 그 상태를 화면 밖에 둬서, [백그라운드로] 나가도 페이지가 그대로 살아 있음
 * (대기 시간이 지나야 생기는 버튼도 계속 찾아 누르고, 브라우저가 만든 파일도 계속 꺼냄).
 * [닫기](×)를 누를 때까지 유지. 한 번에 한 탭.
 */
class SiteTab(private val app: ArcaApp, val startUrl: String) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val ctx = MutableContextWrapper(app)
    var pageUrl by mutableStateOf(startUrl)
    var pageTitle by mutableStateOf("")
    var found by mutableStateOf<List<Found>>(emptyList())
    var auto by mutableStateOf(true)
    var autoCount by mutableIntStateOf(0)
    private val clicked = mutableSetOf<String>()
    var status by mutableStateOf("페이지 여는 중…")
    /** 이 탭에서 대기열에 넣은 글 ID (현황) */
    val postIds = mutableStateListOf<Long>()
    private val queuedUrls = mutableSetOf<String>()

    private val bridge = BlobBridge(
        java.io.File(app.filesDir, "site-blobs"),
        onProgress = { bytes -> scope.launch { status = "브라우저가 만든 파일 꺼내는 중… ${Sizes.human(bytes)}" } },
        onDone = { f, name -> scope.launch { queueLocal(f, name) } },
        onFail = { msg -> scope.launch { status = "파일을 꺼내지 못했어요: $msg" } },
    )

    @SuppressLint("SetJavaScriptEnabled")
    val web: WebView = WebView(ctx).apply {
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
        setDownloadListener { url, userAgent, disposition, mime, _ -> startDownload(url, userAgent, disposition, mime) }
        loadUrl(startUrl)
    }

    init {
        // 페이지를 계속 훑어 다운로드 글씨를 찾고, 자동이면 가장 그럴듯한 것을 누름 (백그라운드에서도)
        scope.launch {
            while (true) {
                delay(1500)
                val list = scan(web)
                found = list
                if (list.isEmpty()) {
                    if (!status.startsWith("대기열") && !status.startsWith("이미") && !status.startsWith("브라우저")) status = "다운로드 글씨를 찾는 중… (직접 눌러도 돼요)"
                    continue
                }
                val best = list.filter { it.enabled && "$pageUrl#${it.text}" !in clicked }.minByOrNull { SiteLinks.rank(it.text) }
                if (auto && best != null && autoCount < MAX_AUTO) {
                    autoCount++
                    click(best)
                } else if (!status.startsWith("\"") && !status.startsWith("대기열") && !status.startsWith("이미") && !status.startsWith("브라우저")) {
                    status = "위에서 누를 버튼을 고르거나 화면에서 직접 눌러요"
                }
            }
        }
    }

    /** 화면에 붙임: 웹뷰가 지금 화면(액티비티)을 쓰게 */
    fun attach(context: Context): WebView {
        ctx.baseContext = context
        (web.parent as? android.view.ViewGroup)?.removeView(web)
        return web
    }

    /** 화면에서 뗌 (탭은 그대로) */
    fun detach() {
        (web.parent as? android.view.ViewGroup)?.removeView(web)
        ctx.baseContext = app
    }

    fun close() {
        scope.cancel()
        detach()
        web.stopLoading()
        web.destroy()
    }

    fun click(f: Found) {
        clicked += "$pageUrl#${f.text}"
        status = "\"${f.text}\" 누름"
        web.evaluateJavascript(
            "(function(){var e=document.querySelector('[data-arca-dl=\"${f.index}\"]');if(!e)return;" +
                "e.scrollIntoView({block:'center'});e.click();})()",
            null,
        )
    }

    /** 브라우저 안에서 만든 파일을 꺼내 둔 것 → 대기열 */
    private fun queueLocal(file: java.io.File, name: String) {
        val title = pageTitle.ifBlank { name.substringBeforeLast('.') }
        scope.launch {
            postIds += SiteJobs.enqueue(app, SiteJobs.Job(file.path, null, pageUrl, null, name, title, local = file.path))
            status = "대기열에 넣었어요: $name (${Sizes.human(file.length())})"
        }
    }

    /** 잡은 파일 → 대기열 (받기는 [링크 받기]의 다른 링크처럼 백그라운드에서, 화면을 나가도 계속) */
    private fun startDownload(url: String, userAgent: String?, disposition: String?, mime: String?) {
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
            status = "브라우저가 만든 파일 꺼내는 중…"
            web.evaluateJavascript(bridge.fetchJs(url, mime), null)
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
            postIds += SiteJobs.enqueue(app, SiteJobs.Job(url, userAgent, pageUrl, cookie, name, title))
            status = "대기열에 넣었어요: $name — 백그라운드에서 받아요 (다른 것도 더 눌러도 돼요)"
        }
    }

    /** 이 탭에서 넣은 글들의 지금 상태 (지워진 글은 빠짐) */
    fun posts(): Flow<List<PostEntity>> = sitePosts(app, postIds.toList())
}

/** 글 ID 들의 지금 상태 (지워진 글은 빠짐) */
fun sitePosts(app: ArcaApp, ids: List<Long>): Flow<List<PostEntity>> {
    val dao = app.database.postDao()
    if (ids.isEmpty()) return flowOf(emptyList())
    return combine(ids.map { dao.observeById(it) }) { arr -> arr.filterNotNull() }
}

/** 여러 사이트 탭 (한꺼번에 여러 페이지에서 받기). 각 탭은 따로 훑고 누르고 받음 */
object SiteTabs {
    const val MAX = 8
    val tabs = MutableStateFlow<List<SiteTab>>(emptyList())
    val selected = MutableStateFlow<SiteTab?>(null)

    /** 새 탭으로 열기 (같은 주소의 탭이 있으면 그 탭을 고름). 탭이 [MAX]개면 고른 탭에서 그 주소로 */
    fun add(app: ArcaApp, url: String): SiteTab {
        tabs.value.firstOrNull { it.startUrl == url || it.pageUrl == url }?.let { selected.value = it; return it }
        val sel = selected.value
        if (tabs.value.size >= MAX && sel != null) {
            sel.autoCount = 0
            sel.web.loadUrl(url)
            return sel
        }
        return SiteTab(app, url).also { tabs.value = tabs.value + it; selected.value = it }
    }

    fun select(tab: SiteTab) { selected.value = tab }

    fun close(tab: SiteTab) {
        val list = tabs.value
        val i = list.indexOf(tab)
        tab.close()
        tabs.value = list - tab
        if (selected.value == tab) selected.value = tabs.value.getOrNull(i.coerceAtMost(tabs.value.size - 1))
    }

    fun closeAll() {
        tabs.value.forEach { it.close() }
        tabs.value = emptyList()
        selected.value = null
    }
}

/**
 * 지원 사이트가 아닌 주소: 그 페이지를 앱 안에서 열고 "다운로드"/"Download" 라고 쓰인 글씨(링크·버튼)를 찾아 눌러 줌.
 * 눌러서 파일이 내려오면 대기열에 넣고(백그라운드에서 받음, 여러 개 가능) 다 받으면(ZIP 이면 풀어서) 확인 대기 글 → 평소처럼 저장.
 * 다음 페이지에 또 다운로드 버튼이 있으면(대기 화면 등) 그것도 누름 (자동은 최대 [MAX_AUTO]번, 같은 페이지의 같은 버튼은 한 번).
 * 캡차·로그인 같은 건 사람이 화면에서 직접. 여러 탭을 열어 한꺼번에. [백그라운드로]/뒤로 = 탭 유지, 탭의 × = 그 탭 닫기.
 * [startUrl] 이 비어 있으면 고른 탭을 보여 줌.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SiteDownloadScreen(startUrl: String, onBack: () -> Unit) {
    val app = ArcaApp.from(LocalContext.current)
    remember(startUrl) { if (startUrl.isNotBlank()) SiteTabs.add(app, startUrl) else null }
    val tabs by SiteTabs.tabs.collectAsState()
    val sel by SiteTabs.selected.collectAsState()
    var showStatus by remember { mutableStateOf(true) }
    var adding by remember { mutableStateOf(false) }
    val tab = sel
    androidx.compose.runtime.LaunchedEffect(tab == null) { if (tab == null) onBack() }
    if (tab == null) return

    BackHandler {
        if (tab.web.canGoBack()) tab.web.goBack() else onBack()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("사이트에서 받기", style = MaterialTheme.typography.titleMedium)
                        Text(tab.pageUrl, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "백그라운드로") } },
                actions = {
                    Text("자동", style = MaterialTheme.typography.bodySmall)
                    Switch(checked = tab.auto, onCheckedChange = { tab.auto = it; if (it) tab.autoCount = 0 }, modifier = Modifier.padding(end = 8.dp))
                },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            // 탭 줄: 누르면 그 탭, × 로 닫기, + 로 새 탭
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                for (t in tabs) TabChip(t, selected = t == tab, onClick = { SiteTabs.select(t) }, onClose = { SiteTabs.close(t) })
                if (tabs.size < SiteTabs.MAX) TextButton(onClick = { adding = true }) { Text("+ 새 탭") }
                if (tabs.size > 1) TextButton(onClick = { SiteTabs.closeAll() }) { Text("모두 닫기") }
            }
            Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(tab.status, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    TextButton(onClick = onBack) { Text("백그라운드로") }
                }
                if (tab.found.isNotEmpty()) Row(
                    Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    for (f in tab.found.sortedBy { SiteLinks.rank(it.text) }) {
                        AssistChip(onClick = { tab.click(f) }, enabled = f.enabled, label = { Text(f.text, maxLines = 1) })
                    }
                }
                val allIds = tabs.flatMap { it.postIds }
                if (allIds.isNotEmpty()) {
                    Row(Modifier.fillMaxWidth().clickable { showStatus = !showStatus }, verticalAlignment = Alignment.CenterVertically) {
                        Text("받기 현황 · 모든 탭 (${allIds.size}개)", style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
                        Text(if (showStatus) "접기" else "펼치기", style = MaterialTheme.typography.bodySmall)
                    }
                    if (showStatus) SiteQueueStatus(app, allIds, Modifier.heightIn(max = 180.dp))
                }
            }
            androidx.compose.runtime.key(tab) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx -> tab.attach(ctx) },
                    onRelease = { tab.detach() },
                )
            }
        }
    }
    if (adding) {
        TextInputDialog(
            title = "새 탭",
            initial = "",
            label = "사이트 주소",
            hint = "주소를 넣으면 새 탭에서 열고 다운로드 버튼을 찾아 눌러요. 여러 탭이 한꺼번에 받아요 (최대 ${SiteTabs.MAX}개).",
            confirm = "열기",
            onDismiss = { adding = false },
            onConfirm = { v ->
                adding = false
                val urls = SiteLinks.all(v).ifEmpty { listOfNotNull(v.trim().takeIf { it.isNotEmpty() }?.let { if (it.contains("://")) it else "https://$it" }) }
                urls.forEach { SiteTabs.add(app, it) }
            },
        )
    }
}

/** 탭 하나: 제목 + 받는 중 개수 + × */
@Composable
private fun TabChip(t: SiteTab, selected: Boolean, onClick: () -> Unit, onClose: () -> Unit) {
    val posts by remember(t.postIds.toList()) { t.posts() }.collectAsState(initial = emptyList())
    val active = posts.count { it.status == PostStatus.QUEUED || it.status == PostStatus.RUNNING }
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Row(Modifier.padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            val name = t.pageTitle.ifBlank { android.net.Uri.parse(t.pageUrl).host ?: t.pageUrl }
            Text(name, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 140.dp))
            if (active > 0) Text(" · $active", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            IconButton(onClick = onClose, modifier = Modifier.size(32.dp)) { Icon(Icons.Default.Close, "탭 닫기", modifier = Modifier.size(16.dp)) }
        }
    }
}

/** 넣은 파일들: 대기 / 받는 중(%) / 다 받음 / 저장 중 / 실패 */
@Composable
fun SiteQueueStatus(app: ArcaApp, ids: List<Long>, modifier: Modifier = Modifier) {
    val posts by remember(ids) { sitePosts(app, ids) }.collectAsState(initial = emptyList())
    val progress by io.github.arcadownloader.download.SiteProgress.state.collectAsState()
    Column(modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        for (p in posts.reversed()) {
            val prog = if (p.status == PostStatus.RUNNING) progress[p.id] else null
            val pct = prog?.let { (read, total) -> if (total > 0) ((read * 100) / total).toInt().coerceIn(0, 100) else null }
            val label = when (p.status) {
                PostStatus.QUEUED -> "대기"
                PostStatus.RUNNING -> prog?.let { (read, _) -> pct?.let { "받는 중 $it% (${Sizes.human(read)})" } ?: "받는 중 ${Sizes.human(read)}" } ?: "받는 중"
                PostStatus.REVIEW -> "다 받음 · 확인 대기"
                PostStatus.SAVING -> "저장 중"
                PostStatus.FAILED -> "실패" + (p.error?.let { ": $it" } ?: "")
                else -> "완료"
            }
            Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(6.dp)).padding(horizontal = 8.dp, vertical = 4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(p.title ?: "사이트 파일", style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    Spacer(Modifier.width(8.dp))
                    Text(label, style = MaterialTheme.typography.bodySmall, maxLines = 1)
                }
                if (p.status == PostStatus.RUNNING) {
                    if (pct != null) LinearProgressIndicator(progress = { pct / 100f }, modifier = Modifier.fillMaxWidth())
                    else LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
            }
        }
    }
}

/** 다른 화면에 있을 때 아래에 뜨는 사이트 탭 막대: 누르면 돌아감, ×로 모든 탭 닫기 */
@Composable
fun SiteTabBar(onOpen: () -> Unit, modifier: Modifier = Modifier) {
    val tabs by SiteTabs.tabs.collectAsState()
    if (tabs.isEmpty()) return
    val app = ArcaApp.from(LocalContext.current)
    val ids = tabs.flatMap { it.postIds }
    val posts by remember(ids) { sitePosts(app, ids) }.collectAsState(initial = emptyList())
    val active = posts.count { it.status == PostStatus.QUEUED || it.status == PostStatus.RUNNING }
    val first = tabs.first()
    Surface(
        modifier = modifier.padding(12.dp).fillMaxWidth().clickable(onClick = onOpen),
        shape = RoundedCornerShape(14.dp), tonalElevation = 6.dp, shadowElevation = 6.dp,
        color = MaterialTheme.colorScheme.secondaryContainer,
    ) {
        Row(Modifier.padding(start = 14.dp, end = 4.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    if (tabs.size == 1) "사이트 탭 · " + first.pageTitle.ifBlank { first.pageUrl } else "사이트 탭 ${tabs.size}개",
                    style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Text(
                    if (posts.isEmpty()) (if (tabs.size == 1) first.status else "다운로드 버튼 찾는 중") else "받는 중·대기 ${active}개 / 넣은 것 ${posts.size}개",
                    style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(onClick = { SiteTabs.closeAll() }) { Icon(Icons.Default.Close, "모든 탭 닫기") }
        }
    }
}

private const val MAX_AUTO = 4

data class Found(val index: Int, val text: String, val enabled: Boolean)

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
