package io.github.arcadownloader.stickers

import android.annotation.SuppressLint
import android.content.Context
import android.content.MutableContextWrapper
import android.webkit.CookieManager
import android.webkit.URLUtil
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.arcadownloader.core.PageImages
import io.github.arcadownloader.core.SiteLinks
import io.github.arcadownloader.core.ZipImport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONTokener
import java.io.File
import java.io.IOException
import kotlin.coroutines.resume

/**
 * 웹 페이지에서 "다운로드"/"Download" 글씨를 찾아 눌러(아카 다운로더의 사이트 받기와 같은 방식) 받은 파일을
 * 스티커로: 사진이면 한 장, ZIP 이면 안의 사진을 모두 꺼내 한 장씩 따로 붙임.
 */
class SiteGrab(private val app: StickerApp, val startUrl: String, private val onAdded: (List<File>) -> Unit) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val ctx = MutableContextWrapper(app)
    var pageUrl by mutableStateOf(startUrl)
    var pageTitle by mutableStateOf("")
    var found by mutableStateOf<List<Found>>(emptyList())
    var auto by mutableStateOf(true)
    var status by mutableStateOf("페이지 여는 중…")
    var pasted by mutableIntStateOf(0)
    private var autoCount = 0
    private val clicked = mutableSetOf<String>()
    private val seenUrls = mutableSetOf<String>()
    private val work = File(app.cacheDir, "site-grab").apply { mkdirs() }

    private val bridge = BlobBridge(
        work,
        onProgress = { bytes -> scope.launch { status = "브라우저가 만든 파일 꺼내는 중… ${bytes / 1024}KB" } },
        onDone = { f, name -> scope.launch { take(f, name, null) } },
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
        settings.setSupportMultipleWindows(false)
        settings.javaScriptCanOpenWindowsAutomatically = false
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val scheme = request.url.scheme?.lowercase()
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
        setDownloadListener { url, userAgent, disposition, mime, _ -> onDownload(url, userAgent, disposition, mime) }
        loadUrl(startUrl)
    }

    init {
        scope.launch {
            while (true) {
                delay(1500)
                val list = scan(web)
                found = list
                if (list.isEmpty()) {
                    if (!busy()) status = "다운로드 글씨를 찾는 중… (직접 눌러도 돼요)"
                    continue
                }
                val best = list.filter { it.enabled && "$pageUrl#${it.text}" !in clicked }.minByOrNull { SiteLinks.rank(it.text) }
                if (auto && best != null && autoCount < 4) {
                    autoCount++
                    click(best)
                } else if (!busy() && !status.startsWith("\"")) status = "위에서 누를 버튼을 고르거나 화면에서 직접 눌러요"
            }
        }
    }

    private fun busy() = status.startsWith("받는") || status.startsWith("브라우저") || status.startsWith("짤") || status.startsWith("붙") || status.startsWith("사진이")

    fun attach(context: Context): WebView {
        ctx.baseContext = context
        (web.parent as? android.view.ViewGroup)?.removeView(web)
        return web
    }

    fun close() {
        scope.cancel()
        (web.parent as? android.view.ViewGroup)?.removeView(web)
        web.stopLoading()
        web.destroy()
        work.deleteRecursively()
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

    /** 지금 페이지 HTML 에서 사진 주소들 (골라 붙이기용) */
    suspend fun pageImages(): List<String> = suspendCancellableCoroutine { cont ->
        web.evaluateJavascript("document.documentElement.outerHTML") { r ->
            val html = runCatching { JSONTokener(r).nextValue() as? String }.getOrNull().orEmpty()
            if (cont.isActive) cont.resume(runCatching { PageImages.extract(html, pageUrl) }.getOrDefault(emptyList()))
        }
    }

    private fun onDownload(url: String, userAgent: String?, disposition: String?, mime: String?) {
        if (url.startsWith("data:", true)) {
            if (!seenUrls.add(url)) return
            scope.launch {
                runCatching { bridge.saveDataUrl(url, mime) }
                    .onSuccess { (f, name) -> take(f, name, mime) }
                    .onFailure { status = "파일을 꺼내지 못했어요: ${it.message}" }
            }
            return
        }
        if (url.startsWith("blob:", true)) {
            if (!seenUrls.add(url)) return
            status = "브라우저가 만든 파일 꺼내는 중…"
            web.evaluateJavascript(bridge.fetchJs(url, mime), null)
            return
        }
        if (!url.startsWith("http", true)) { status = "이 주소는 받을 수 없어요"; return }
        if (!seenUrls.add(url.substringBefore('#'))) { status = "이미 받은 파일이에요"; return }
        val name = URLUtil.guessFileName(url, disposition, mime)
        val cookie = CookieManager.getInstance().getCookie(url)
        val referer = pageUrl
        status = "받는 중… $name"
        scope.launch {
            val r = runCatching {
                withContext(Dispatchers.IO) {
                    val req = okhttp3.Request.Builder().url(url)
                        .header("User-Agent", userAgent ?: StickerStore.UA).header("Referer", referer)
                        .apply { if (!cookie.isNullOrBlank()) header("Cookie", cookie) }.build()
                    app.http.newCall(req).execute().use { res ->
                        if (!res.isSuccessful) throw IOException("받지 못했어요 (${res.code})")
                        val f = File(work, java.util.UUID.randomUUID().toString())
                        res.body!!.byteStream().use { src -> f.outputStream().use { src.copyTo(it, 256 * 1024) } }
                        f
                    }
                }
            }
            r.onSuccess { take(it, name, mime) }.onFailure { status = "받지 못했어요: ${it.message}" }
        }
    }

    /** 받은 파일 → 사진이면 한 장, ZIP 이면 안의 사진을 모두 한 장씩 */
    private suspend fun take(file: File, name: String, mime: String?) {
        status = "짤로 붙이는 중… $name"
        val r = runCatching {
            withContext(Dispatchers.IO) {
                if (ZipImport.isZip(name, mime) || looksLikeZip(file)) {
                    val dir = File(work, "z" + System.nanoTime())
                    try {
                        val images = unzipImages(file, dir)
                        if (images.isEmpty()) throw IOException("ZIP 안에 사진이 없어요")
                        StickerStore.addLocal(app, images)
                    } finally { dir.deleteRecursively() }
                } else StickerStore.addLocal(app, listOf(file))
            }
        }
        file.delete()
        r.onSuccess { files ->
            if (files.isEmpty()) status = "사진이 아니라서 건너뛰었어요: $name"
            else { pasted += files.size; status = "붙였어요: $name → 짤 ${files.size}장"; onAdded(files) }
        }.onFailure { status = "붙이지 못했어요: ${it.message}" }
    }

    data class Found(val index: Int, val text: String, val enabled: Boolean)
}

private fun looksLikeZip(f: File): Boolean = runCatching {
    f.inputStream().use { val b = ByteArray(4); it.read(b) == 4 && b[0] == 0x50.toByte() && b[1] == 0x4B.toByte() && b[2] == 3.toByte() && b[3] == 4.toByte() }
}.getOrDefault(false)

/** ZIP 에서 사진만 사람이 보는 순서로 꺼냄 (윈도우 한글 이름 ZIP 도). 경로는 쓰지 않음 */
private fun unzipImages(zip: File, dir: File): List<File> {
    val charsets = listOf("UTF-8", "x-windows-949", "ISO-8859-1").mapNotNull { runCatching { java.nio.charset.Charset.forName(it) }.getOrNull() }
    for (cs in charsets) {
        try {
            java.util.zip.ZipFile(zip, cs).use { zf ->
                val entries = zf.entries().toList()
                    .filter { ZipImport.keep(it.name, it.isDirectory) && io.github.arcadownloader.core.FileNames.isImage(ZipImport.baseName(it.name)) }
                    .sortedWith(compareBy(ZipImport.order) { it.name })
                dir.mkdirs()
                return entries.mapIndexed { k, e ->
                    val ext = ZipImport.baseName(e.name).substringAfterLast('.', "jpg")
                    val out = File(dir, "e$k.$ext")
                    zf.getInputStream(e).use { src -> out.outputStream().use { src.copyTo(it, 256 * 1024) } }
                    out
                }
            }
        } catch (e: IllegalArgumentException) {
            dir.deleteRecursively()
        } catch (e: java.util.zip.ZipException) {
            throw IOException("ZIP 을 풀 수 없어요 (암호가 걸렸거나 깨진 파일)")
        }
    }
    throw IOException("ZIP 을 풀 수 없어요")
}

private suspend fun scan(w: WebView): List<SiteGrab.Found> = suspendCancellableCoroutine { cont ->
    w.evaluateJavascript(HOOK_JS, null)
    w.evaluateJavascript(SCAN_JS) { result ->
        val list = runCatching {
            val json = JSONTokener(result).nextValue() as? String ?: return@runCatching emptyList()
            val arr = JSONArray(json)
            (0 until arr.length()).map { k ->
                val o = arr.getJSONObject(k)
                SiteGrab.Found(o.getInt("i"), o.getString("t"), !o.optBoolean("d"))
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
